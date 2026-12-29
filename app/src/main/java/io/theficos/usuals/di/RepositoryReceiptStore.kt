package io.theficos.usuals.di

import androidx.room.withTransaction
import io.theficos.usuals.data.local.*
import io.theficos.usuals.llm.*
import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.parse.IngredientLineParser
import io.theficos.usuals.ui.history.*
import io.theficos.usuals.ui.recipe.RecipeImportFiles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*
import java.util.Base64

internal class RepositoryReceiptStore(private val database: UsualsDatabase, private val history: HistoryRepository,
    private val files: ReceiptFiles, private val imports: RecipeImportFiles, private val parser: IngredientLineParser,
    private val budget: ModelBudget, private val access: () -> RecipeModelAccess?,
    private val commit: suspend (suspend () -> Unit) -> Unit = { it() }, private val binding: () -> String = { "local" }) : ReceiptStore {
    override val revision = MutableStateFlow(0)
    override fun disclosure() = runCatching { access()?.let { io.theficos.usuals.ui.recipe.ModelDisclosure(true, it.serverLabel, it.providerLabel) } }
        .getOrNull() ?: io.theficos.usuals.ui.recipe.ModelDisclosure()
    private data class Inventory(val trips: Set<String>, val revision: Int, val ids: Set<String>)
    private val inventory = mutableMapOf<String, Inventory>()
    private val imageCapabilities = ImageCapabilityCache()
    override suspend fun ids(scope: String): Set<String> = withContext(Dispatchers.IO) { database.withTransaction {
        val trips = database.historyDao().trips(scope).map { it.id }.toSet()
        synchronized(inventory) { inventory[scope] }?.takeIf { it.trips == trips && it.revision == revision.value }?.ids
            ?: files.pruneAndList(scope, trips).also { ids -> synchronized(inventory) { inventory[scope] = Inventory(trips, revision.value, ids) } }
    } }
    /** Only metadata and directory names are read under Room, never image bytes. */
    private val sweeping = kotlinx.coroutines.sync.Mutex()
    suspend fun maintain() = withContext(Dispatchers.IO) {
        if (!files.hasReceipts() || !sweeping.tryLock()) return@withContext
        try {
            database.withTransaction { files.prune(validTrips(database.listDao().all())) }
        } finally { sweeping.unlock() }
    }
    private suspend fun validTrips(lists: List<ListEntity>) = lists.filter { files.hasFolder(it.id) }
        .associate { list -> list.id to database.historyDao().trips(list.id).map { it.id }.toSet() }
    private suspend fun checkScope(scope: String, trip: String? = null) {
        if (database.listDao().selected() != scope || database.listDao().find(scope)?.archived != false ||
            (trip != null && database.historyDao().trips(scope).none { it.id == trip })) throw ReceiptFailure(ReceiptProblem.SCOPE)
    }
    override suspend fun load(scope: String, trip: String): ModelImage? = withContext(Dispatchers.IO) {
        database.withTransaction { checkScope(scope, trip); files.load(scope, trip) }
    }
    override suspend fun photo(uri: String) = imports.photo(uri)
    override fun cameraUri() = imports.cameraUri()
    override fun releaseCamera(uri: String) = imports.releaseCamera(uri)
    override suspend fun read(image: ModelImage): String {
        val selected = access() ?: throw ReceiptFailure(ReceiptProblem.NOT_CONFIGURED)
        fun current() { if (!selected.isCurrent()) throw ReceiptFailure(ReceiptProblem.SCOPE) }
        fun consume() { if (!selected.serverManaged && !budget.tryConsume()) throw ReceiptFailure(ReceiptProblem.BUDGET) }
        current()
        if (!selected.serverManaged && budget.remaining() < imageCapabilities.requiredCalls(selected.client)) throw ReceiptFailure(ReceiptProblem.BUDGET)
        val capability = imageCapabilities.check(selected.client) { consume(); true } ?: throw ReceiptFailure(ReceiptProblem.BUDGET)
        capability.problem?.let { throw ReceiptFailure(ReceiptProblem.MODEL, it) }
        if (!capability.reachable) throw ReceiptFailure(ReceiptProblem.UNREACHABLE)
        if (!capability.supportsImages) throw ReceiptFailure(ReceiptProblem.NO_IMAGES)
        if (!capability.supportsStructuredOutput) throw ReceiptFailure(ReceiptProblem.NO_STRUCTURE)
        current(); consume()
        val rows = selected.client.parseImage(image)
        current()
        if (rows.isEmpty()) throw ReceiptFailure(ReceiptProblem.EMPTY)
        require(rows.size <= 500)
        // Editable input data, using unit tokens understood by the existing ingredient parser.
        return rows.joinToString("\n") { row -> row.quantity?.let { quantity ->
            val unit = when (quantity.unit) { MeasureUnit.PIECE -> "pieces"; MeasureUnit.GRAM -> "g"; MeasureUnit.KILOGRAM -> "kg"
                MeasureUnit.MILLILITRE -> "ml"; MeasureUnit.LITRE -> "l"; MeasureUnit.PACK -> "pack" }
            listOf(io.theficos.usuals.ui.list.editableAmount(quantity, java.util.Locale.ROOT), unit, row.name).filter { it.isNotBlank() }.joinToString(" ")
        } ?: row.name }
    }
    override fun preview(text: String): List<ReceiptLinePreview> = text.lineSequence().mapIndexedNotNull { index, line ->
        if (line.isBlank()) null else ReceiptLinePreview(index + 1, line, if (text.length <= 30_000 && index < 500) parser.parse(line)?.takeIf { it.name.isNotBlank() && it.name.length <= 1000 && it.quantity?.let { quantity -> quantity.amount.isFinite() && quantity.amount >= 0 } != false } else null)
    }.take(501).toList()
    override suspend fun save(scope: String, trip: String?, image: ModelImage, text: String?, date: Long): String = withContext(Dispatchers.IO) {
        val account = binding()
        val parsed = if (trip == null) {
            if (text == null || text.length > 30_000) throw ReceiptFailure(ReceiptProblem.EMPTY)
            val preview = preview(text)
            if (preview.isEmpty() || preview.any { it.item == null }) throw ReceiptFailure(ReceiptProblem.EMPTY)
            preview.map { requireNotNull(it.item) }
        } else emptyList()
        var saved: String? = null
        commit { database.withTransaction {
            if (binding() != account) throw ReceiptFailure(ReceiptProblem.SCOPE)
            checkScope(scope, trip)
            val id = trip ?: requireNotNull(history.importPast(parsed, date)).trip.id
            try { files.save(scope, id, image) }
            catch (failure: Exception) { if (trip == null) files.remove(scope, id); throw failure }
            saved = id
        } }
        requireNotNull(saved).also { revision.update { it + 1 } }
    }
    override suspend fun remove(scope: String, trip: String) = withContext(Dispatchers.IO) {
        val account = binding()
        commit { database.withTransaction { if (binding() != account) throw ReceiptFailure(ReceiptProblem.SCOPE); checkScope(scope, trip); files.remove(scope, trip) } }
        revision.update { it + 1 }
    }
    suspend fun exportSummary(): ArchiveSummary = withContext(Dispatchers.IO) {
        val (count, valid) = database.withTransaction {
            val lists = database.listDao().all()
            lists.size.coerceAtLeast(1) to validTrips(lists)
        }
        ArchiveSummary(count, valid.entries.sumOf { (scope, trips) -> files.ids(scope, trips).size })
    }
    suspend fun writePhotos(output: java.io.OutputStream, valid: Map<String, Set<String>>) = withContext(Dispatchers.IO) {
        var first = true
        valid.forEach { (scope, trips) -> trips.forEach { trip ->
            files.load(scope, trip)?.let { image ->
                if (!first) output.write(','.code)
                first = false
                val entry = buildJsonObject { put("listId", scope); put("tripId", trip); put("jpeg", Base64.getEncoder().encodeToString(image.bytes())) }
                output.write(entry.toString().toByteArray(Charsets.UTF_8))
            }
        } }
    }
    suspend fun importPhotos(photos: List<ArchivedReceipt>) {
        val lists = database.listDao().all()
        photos.forEach { photo ->
            val destination = lists.archiveDestination(photo.scope, photo.shared).existing
                ?: throw IllegalArgumentException("receipt list")
            require(database.historyDao().trips(destination.id).any { it.id == photo.trip })
            // Never overwrite a receipt already held on this phone during an archive merge.
            if (!files.has(destination.id, photo.trip)) files.save(destination.id, photo.trip, photo.image)
        }
        revision.update { it + 1 }
    }
}
internal class ArchivedReceipt(val scope: String, val trip: String, val image: ModelImage, val shared: Boolean)
