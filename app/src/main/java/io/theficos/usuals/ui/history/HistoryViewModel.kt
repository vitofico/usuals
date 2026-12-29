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
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

enum class HistoryNotice { IMPORTED, EXPORTED, INVALID_FILE, INVALID_DATE, EMPTY_LIST, FAILED, REBOUGHT, RECEIPT_SAVED, DELETED, DELETE_UNSUPPORTED, FILE_SIZE, FILE_VERSION, FILE_READ, FILE_WRITE, RECOVERY, PASSPHRASE, PROTECTION_LOST;
    val isProblem get() = this !in setOf(IMPORTED, EXPORTED, REBOUGHT, RECEIPT_SAVED, DELETED)
}
data class HistoryUiState(val history: HistorySnapshot = HistorySnapshot(), val notice: HistoryNotice? = null,
    /** Different for every notice, so the same one twice is told twice. */
    val noticeId: Int = 0,
    val scope: String = "", val query: String = "", val selected: Set<String> = emptySet(), val added: Int = 0,
    /** Basket overview per trip id, empty while the overview is off. */
    val baskets: Map<String, BasketOverview> = emptyMap(), val receiptIds: Set<String> = emptySet(),
    val stats: ShoppingStats = ShoppingStats(), val listName: String = "", val importing: Boolean = false,
    val visiblePurchases: Map<String, List<io.theficos.usuals.model.Purchase>> = emptyMap(), val retainedSince: Long? = null,
    val partialTrips: Set<String> = emptySet(), val loaded: Boolean = false)
