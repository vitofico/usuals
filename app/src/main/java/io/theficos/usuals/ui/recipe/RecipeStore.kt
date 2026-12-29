package io.theficos.usuals.ui.recipe

import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.recipe.IngredientReason
import io.theficos.usuals.recipe.IngredientReview
import io.theficos.usuals.recipe.RecipeProblem
import io.theficos.usuals.recipe.RecipeDocument
import io.theficos.usuals.llm.ModelImage
import io.theficos.usuals.llm.ModelProblem

enum class RecipeModelProblem { NOT_CONFIGURED, BUDGET, EMPTY, NOT_CONNECTED, NO_IMAGES }
enum class ImportProblem { READ, TOO_LARGE, INVALID_IMAGE, INVALID_MARKDOWN }
enum class RecipeSource { MARKDOWN, URL, PHOTO }
sealed interface RecipeLoad {
    data class Review(val url: String, val title: String?, val servings: String?, val rows: List<IngredientReview>, val viaModel: Boolean = false, val sourceIngredientCount: Int = rows.size, val totalFailed: Boolean = false, val changeFailed: Boolean = false) : RecipeLoad {
        /** Rows still to buy: neither on the list nor usually kept at home. */
        val wanted: Set<Int> get() = rows.indices.filter { rows[it].reason != IngredientReason.ON_LIST && rows[it].reason != IngredientReason.PANTRY }.toSet()
    }
    data class Choices(val url: String, val documents: List<RecipeDocument>) : RecipeLoad
    data class Unstructured(val url: String, val text: String, val truncated: Boolean = false, val failure: Failed? = null) : RecipeLoad
    data class Photo(val image: ModelImage) : RecipeLoad
    /** [callProblem] is why a model that was asked did not answer. */
    data class Failed(val problem: RecipeProblem? = null, val modelProblem: RecipeModelProblem? = null, val httpCode: Int? = null,
        val importProblem: ImportProblem? = null, val callProblem: ModelProblem? = null) : RecipeLoad
}
data class RecipeUiState(val url: String = "", val busy: Boolean = false, val result: RecipeLoad? = null, val selected: Set<Int> = emptySet(),
    val source: RecipeSource = if (url.isBlank()) RecipeSource.MARKDOWN else RecipeSource.URL, val markdown: String = "", val fromShare: Boolean = false, val disclosure: ModelDisclosure = ModelDisclosure(), val scope: String = "")

interface RecipeStore {
    val batchSize: Int get() = 100
    suspend fun choose(url: String, document: RecipeDocument): RecipeLoad = RecipeLoad.Failed()
    suspend fun revise(review: RecipeLoad.Review, index: Int, item: ParsedItem): RecipeLoad.Review = review
    suspend fun setTotal(review: RecipeLoad.Review, row: IngredientReview): RecipeLoad.Review = review.copy(totalFailed = true)
    suspend fun pantry(review: RecipeLoad.Review, key: String, keep: Boolean): RecipeLoad.Review = review
    fun disclosure(): ModelDisclosure = ModelDisclosure()
    suspend fun read(url: String): RecipeLoad
    suspend fun model(url: String, text: String): RecipeLoad
    suspend fun markdown(text: String, emojiQuantities: Boolean = false): RecipeLoad = RecipeLoad.Failed(importProblem = ImportProblem.READ)
    suspend fun review(parsed: List<ParsedItem>): RecipeLoad = RecipeLoad.Failed(importProblem = ImportProblem.READ)
    suspend fun markdownFile(uri: String, emojiQuantities: Boolean = false): RecipeLoad = RecipeLoad.Failed(importProblem = ImportProblem.READ)
    suspend fun photoPreview(uri: String): RecipeLoad = RecipeLoad.Failed(importProblem = ImportProblem.READ)
    suspend fun photo(image: ModelImage): RecipeLoad = RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONFIGURED)
    fun cameraUri(): String? = null
    fun releaseCamera(uri: String) = Unit
    suspend fun add(rows: List<IngredientReview>, scope: String)
}

interface RecipeImportFiles {
    suspend fun markdown(uri: String): String
    suspend fun photo(uri: String): ModelImage
    fun cameraUri(): String
    fun releaseCamera(uri: String)
}
class ImportFailure(val problem: ImportProblem) : Exception(problem.name)
object NoRecipeImportFiles : RecipeImportFiles {
    override suspend fun markdown(uri: String): String = throw ImportFailure(ImportProblem.READ)
    override suspend fun photo(uri: String): ModelImage = throw ImportFailure(ImportProblem.READ)
    override fun cameraUri(): String = throw ImportFailure(ImportProblem.READ)
    override fun releaseCamera(uri: String) = Unit
}
object NoRecipeStore : RecipeStore {
    override suspend fun read(url: String) = RecipeLoad.Failed(RecipeProblem.UNREACHABLE)
    override suspend fun model(url: String, text: String) = RecipeLoad.Failed(modelProblem = RecipeModelProblem.NOT_CONFIGURED)
    override suspend fun add(rows: List<IngredientReview>, scope: String) = Unit
}

data class ModelDisclosure(val configured: Boolean = false, val server: String? = null, val provider: String? = null)
