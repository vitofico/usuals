package io.theficos.usuals.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.theficos.usuals.model.HistorySnapshot
import io.theficos.usuals.smart.ShoppingStats
import io.theficos.usuals.smart.shoppingStats
import io.theficos.usuals.ui.basket.BasketOverview
import io.theficos.usuals.ui.basket.BasketSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.delay
import io.theficos.usuals.data.local.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

enum class HistoryNotice { IMPORTED, EXPORTED, INVALID_FILE, INVALID_DATE, EMPTY_LIST, FAILED, REBOUGHT, RECEIPT_SAVED, DELETED, DELETE_UNSUPPORTED, FILE_SIZE, FILE_VERSION, FILE_READ, FILE_WRITE, RECOVERY, PASSPHRASE, PROTECTION_LOST }
data class HistoryUiState(val history: HistorySnapshot = HistorySnapshot(), val notice: HistoryNotice? = null,
    val scope: String = "", val query: String = "", val selected: Set<String> = emptySet(), val added: Int = 0,
    /** Basket overview per trip id, empty while the overview is off. */
    val baskets: Map<String, BasketOverview> = emptyMap(), val receiptIds: Set<String> = emptySet(),
    val stats: ShoppingStats = ShoppingStats(), val listName: String = "", val importing: Boolean = false,
    val visiblePurchases: Map<String, List<io.theficos.usuals.model.Purchase>> = emptyMap(), val retainedSince: Long? = null,
    val partialTrips: Set<String> = emptySet())
