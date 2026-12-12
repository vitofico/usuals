package io.theficos.usuals.ui.history

import io.theficos.usuals.model.FinishedTrip
import io.theficos.usuals.model.HistorySnapshot
import io.theficos.usuals.model.ItemId
import io.theficos.usuals.model.Item
import io.theficos.usuals.model.ShoppingSnapshot
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface HistoryStore {
    companion object { const val MAX_ARCHIVE_BYTES = io.theficos.usuals.data.local.ShoppingArchiveContract.MAX_BYTES }

    suspend fun rebuy(rows: List<io.theficos.usuals.model.Purchase>, scope: String): Int = 0
    fun observe(): Flow<HistorySnapshot>
    suspend fun finish(onlyIds: Set<ItemId>? = null): FinishedTrip?
    suspend fun finishVersions(versions: List<io.theficos.usuals.model.ItemVersion>, onlyIds: Set<ItemId>? = null): FinishedTrip? = finish(onlyIds)
    suspend fun undo(tripId: String): Boolean
    suspend fun deleteTrip(tripId: String, scope: String): Boolean
    val recovery: Flow<ArchiveRecoveryStatus> get() = flowOf(ArchiveRecoveryStatus())
    suspend fun retryRecovery() {}
    suspend fun discardRecovery() {}
    suspend fun selectedName(): String = ""
    suspend fun listName(scope: String): String = selectedName()
    suspend fun previewJson(text: String): io.theficos.usuals.data.local.ShoppingArchivePreview = io.theficos.usuals.data.local.ShoppingArchivePreview(emptyList())
    suspend fun exportJson(includeReceipts: Boolean): String = exportJson()
    suspend fun writeArchive(output: java.io.OutputStream, includeReceipts: Boolean) { output.write(exportJson(includeReceipts).toByteArray(Charsets.UTF_8)) }
    suspend fun exportSummary() = ArchiveSummary(1, 0)
    suspend fun exportJson(): String
    suspend fun importJson(text: String)
    suspend fun importReviewedJson(text: String, scope: String) = importJson(text)
    fun pastItemCount(text: String): Int = 0
    suspend fun importPast(text: String, date: Long, operationId: String, scope: String): FinishedTrip? = importPast(text, date)
    suspend fun importPast(text: String, date: Long): FinishedTrip?
}

/** Production reads the selected list's rows and history in one Room transaction. */
interface ScopedHistoryStore : HistoryStore {
    fun observeShopping(): Flow<ShoppingSnapshot>
}

fun HistoryStore.shopping(items: Flow<List<Item>>): Flow<ShoppingSnapshot> =
    if (this is ScopedHistoryStore) observeShopping()
    else combine(items, observe()) { rows, history -> ShoppingSnapshot(items = rows, history = history) }

/** Used only when a view model is rendered without the production graph. */
object NoHistoryStore : HistoryStore {
    override fun observe() = flowOf(HistorySnapshot())
    override suspend fun finish(onlyIds: Set<ItemId>?) = null
    override suspend fun undo(tripId: String) = false
    override suspend fun deleteTrip(tripId: String, scope: String) = false
    override suspend fun exportJson() = ""
    override suspend fun importJson(text: String) = Unit
    override suspend fun importPast(text: String, date: Long) = null
}

data class ArchiveSummary(val lists: Int, val photos: Int)

class HistoryDeletionUnsupported : IllegalStateException()

interface PromptMemory {
    fun claim(type: String, batch: String): Boolean
}

class InMemoryPromptMemory : PromptMemory {
    private val shown = mutableMapOf<String, String>()
    override fun claim(type: String, batch: String): Boolean {
        if (shown[type] == batch) return false
        shown[type] = batch
        return true
    }
}

/** Export wrappers pass one document onward rather than reparsing intermediate JSON strings. */
interface ShoppingDocumentSource { suspend fun shoppingDocument(): kotlinx.serialization.json.JsonObject }

data class ArchiveRecoveryStatus(val pending: Boolean = false, val accountMismatch: Boolean = false)