data class PendingHistoryImport(val text: String, val preview: ShoppingArchivePreview, val scope: String)
/** A protected archive that waits for its passphrase; [rejected] when the last one did not open it. */
data class LockedArchive(val uri: String, val rejected: Boolean = false)
data class PendingPastImport(val text: String, val date: String, val agedOut: Int)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class HistoryViewModel(
    private val store: HistoryStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId? = null,
    private val basket: BasketSource? = null,
    private val receipts: ReceiptStore = NoReceiptStore,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val files: HistoryFiles = NoHistoryFiles,
    private val fileDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private data class Told(val notice: HistoryNotice? = null, val id: Int = 0)
    private val told = MutableStateFlow(Told())
    private var shown = 0
    private fun tell(notice: HistoryNotice?) = told.update { if (notice == null && it.notice == null) it else Told(notice, it.id + 1) }
    /** True once per notice, so a screen that is created again does not repeat an old one. */
    fun claimNotice(id: Int): Boolean = (id != shown).also { shown = id }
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
    /** True from the first failed read until one succeeds. Only the flow below touches it. */
    private var unreadable = false
    private val histories = (if (store is ScopedHistoryStore) store.observeShopping().map { Triple(it.listId, it.history, store.listName(it.listId)) }
        else store.observe().map { Triple("", it, store.selectedName()) }).distinctUntilChanged().mapLatest { (scope, history, name) ->
            Sourced(scope, history, baskets(history), shoppingStats(clock(), history), name,
                history.purchases.mapTo(mutableSetOf()) { it.id.value }, history.purchases.map { it to folded(it.name) })
        }.onEach { unreadable = false }.retryWhen { failure, attempt ->
            if (failure is CancellationException) throw failure
            // One notice is enough while the same failure repeats.
            if (!unreadable) { unreadable = true; tell(HistoryNotice.FAILED) }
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
    val state: StateFlow<HistoryUiState> = combine(filtered.map<Filtered, Filtered?> { it }.onStart { emit(null) }, told, selected, added, importing) { filtered, message, ids, count, busy ->
        // Emitted before the first read too, so a history that cannot be read says why.
        if (filtered == null) return@combine HistoryUiState(notice = message.notice, noticeId = message.id, importing = busy)
        val source = filtered.source
        HistoryUiState(source.history, message.notice, message.id, source.scope, filtered.query, ids.takeIf { it.scope == source.scope }?.ids.orEmpty().intersect(source.existing),
            count, source.baskets, filtered.receipts, source.stats, source.name, busy, filtered.rows,
            source.retainedSince, source.partial, loaded = true)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HistoryUiState())

    val recovery = store.recovery.stateIn(viewModelScope, SharingStarted.Eagerly, ArchiveRecoveryStatus())
    fun retryRecovery() { viewModelScope.launch { try { store.retryRecovery() } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { fileFailed(failure) } } }
    fun discardRecovery() { viewModelScope.launch { store.discardRecovery() } }

    val receipt = ReceiptEditor(viewModelScope, receipts, ::today, zone, files, fileDispatcher) { scope -> if (state.value.scope == scope) tell(HistoryNotice.RECEIPT_SAVED) }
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
        tell(null)
        viewModelScope.launch {
            try {
                added.value = store.rebuy(rows, snapshot.scope)
                if (state.value.scope == snapshot.scope) selected.value = Selection(snapshot.scope, selected.value.ids - snapshot.selected)
                tell(HistoryNotice.REBOUGHT)
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { tell(HistoryNotice.FAILED) }
            finally { rebuying = false }
        }
    }

    fun today(): String = Instant.ofEpochMilli(clock()).atZone(zone ?: ZoneId.systemDefault()).toLocalDate().toString()
    fun deleteTrip(tripId: String, scope: String) {
        val current = state.value
        if (deleting || current.scope != scope || current.history.trips.none { it.id == tripId }) return
        deleting = true
        tell(null)
        viewModelScope.launch {
            try {
                val deleted = store.deleteTrip(tripId, scope)
                if (state.value.scope == scope) tell(if (deleted) HistoryNotice.DELETED else HistoryNotice.FAILED)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: HistoryDeletionUnsupported) { if (state.value.scope == scope) tell(HistoryNotice.DELETE_UNSUPPORTED) }
            catch (_: Exception) { if (state.value.scope == scope) tell(HistoryNotice.FAILED) }
            finally { deleting = false }
        }
    }
    fun dismissNotice() = tell(null)
    fun fileFailed(failure: Throwable, reading: Boolean = false) = tell(problemOf(failure, reading))
    private fun problemOf(failure: Throwable, reading: Boolean = false): HistoryNotice = when (failure) {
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
        else -> if (reading) HistoryNotice.FILE_READ else HistoryNotice.FILE_WRITE
    }

    private val transferBusy = MutableStateFlow(false)
    /** True while a chosen document is read or written. */
    val transferring = transferBusy.asStateFlow()
    private val locked = MutableStateFlow<LockedArchive?>(null)
    val lockedArchive = locked.asStateFlow()
    fun forgetLockedArchive() { locked.value = null }

    /**
     * Writes the archive to [uri], or removes what a failure left there. Clears [secret] in every case.
     * A [protect]ed export whose passphrase did not survive the file picker writes nothing.
     */
    fun exportArchive(uri: String, includeReceipts: Boolean, secret: CharArray?, protect: Boolean = secret != null) = transfer(secret, reading = false) {
        var opened = false
        try {
            if (protect && secret == null) throw ArchiveProtectionLost()
            withContext(fileDispatcher) {
                val staged = java.io.File.createTempFile("usuals-snapshot-", ".json", files.temporary)
                try {
                    staged.outputStream().use { store.writeArchive(it, includeReceipts) }
                    files.write(uri).also { opened = true }.use { ArchiveFileCodec.writeFile(staged, it, secret, files.temporary) }
                } finally { staged.delete() }
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable + fileDispatcher) { files.discard(uri, opened) }
            throw failure
        }
        tell(HistoryNotice.EXPORTED)
    }
    /** Reads [uri] for review; nothing is imported before the person confirms. Clears [secret] in every case. */
    fun readArchive(uri: String, secret: CharArray? = null) = transfer(secret, reading = true) {
        locked.update { it?.copy(rejected = false) }
        try {
            withContext(fileDispatcher) { prepareImport(files.read(uri).use { ArchiveFileCodec.read(it, secret, files.temporary) }) }
            locked.value = null
        } catch (_: ArchivePassphraseRequired) { locked.value = LockedArchive(uri) }
        catch (failure: ArchivePassphraseRejected) { locked.value = LockedArchive(uri, rejected = true); throw failure }
    }
    private fun transfer(secret: CharArray?, reading: Boolean, work: suspend () -> Unit) {
        if (transferBusy.value) { secret?.fill('\u0000'); return }
        transferBusy.value = true
        // Started at once, so the passphrase is cleared even when the scope is already gone.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { work() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { fileFailed(failure, reading) }
            finally { secret?.fill('\u0000'); transferBusy.value = false }
        }
    }
    suspend fun exportSummary() = store.exportSummary()
    private suspend fun prepareImport(text: String) {
        val scope = state.value.scope
        val preview = store.previewJson(text)
        if (state.value.scope != scope) throw ShoppingArchiveFailure(ArchiveProblem.INVALID)
        // The review shows its own failures, not one from before it opened.
        tell(null)
        pending.value = PendingHistoryImport(text, preview, scope)
    }
    fun cancelImport() { if (!importing.value) pending.value = null }
    fun confirmImport() {
        val draft = pending.value ?: return
        if (importing.value) return
        if (state.value.scope != draft.scope) { pending.value = null; tell(HistoryNotice.FAILED); return }
        viewModelScope.launch { importJson(draft.text, draft.scope); if (told.value.notice == HistoryNotice.IMPORTED) pending.value = null }
    }

    suspend fun importJson(text: String, scope: String = state.value.scope) {
        if (importing.value) return
        importing.value = true
        tell(try {
            store.importReviewedJson(text, scope)
            HistoryNotice.IMPORTED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ShoppingArchiveFailure) {
            problemOf(failure)
        } catch (_: IllegalArgumentException) { HistoryNotice.INVALID_FILE
        } catch (_: Exception) { HistoryNotice.FAILED
        } finally { importing.value = false })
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
                tell(HistoryNotice.INVALID_DATE)
                return@launch
            } catch (_: IllegalArgumentException) {
                tell(HistoryNotice.INVALID_DATE)
                return@launch
            }
            val itemCount = withContext(workDispatcher) { store.pastItemCount(text) }
            val lost = (state.value.history.purchases.size + itemCount - io.theficos.usuals.sync.Reducer.PURCHASE_HISTORY).coerceAtLeast(0)
            if (!confirmed && lost > 0) { pendingPast.value = PendingPastImport(text, date, lost); return@launch }
            tell(try {
                val result = store.importPast(text, parsedDate.atStartOfDay(zone ?: ZoneId.systemDefault()).toInstant().toEpochMilli(), operation.third, scope)
                if (result == null) HistoryNotice.EMPTY_LIST else { pastOperation = null; HistoryNotice.IMPORTED }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                HistoryNotice.FAILED
            })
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