data class PendingHistoryImport(val text: String, val preview: ShoppingArchivePreview, val scope: String)
data class PendingPastImport(val text: String, val date: String, val agedOut: Int)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HistoryViewModel(
    private val store: HistoryStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId? = null,
    private val basket: BasketSource? = null,
    private val receipts: ReceiptStore = NoReceiptStore,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val notice = MutableStateFlow<HistoryNotice?>(null)
    private val query = MutableStateFlow("")
    private data class Selection(val scope: String = "", val ids: Set<String> = emptySet())
    private val selected = MutableStateFlow(Selection())
    private var rebuying = false
    private var deleting = false
    private val added = MutableStateFlow(0)
    private val importing = MutableStateFlow(false)
    private var pastOperation: Triple<String, String, String>? = null
    private val pending = MutableStateFlow<PendingHistoryImport?>(null)
    val pendingImport = pending.asStateFlow()
    private val pendingPast = MutableStateFlow<PendingPastImport?>(null)
    val pastWarning = pendingPast.asStateFlow()
    fun cancelPastWarning() { pendingPast.value = null }
    fun confirmPastWarning() { pendingPast.value?.let { pendingPast.value = null; importPast(it.text, it.date, confirmed = true) } }
    private class Sourced(val scope: String, val history: HistorySnapshot, val baskets: Map<String, BasketOverview>, val stats: ShoppingStats,
        val name: String, val existing: Set<String>, val names: List<Pair<io.theficos.usuals.model.Purchase, String>>) {
        val retainedSince = history.purchases.minOfOrNull { it.boughtAt }
        val partial = if (history.purchases.size >= io.theficos.usuals.sync.Reducer.PURCHASE_HISTORY)
            history.trips.map { it.id }.toSet() - history.purchases.map { it.tripId }.toSet() +
                history.purchases.filter { it.boughtAt == retainedSince }.map { it.tripId }
        else emptySet()
    }
    private val histories = (if (store is ScopedHistoryStore) store.observeShopping().map { Triple(it.listId, it.history, store.listName(it.listId)) }
        else store.observe().map { Triple("", it, store.selectedName()) }).distinctUntilChanged().mapLatest { (scope, history, name) ->
            Sourced(scope, history, baskets(history), shoppingStats(clock(), history), name,
                history.purchases.mapTo(mutableSetOf()) { it.id.value }, history.purchases.map { it to folded(it.name) })
        }.retryWhen { failure, attempt ->
            if (failure is CancellationException) throw failure
            fileFailed(failure)
            delay(1_000L shl attempt.coerceAtMost(5).toInt())
            true
        }.flowOn(workDispatcher)
    private val inventories = combine(histories, receipts.revision) { source, _ -> source }.mapLatest { source ->
        source to try { receipts.ids(source.scope) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { emptySet() }
    }.flowOn(workDispatcher)
    private data class Filtered(val source: Sourced, val receipts: Set<String>, val query: String, val rows: Map<String, List<io.theficos.usuals.model.Purchase>>)
    private val filtered = combine(inventories, query) { inventory, text -> inventory to text }.mapLatest { (inventory, text) ->
        val (source, photos) = inventory
        val matches = historyMatcher(text, namesAlreadyFolded = true)
        val rows = source.names.asSequence().filter { matches(it.second) }.map { it.first }.groupBy { it.tripId }
        Filtered(source, photos, text, rows)
    }.flowOn(workDispatcher)
    val state: StateFlow<HistoryUiState> = combine(filtered, notice, selected, added, importing) { filtered, message, ids, count, busy ->
        val source = filtered.source
        HistoryUiState(source.history, message, source.scope, filtered.query, ids.takeIf { it.scope == source.scope }?.ids.orEmpty().intersect(source.existing),
            count, source.baskets, filtered.receipts, source.stats, source.name, busy, filtered.rows,
            source.retainedSince, source.partial)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HistoryUiState())

    val recovery = store.recovery.stateIn(viewModelScope, SharingStarted.Eagerly, ArchiveRecoveryStatus())
    fun retryRecovery() { viewModelScope.launch { try { store.retryRecovery() } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { fileFailed(failure) } } }
    fun discardRecovery() { viewModelScope.launch { store.discardRecovery() } }

    val receipt = ReceiptEditor(viewModelScope, receipts, ::today, zone) { scope -> if (state.value.scope == scope) notice.value = HistoryNotice.RECEIPT_SAVED }
    init { viewModelScope.launch { state.map { it.scope }.distinctUntilChanged().collect(receipt::scopeChanged) } }
    fun openReceipt(trip: String? = null) {
        val current = state.value
        if (trip != null && current.history.trips.none { it.id == trip }) return
        val date = current.history.trips.firstOrNull { it.id == trip }?.let { Instant.ofEpochMilli(it.closedAt).atZone(zone ?: ZoneId.systemDefault()).toLocalDate().toString() } ?: today()
        receipt.open(current.scope, trip, date)
    }

    /** Read from the phone's saved product details only; a failed read leaves the trips without the section. */
    private suspend fun baskets(history: HistorySnapshot): Map<String, BasketOverview> {
        val source = basket?.takeIf { it.enabled() } ?: return emptyMap()
        return try { source.forTrips(history) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { emptyMap() }
    }

    fun search(text: String) { query.value = text }
    fun select(id: String) {
        val current = state.value
        if (current.history.purchases.none { it.id.value == id }) return
        val ids = selected.value.takeIf { it.scope == current.scope }?.ids.orEmpty()
        selected.value = Selection(current.scope, if (id in ids) ids - id else ids + id)
    }
    fun selectTrip(id: String) {
        val current = state.value
        // The text field can be one query ahead while filtering on a background dispatcher.
        val ids = current.visiblePurchases[id].orEmpty().mapTo(mutableSetOf()) { it.id.value }
        if (ids.isEmpty()) return
        val previous = selected.value.takeIf { it.scope == current.scope }?.ids.orEmpty()
        selected.value = Selection(current.scope, if (previous.containsAll(ids)) previous - ids else previous + ids)
    }
    fun clearSelection() { selected.value = Selection() }
    fun rebuy() {
        val snapshot = state.value
        val rows = snapshot.history.purchases.filter { it.id.value in snapshot.selected }
        if (rows.isEmpty() || rebuying) return
        rebuying = true
        notice.value = null
        viewModelScope.launch {
            try {
                added.value = store.rebuy(rows, snapshot.scope)
                if (state.value.scope == snapshot.scope) selected.value = Selection(snapshot.scope, selected.value.ids - snapshot.selected)
                notice.value = HistoryNotice.REBOUGHT
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice.value = HistoryNotice.FAILED }
            finally { rebuying = false }
        }
    }

    fun today(): String = Instant.ofEpochMilli(clock()).atZone(zone ?: ZoneId.systemDefault()).toLocalDate().toString()
    fun deleteTrip(tripId: String, scope: String) {
        val current = state.value
        if (deleting || current.scope != scope || current.history.trips.none { it.id == tripId }) return
        deleting = true
        notice.value = null
        viewModelScope.launch {
            try {
                val deleted = store.deleteTrip(tripId, scope)
                if (state.value.scope == scope) notice.value = if (deleted) HistoryNotice.DELETED else HistoryNotice.FAILED
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: HistoryDeletionUnsupported) { if (state.value.scope == scope) notice.value = HistoryNotice.DELETE_UNSUPPORTED }
            catch (_: Exception) { if (state.value.scope == scope) notice.value = HistoryNotice.FAILED }
            finally { deleting = false }
        }
    }
    fun dismissNotice() { notice.value = null }
    fun fileFailed(failure: Throwable? = null, reading: Boolean = false) { notice.value = when (failure) {
        is ShoppingArchiveFailure -> when (failure.problem) {
            ArchiveProblem.SIZE -> HistoryNotice.FILE_SIZE
            ArchiveProblem.VERSION -> HistoryNotice.FILE_VERSION
            ArchiveProblem.READ -> HistoryNotice.FILE_READ
            ArchiveProblem.WRITE -> HistoryNotice.FILE_WRITE
            ArchiveProblem.RECOVERY -> HistoryNotice.RECOVERY
            ArchiveProblem.INVALID -> HistoryNotice.INVALID_FILE
        }
        is ArchivePassphraseRejected -> HistoryNotice.PASSPHRASE
        is ArchiveProtectionLost -> HistoryNotice.PROTECTION_LOST
        is IllegalArgumentException -> HistoryNotice.INVALID_FILE
        null -> HistoryNotice.FAILED
        else -> if (reading) HistoryNotice.FILE_READ else HistoryNotice.FILE_WRITE
    } }

    suspend fun exportJson(includeReceipts: Boolean = true): String = store.exportJson(includeReceipts)
    suspend fun stageExport(directory: java.io.File, includeReceipts: Boolean): java.io.File = withContext(Dispatchers.IO) {
        val staged = java.io.File.createTempFile("usuals-snapshot-", ".json", directory)
        try { staged.outputStream().use { store.writeArchive(it, includeReceipts) }; staged }
        catch (failure: Exception) { staged.delete(); throw failure }
    }
    suspend fun exportSummary() = store.exportSummary()
    suspend fun prepareImport(text: String) {
        val scope = state.value.scope
        val preview = store.previewJson(text)
        if (state.value.scope != scope) throw ShoppingArchiveFailure(ArchiveProblem.INVALID)
        pending.value = PendingHistoryImport(text, preview, scope)
    }
    fun cancelImport() { if (!importing.value) pending.value = null }
    fun confirmImport() {
        val draft = pending.value ?: return
        if (importing.value) return
        if (state.value.scope != draft.scope) { pending.value = null; notice.value = HistoryNotice.FAILED; return }
        viewModelScope.launch { importJson(draft.text, draft.scope); if (notice.value == HistoryNotice.IMPORTED) pending.value = null }
    }
    fun exported() { notice.value = HistoryNotice.EXPORTED }

    suspend fun importJson(text: String, scope: String = state.value.scope) {
        if (importing.value) return
        importing.value = true
        notice.value = try {
            store.importReviewedJson(text, scope)
            HistoryNotice.IMPORTED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ShoppingArchiveFailure) {
            fileFailed(failure); notice.value
        } catch (_: IllegalArgumentException) { HistoryNotice.INVALID_FILE
        } catch (_: Exception) { HistoryNotice.FAILED
        } finally { importing.value = false }
    }

    fun importPast(text: String, date: String, confirmed: Boolean = false) {
        if (importing.value) return
        importing.value = true
        val scope = state.value.scope
        val operation = pastOperation?.takeIf { it.first == text && it.second == date }
            ?: Triple(text, date, java.util.UUID.randomUUID().toString()).also { pastOperation = it }
        viewModelScope.launch {
            try {
            val parsedDate = try {
                LocalDate.parse(date).also { require(!it.isAfter(LocalDate.parse(today()))) }
            } catch (_: DateTimeParseException) {
                notice.value = HistoryNotice.INVALID_DATE
                return@launch
            } catch (_: IllegalArgumentException) {
                notice.value = HistoryNotice.INVALID_DATE
                return@launch
            }
            val itemCount = withContext(workDispatcher) { store.pastItemCount(text) }
            val lost = (state.value.history.purchases.size + itemCount - io.theficos.usuals.sync.Reducer.PURCHASE_HISTORY).coerceAtLeast(0)
            if (!confirmed && lost > 0) { pendingPast.value = PendingPastImport(text, date, lost); return@launch }
            notice.value = try {
                val result = store.importPast(text, parsedDate.atStartOfDay(zone ?: ZoneId.systemDefault()).toInstant().toEpochMilli(), operation.third, scope)
                if (result == null) HistoryNotice.EMPTY_LIST else { pastOperation = null; HistoryNotice.IMPORTED }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                HistoryNotice.FAILED
            }
            } finally { importing.value = false }
        }
    }
}

private val MARKS = Regex("\\p{M}+")

private fun folded(value: String) = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
    .replace(MARKS, "").lowercase(java.util.Locale.ROOT)

/** Folds the query once: a search runs over every purchase on each keystroke. */
internal fun historyMatcher(query: String, namesAlreadyFolded: Boolean = false): (String) -> Boolean {
    val wanted = folded(query.trim())
    if (wanted.isEmpty()) return { true }
    return { name -> (if (namesAlreadyFolded) name else folded(name)).contains(wanted) }
}
