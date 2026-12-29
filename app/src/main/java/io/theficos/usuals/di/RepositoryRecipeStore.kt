package io.theficos.usuals.di

import io.theficos.usuals.data.local.HistoryRepository
import io.theficos.usuals.data.local.ItemRepository
import io.theficos.usuals.llm.ModelBudget
import io.theficos.usuals.parse.ItemIdentity
import io.theficos.usuals.parse.Normalizer
import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.recipe.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.theficos.usuals.ui.recipe.*

internal class RepositoryRecipeStore(
    private val fetcher: RecipeFetcher,
    private val planner: IngredientReviewPlanner,
    private val items: ItemRepository,
    private val history: HistoryRepository,
    private val access: () -> RecipeModelAccess?,
    private val budget: ModelBudget,
    private val clock: () -> Long = System::currentTimeMillis,
    private val markdown: MarkdownIngredients = MarkdownIngredients(),
    private val files: RecipeImportFiles = NoRecipeImportFiles,
    private val pantryLoad: (String) -> Map<String, Boolean> = { emptyMap() },
    private val pantrySave: (String, String, Boolean) -> Unit = { _, _, _ -> },
    private val imageCapabilities: ImageCapabilityCache = ImageCapabilityCache(),
    private val packSupported: suspend (String) -> Boolean = { true },
) : RecipeStore {
    override suspend fun read(url: String): RecipeLoad = when (val result = fetcher.fetch(url)) {
        is RecipeFetch.Failed -> RecipeLoad.Failed(result.problem, httpCode = result.httpCode)
        is RecipeFetch.Read -> if (result.documents.size > 1) RecipeLoad.Choices(result.url, result.documents)
            else result.document?.let { choose(result.url, it) } ?: RecipeLoad.Unstructured(result.url, result.prose, result.proseTruncated)
    }

    override fun disclosure(): ModelDisclosure = access()?.let { ModelDisclosure(true, it.serverLabel, it.providerLabel) } ?: ModelDisclosure()
    private suspend fun loadPantry(): Map<String, Boolean> {
        val scope = items.currentListId()
        return withContext(Dispatchers.IO) { pantryLoad(scope) }
    }
    private suspend fun plan(lines: List<String>, checked: Set<Int> = emptySet()) =
        planner.plan(lines, history.snapshot(), items.items(), clock(), checked, loadPantry())
    private suspend fun planParsed(lines: List<Pair<String, ParsedItem>>) =
        planner.planParsed(lines, history.snapshot(), items.items(), clock(), loadPantry())
    override suspend fun choose(url: String, document: RecipeDocument): RecipeLoad =
        RecipeLoad.Review(url, document.title, document.servings, plan(document.ingredients), sourceIngredientCount = document.sourceIngredientCount)
    override suspend fun revise(review: RecipeLoad.Review, index: Int, item: ParsedItem): RecipeLoad.Review {
        require(item.name.any(Char::isLetter) && item.quantity?.amount?.let { it.isFinite() && it > 0 && it <= 1e9 } != false)
        return replanned(review, review.rows.mapIndexed { i, row -> row.original to if (i == index) item else row.item })
    }
    override suspend fun setTotal(review: RecipeLoad.Review, row: IngredientReview): RecipeLoad.Review {
        val version = row.listedVersion ?: return review.copy(totalFailed = true)
        val wanted = row.item.quantity ?: return review.copy(totalFailed = true)
        if (!row.canSetTotal || row !in review.rows || !packSupported(version.list)) return review.copy(totalFailed = true)
        // Read and apply in one transaction. Never silently retarget a replacement row.
        val applied = items.transaction {
            if (version.list != items.currentListId()) return@transaction false
            val current = items.items(version.list).singleOrNull { ItemIdentity.key(it, version.aliases) == row.key }
                ?: return@transaction false
            if (current.checked || current.version != version || current.quantity != row.listed) return@transaction false
            items.setRecipeTotal(current.id, wanted, version)
        }
        return replanned(review, review.rows.map { it.original to it.item }).copy(totalFailed = !applied)
    }

    override suspend fun pantry(review: RecipeLoad.Review, key: String, keep: Boolean): RecipeLoad.Review {
        val scope = items.currentListId()
        withContext(Dispatchers.IO) { pantrySave(scope, key, keep) }
        return replanned(review, review.rows.map { it.original to it.item })
    }

    private suspend fun replanned(review: RecipeLoad.Review, lines: List<Pair<String, ParsedItem>>): RecipeLoad.Review {
        val rows = planParsed(lines).map { row ->
            val sources = row.sourceIndexes.map { review.rows[it] }
            row.copy(checked = sources.all { it.checked },
                sourceIndexes = row.sourceIndexes.flatMap { index ->
                    review.rows[index].sourceIndexes.ifEmpty { setOf(index) }
                }.toSet())
        }
        return review.copy(rows = rows, totalFailed = false)
    }

    override suspend fun model(url: String, text: String): RecipeLoad {
        val selected = access() ?: return RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONFIGURED)
        if (!selected.isCurrent()) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONNECTED)
        val model = selected.client
        if (!selected.serverManaged && !budget.tryConsume()) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.BUDGET)
        val parsed = model.parseUtterance(text.take(30_000))
        if (!selected.isCurrent()) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONNECTED)
        if (parsed.isEmpty()) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.EMPTY)
        return RecipeLoad.Review(url, null, null,
            planParsed(parsed.map { it.name to it }), viaModel = true)
    }

    override suspend fun markdown(text: String, emojiQuantities: Boolean): RecipeLoad = try {
        val document = markdown.read(text, emojiQuantities)
        RecipeLoad.Review("", document.title, null,
            plan(document.ingredients, document.checked))
    } catch (_: IllegalArgumentException) { RecipeLoad.Failed(importProblem = ImportProblem.TOO_LARGE) }

    override suspend fun markdownFile(uri: String, emojiQuantities: Boolean): RecipeLoad = importing { markdown(files.markdown(uri), emojiQuantities) }
    override suspend fun review(parsed: List<ParsedItem>): RecipeLoad {
        if (parsed.size > MarkdownIngredients.MAX_ITEMS) return RecipeLoad.Failed(importProblem = ImportProblem.TOO_LARGE)
        return RecipeLoad.Review("", null, null,
            planParsed(parsed.map { it.name to it }))
    }
    override suspend fun photoPreview(uri: String): RecipeLoad = importing {
        try { RecipeLoad.Photo(files.photo(uri)) } finally { files.releaseCamera(uri) }
    }
    override fun cameraUri(): String = files.cameraUri()
    override fun releaseCamera(uri: String) = files.releaseCamera(uri)
    override suspend fun photo(image: io.theficos.usuals.llm.ModelImage): RecipeLoad {
        val selected = access() ?: return RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONFIGURED)
        if (!selected.isCurrent()) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONNECTED)
        val model = selected.client
        if (!selected.serverManaged && budget.remaining() < imageCapabilities.requiredCalls(model)) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.BUDGET)
        val capability = imageCapabilities.check(model) { selected.serverManaged || budget.tryConsume() }
            ?: return RecipeLoad.Failed(modelProblem = RecipeModelProblem.BUDGET)
        capability.problem?.let { return RecipeLoad.Failed(callProblem = it) }
        if (!capability.reachable) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONNECTED)
        if (!capability.supportsImages || !capability.supportsStructuredOutput) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.NO_IMAGES)
        if (!selected.isCurrent()) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONNECTED)
        if (!selected.serverManaged && !budget.tryConsume()) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.BUDGET)
        val parsed = model.parseImage(image)
        if (!selected.isCurrent()) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONNECTED)
        if (parsed.isEmpty()) return RecipeLoad.Failed(modelProblem = RecipeModelProblem.EMPTY)
        return RecipeLoad.Review("", null, null,
            planParsed(parsed.map { it.name to it }), viaModel = true)
    }
    private suspend fun importing(read: suspend () -> RecipeLoad): RecipeLoad = try { read() }
        catch (problem: ImportFailure) { RecipeLoad.Failed(importProblem = problem.problem) }

    /** Writes in bounded batches, each its own short transaction, so the list stays usable while a long note lands. */
    override val batchSize = ItemRepository.IMPORT_BATCH
    override suspend fun add(rows: List<IngredientReview>, scope: String) {
        check(packSupported(scope))
        val fresh = items.transaction {
            val aliases = history.snapshot(scope).aliases.associate { it.fromKey to it.toKey }
            val present = items.items(scope).map { ItemIdentity.key(it, aliases) }.toMutableSet()
            rows.filter { row -> ItemIdentity.resolve(Normalizer.normalize(row.item.name), aliases).let { it.isNotBlank() && present.add(it) } }
        }
        for (batch in fresh.chunked(ItemRepository.IMPORT_BATCH)) items.addBatch(batch.map { it.item to it.checked }, scope, ifAbsent = true)
    }
}
