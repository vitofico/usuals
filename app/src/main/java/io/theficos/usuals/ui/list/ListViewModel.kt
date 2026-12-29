package io.theficos.usuals.ui.list

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.theficos.usuals.smart.BarcodeMemory
import io.theficos.usuals.smart.Category
import io.theficos.usuals.smart.ItemMemory
import io.theficos.usuals.smart.RepeatOffer
import io.theficos.usuals.ui.recipe.*
import io.theficos.usuals.ui.scan.ScanStore
import io.theficos.usuals.ui.scan.ScanNameOffer
import io.theficos.usuals.ui.scan.ScanNameProblem
import io.theficos.usuals.ui.scan.ScanResult
import io.theficos.usuals.recipe.IngredientReason
import io.theficos.usuals.recipe.RecipeProblem
import io.theficos.usuals.model.FinishedTrip
import io.theficos.usuals.model.HistorySnapshot
import io.theficos.usuals.ui.history.HistoryStore
import io.theficos.usuals.ui.history.shopping
import io.theficos.usuals.ui.history.NoHistoryStore
import io.theficos.usuals.ui.history.PromptMemory
import io.theficos.usuals.ui.history.InMemoryPromptMemory
import io.theficos.usuals.model.Gtin
import io.theficos.usuals.model.Item
import io.theficos.usuals.model.ItemVersion
import io.theficos.usuals.model.ItemTransferResult
import io.theficos.usuals.model.Quantity
import io.theficos.usuals.model.ItemId
import io.theficos.usuals.model.ShoppingSnapshot
import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.parse.Normalizer
import io.theficos.usuals.parse.UtteranceParser
import io.theficos.usuals.ui.shopping.favoritesOnList
import io.theficos.usuals.ui.shopping.storeKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** Long enough for a slow recognition service, short enough that the band does not look stuck. */
internal const val FINAL_RESULT_WAIT = 5_000L

/**
 * The list screen's state, and the only place capture turns into rows.
 *
 * Two properties are load-bearing and everything else follows from them.
 *
 * Nothing here blocks on IO. Reads arrive as flows off the store and writes are
 * launched into [viewModelScope], so pressing the band and releasing it is a
 * state update and a coroutine, never a wait. The item appears because the
 * store's own query emits it, which is the same path a housemate's item takes.
 *
 * The clock is injected, storage owns capture identities, and user-facing copy
 * is resolved by the composable from string resources.
 */
class ListViewModel(
    private val store: ItemStore,
    private val parser: UtteranceParser,
    private val speech: SpeechSource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val historyStore: HistoryStore = NoHistoryStore,
    private val smartStore: SmartStore = NoSmartStore,
    private val recipeStore: RecipeStore = NoRecipeStore,
    private val scanStore: ScanStore? = null,
    private val productInfoStore: io.theficos.usuals.ui.product.ProductInfoStore? = null,
    private val rowFacts: io.theficos.usuals.ui.product.RowFactsSource = io.theficos.usuals.ui.product.NoRowFacts,
    private val prompts: PromptMemory = InMemoryPromptMemory(),
    private val directoryStore: ListDirectoryStore = NoListDirectory,
    val reminders: io.theficos.usuals.ui.shopping.ReminderController? = null,
    val shoppingTools: io.theficos.usuals.ui.shopping.ShoppingToolsStore = io.theficos.usuals.ui.shopping.ShoppingToolsStore(),
    private val captureMatchMemory: CaptureMatchMemory = InMemoryCaptureMatchMemory(),
    private val automaticMatching: () -> Boolean = { false },
    private val background: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
    /** Where rows are worked out from the list and its history. Tests pass their main dispatcher. */
    private val compute: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
    private val basket: io.theficos.usuals.ui.basket.BasketSource? = null,
    reviewAccountChanges: kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
    /** Keeps unfinished text when Android stops the app in the background. */
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    /** State the screen owns rather than the database: what is open, what is being said. */
    private data class ScreenState(
        val swipeRemoval: SwipeRemoval? = null,
        val committingRemovals: List<SwipeRemoval> = emptyList(),
        val checkedExpanded: Boolean = false,
        val capture: CaptureState = CaptureState.Idle,
        val captureScope: String = "",
        val productInfo: io.theficos.usuals.ui.product.ProductInfoState? = null,
        val editingId: ItemId? = null,
        val editingSnapshot: ListRow? = null,
        val editingConflictId: String? = null,
        val transfer: ItemTransferRequest? = null,
        val transferResult: ItemTransferResult? = null,
        val finishedTrip: FinishedTrip? = null,
        /** The rows left for next time before the shop, which finishing it releases. */
        val finishedDeferred: io.theficos.usuals.ui.shopping.DeferredShoppingRows? = null,
        val finishedInShoppingMode: Boolean = false,
        val firstShop: Boolean = false,
        val listProblem: ListProblem? = null,
        val notice: ListNotice? = null,
        val finishedScope: String? = null,
        val prompt: ListPrompt? = null,
        val busy: Boolean = false,
        val historyError: Boolean = false,
        val captureMatches: List<CaptureMatchReview> = emptyList(),
        val matchingBusy: Boolean = false,
        val matchingError: Boolean = false,
        val repeatOffer: RepeatOffer? = null,
        val recipe: RecipeUiState? = null,
        val review: ReviewSession? = null,
        val pausedReview: Pair<String, Set<String>>? = null,
        val scanNames: List<ScanNameOffer> = emptyList(),
        /** Scanned barcodes whose lookup has not answered yet. */
        val scanLookups: Set<Gtin> = emptySet(),
        val lastScan: ScanResult? = null,
        val selectedStore: String? = null,
        /** Read from settings when the screen opens, so the menu entry follows a change made in Settings. */
        val basketAvailable: Boolean = false,
        val basket: io.theficos.usuals.ui.basket.BasketSheetState? = null,
        /**
         * Set once dictation has been refused or has failed. The design says
         * not to re-prompt after a denial, so this latches for the lifetime of
         * the screen and the band goes straight to the keyboard.
         */
        val speechBlocked: Boolean = false,
        val speechRoute: SpeechRoute = SpeechRoute.UNAVAILABLE,
    )

    private val screen = MutableStateFlow(ScreenState(basketAvailable = basket?.enabled() == true, speechRoute = speech.route()))
    private val captureLock = kotlinx.coroutines.sync.Mutex()
    private val hiddenDrafts: MutableMap<String, CaptureState.Typing> = savedState.get<HashMap<String, String>>(DRAFTS).orEmpty()
        .mapValuesTo(mutableMapOf()) { CaptureState.Typing(it.value) }
    private var removalToken = 0L
    private var productJob: Job? = null
    private var openingReview: Job? = null
    private var scanNameGeneration = 0

    /**
     * Shared eagerly rather than while-subscribed, on purpose. It is one local
     * query over one grocery list, so keeping it warm costs nothing,
     * and it means a rotation or a trip to settings comes back to a drawn list
     * instead of one empty frame.
     */
    private val shopping = historyStore.shopping(store.items()).stateIn(viewModelScope, SharingStarted.Eagerly, ShoppingSnapshot())

    private val directory = directoryStore.observe().stateIn(viewModelScope, SharingStarted.Eagerly, ListDirectory())
    private val listingTime = MutableStateFlow(clock())

    /**
     * Rows and suggestions, worked out off the main thread from the list, its
     * history and the store filter. A keystroke changes none of those, so typing
     * on a long list never waits for history to be scanned.
     */
    private val listed = combine(shopping, shoppingTools.state, screen.map { it.selectedStore }.distinctUntilChanged(), listingTime) {
        snapshot, personal, filter, _ -> list(snapshot, personal, filter)
    }
        .flowOn(compute).stateIn(viewModelScope, SharingStarted.Eagerly, Listed())

    /** This phone's row-fact choices, or null while lookup is off: row facts follow the opt-in. */
    private val factChoices = combine(rowFacts.lookupEnabled, rowFacts.choices) { on, choices -> choices.takeIf { on } }
        .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Cached records for the barcodes on screen, read and never fetched: a
     * barcode nobody has looked up stays bare until its sheet is opened.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val facts = combine(factChoices, listed) { choices, listed -> if (choices?.active == true) listed.barcodes else emptySet() }
        .distinctUntilChanged()
        .flatMapLatest { gtins -> if (gtins.isEmpty()) flowOf(emptyMap()) else rowFacts.cached(gtins).catch { emit(emptyMap()) } }

    /** [listed] with what the cache says about each row's product. */
    private val shown = combine(listed, facts, factChoices) { listed, facts, choices -> listed.withFacts(facts, choices) }
        .flowOn(compute).stateIn(viewModelScope, SharingStarted.Eagerly, Listed())

    private val matches = combine(listed, screen.map { (it.capture as? CaptureState.Typing)?.draft.orEmpty() }.distinctUntilChanged()) { listed, draft ->
        if (draft.isBlank()) emptyList()
        else smartStore.autocomplete(parser.parse(draft).lastOrNull()?.name ?: draft, listed.snapshot.history, listed.ordered)
    }.flowOn(compute).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * Assembled on the main thread from [screen] directly. The capture field
     * shows the draft from here, and a draft that came back from another thread
     * would drop characters and move the cursor.
     */
    val state: StateFlow<ListUiState> =
        combine(shown, matches, screen, directory) { listed, matches, screenState, lists ->
            val name = lists.lists.firstOrNull { it.id == lists.selected }?.name?.ifBlank { null }
            if (directoryStore !== NoListDirectory && lists.selected.isNotEmpty() && listed.snapshot.listId != lists.selected) {
                ListUiState(loading = true, directory = lists, header = ListHeader(name = name), busy = true)
            } else project(listed, matches, screenState).let { it.copy(directory = lists, header = it.header.copy(name = name),
                loading = directoryStore !== NoListDirectory && lists.selected.isEmpty()) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ListUiState(loading = directoryStore !== NoListDirectory))

    init {
        viewModelScope.launch {
            reviewAccountChanges.collect {
                openingReview?.cancel()
                screen.update { it.copy(review = null, pausedReview = null) }
            }
        }
        viewModelScope.launch {
            screen.map { state -> (state.capture as? CaptureState.Typing)?.let { state.captureScope to it.draft } }
                .distinctUntilChanged().collect { saveDrafts() }
        }
        viewModelScope.launch {
            combine(shopping, directory) { snapshot, lists -> snapshot to lists }.collect { (snapshot, lists) ->
                fun selected(scope: String) = scope == snapshot.listId &&
                    (directoryStore === NoListDirectory || scope == lists.selected)
                // Selection may move without changeList(), for example when another member archives a list.
                val open = screen.value
                if (open.recipe?.let { !selected(it.scope) } == true) recipeJob?.cancel()
                if (open.capture != CaptureState.Idle && !selected(open.captureScope)) {
                    if (open.capture is CaptureState.Listening) stopListening()
                    val draft = when (val input = open.capture) {
                        is CaptureState.Typing -> input.takeUnless { it.saving }
                        is CaptureState.Listening -> CaptureState.Typing(input.partial)
                        else -> null
                    }
                    if (draft != null) setAside(open.captureScope, draft)
                }
                screen.update { state -> state.copy(
                    recipe = state.recipe?.takeIf { selected(it.scope) },
                    capture = if (selected(state.captureScope)) state.capture else CaptureState.Idle,
                    captureMatches = if (selected(state.captureScope)) state.captureMatches else emptyList(),
                    review = state.review?.takeIf { selected(it.scope) },
                    pausedReview = state.pausedReview?.takeIf { selected(it.first) },
                ) }
                if (snapshot.listId.isNotEmpty() && snapshot.listId != lists.selected) return@collect
                refreshReview(snapshot)
                if (snapshot.listId in shoppingTools.state.value.deferred) updateShoppingTools {
                    it.releaseAfterShop(snapshot.listId, snapshot.history.trips.map { trip -> trip.id }.toSet())
                }
                refreshPrompts(snapshot.items, snapshot.history)
                refreshOffers(snapshot.items, snapshot.history)
                maintainRepeats(snapshot.items, snapshot.history)
            }
        }
    }

    fun onDismissRemovalNotice() = directoryStore.dismissRemovalNotice()
    fun onDismissConflict(id: String) = writeRows { directoryStore.dismissConflict(id) }
    fun onAddVariant(scope: String, id: String, name: String) = writeRows { directoryStore.addVariant(scope, id, name) }
    fun onReviewConflict(conflict: ListConflict) {
        conflict.itemId?.let { target -> screen.update { it.copy(editingId = ItemId(target), editingSnapshot = null, editingConflictId = conflict.id, prompt = null) } }
    }
    fun onSelectList(id: String) { if (id != directory.value.selected) changeList { directoryStore.select(id) } }
    fun onCreateList(name: String) = changeList { directoryStore.create(name) }
    fun onRenameList(id: String, name: String) = updateList { directoryStore.rename(id, name) }
    fun onListColor(list: NamedList, color: io.theficos.usuals.model.ListColor?) = updateList { directoryStore.setColor(list.id, color, list.colorRevision) }
    fun onRetrySync() = directoryStore.retrySync()

    /** A change that leaves the open list open, and with it the store filter, the undo offer and any sheet. */
    private fun updateList(change: suspend () -> Unit) {
        if (screen.value.busy) return
        screen.update { it.copy(busy = true) }
        viewModelScope.launch {
            try { change() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(historyError = true) } }
            finally { screen.update { it.copy(busy = false) } }
        }
    }
    /** Deletes a list, or leaves it when someone else owns it. */
    fun onRemoveList(id: String) = changeList { directoryStore.remove(id) }
    /** Archives a list, or restores one from the picker's Archived section. */
    fun onArchiveList(id: String, archived: Boolean) =
        if (archived) changeList { directoryStore.archive(id, true) } else updateList { directoryStore.archive(id, false) }
    /** Opens another list, so nothing on screen for this one may stay. */
    private fun changeList(change: suspend () -> Unit) {
        if (screen.value.busy || screen.value.matchingBusy || captureLock.isLocked || screen.value.capture != CaptureState.Idle) return
        viewModelScope.launch {
            productJob?.cancel()
            recipeJob?.cancel()
            basketJob?.cancel()
            scanNameGeneration++
            screen.value = ScreenState(speechBlocked = screen.value.speechBlocked, basketAvailable = screen.value.basketAvailable, speechRoute = speech.route(), busy = true)
            try { change() }
            catch (_: Exception) { screen.update { it.copy(historyError = true) } }
            finally { screen.update { it.copy(busy = false) } }
        }
    }

    private fun claimPrompt(type: String, batch: String): Boolean {
        val selected = directory.value.selected
        if (directoryStore !== NoListDirectory && (selected.isEmpty() || shopping.value.listId != selected)) return false
        return prompts.claim(if (selected.isEmpty()) type else "$selected:$type", batch)
    }

    fun onOpened() {
        // Returning tomorrow can make recent purchases eligible without any database write.
        listingTime.value = clock()
        val available = basket?.enabled() == true
        screen.update { it.copy(basketAvailable = available, basket = it.basket.takeIf { available }, speechRoute = speech.route()) }
        refreshPrompts(shopping.value.items, shopping.value.history)
        refreshOffers(shopping.value.items, shopping.value.history)
        viewModelScope.launch { maintainRepeats(shopping.value.items, shopping.value.history) }
    }

    private suspend fun maintainRepeats(rows: List<Item>, facts: HistorySnapshot) {
        try { smartStore.maintainRepeats(clock(), rows, facts) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { screen.update { it.copy(historyError = true) } }
    }

    fun onEditItem(id: ItemId) {
        val snapshot = shopping.value
        val request = screen.value
        val item = snapshot.items.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            val row = presentRow(item, snapshot)
            if (screen.value == request && shopping.value.listId == snapshot.listId && shopping.value.items.any { it.id == id && it.version == item.version }) onEditRow(row)
        }
    }
    private suspend fun presentRow(item: Item, snapshot: ShoppingSnapshot) = withContext(compute) {
        toRow(item, smartStore.present(listOf(item), snapshot.history)[item.id], BarcodeMemory(snapshot.history))
    }
    fun onEditRow(row: ListRow) { screen.update { it.copy(editingId = row.id, editingSnapshot = row, editingConflictId = null, prompt = null) } }
    fun onDismissEdit() {
        screen.update { it.copy(editingId = null, editingConflictId = null) }
        refreshPrompts(shopping.value.items, shopping.value.history)
    }

    fun onProductInfo(row: ListRow) {
        val gtin = row.productGtin ?: return
        val reader = productInfoStore ?: return
        productJob?.cancel()
        screen.update { it.copy(editingId = null, editingSnapshot = null,
            productInfo = io.theficos.usuals.ui.product.ProductInfoState(gtin, row.name, lookupEnabled = reader.enabled(), provenance = row.provenance,
                avoid = factChoices.value?.avoid.orEmpty())) }
        loadProduct(refresh = false)
    }

    fun onDismissProduct() {
        productJob?.cancel()
        screen.update { it.copy(productInfo = null) }
    }

    private var basketJob: Job? = null

    /** Opens the overview for the whole list, read once from details already on the phone. */
    fun onBasketOverview() {
        val source = basket ?: return
        if (!source.enabled()) { screen.update { it.copy(basketAvailable = false, basket = null) }; return }
        val snapshot = shopping.value
        basketJob?.cancel()
        screen.update { it.copy(basket = io.theficos.usuals.ui.basket.BasketSheetState(), editingId = null) }
        basketJob = viewModelScope.launch {
            try {
                val overview = source.forList(snapshot.items, snapshot.history)
                screen.update { it.copy(basket = it.basket?.copy(overview = overview)) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(basket = null, historyError = true) } }
        }
    }

    fun onDismissBasket() {
        basketJob?.cancel()
        screen.update { it.copy(basket = null) }
    }

    fun onRefreshProduct() { if (screen.value.productInfo?.loading == false) loadProduct(refresh = true) }

    private fun loadProduct(refresh: Boolean) {
        val reader = productInfoStore ?: return
        val opened = screen.value.productInfo ?: return
        productJob?.cancel()
        screen.update { it.copy(productInfo = opened.copy(loading = true, result = null)) }
        productJob = viewModelScope.launch {
            try {
                val cached = reader.cached(opened.gtin)
                coroutineContext.ensureActive()
                val stale = cached?.refreshEligible(clock()) == true
                val enabled = reader.enabled()
                val fetch = enabled && (refresh || cached == null || stale)
                screen.update { it.copy(productInfo = opened.copy(cached = cached, stale = stale, loading = fetch, lookupEnabled = enabled)) }
                if (fetch) {
                    val result = reader.refresh(opened.gtin)
                    val updated = reader.cached(opened.gtin)
                    coroutineContext.ensureActive()
                    screen.update { it.copy(productInfo = opened.copy(cached = updated ?: cached,
                        stale = (updated ?: cached)?.refreshEligible(clock()) == true,
                        loading = false, lookupEnabled = reader.enabled(), result = result)) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                screen.update { it.copy(productInfo = it.productInfo?.copy(loading = false,
                    result = io.theficos.usuals.enrich.QualityLookup.Failed(opened.gtin, io.theficos.usuals.enrich.FailureReason.UNREACHABLE))) }
            }
        }
    }

    fun onSaveEdit(value: ItemEdit) {
        if (screen.value.busy) return
        screen.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val conflict = screen.value.editingConflictId
                if (smartStore.edit(value)) {
                    if (conflict != null) directoryStore.dismissConflict(conflict)
                    screen.update { it.copy(busy = false, editingId = null, editingConflictId = null) }
                } else {
                    // Someone else changed the row. The sheet keeps what was typed and moves to the current version, so saving again can work.
                    val snapshot = shopping.value
                    val row = snapshot.items.firstOrNull { it.id == value.id }?.let { presentRow(it, snapshot) }
                    screen.update { it.copy(busy = false, editingId = row?.id, editingSnapshot = row,
                        editingConflictId = it.editingConflictId.takeIf { row != null },
                        listProblem = if (row == null) ListProblem.ITEM_GONE else ListProblem.ITEM_CHANGED) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(busy = false, historyError = true) } }
        }
    }

    fun onTransferItem(row: ListRow) {
        if (screen.value.busy) return
        val version = row.version ?: return
        val source = directory.value.lists.firstOrNull { it.id == version.list && !it.archived } ?: return
        if (version.id != row.id.value || directory.value.selected != source.id || shopping.value.listId != source.id) return
        screen.update { it.copy(editingId = null, editingSnapshot = null, editingConflictId = null,
            transfer = ItemTransferRequest(row, source), transferResult = null, prompt = null) }
    }

    fun onDismissTransfer() { if (!screen.value.busy) screen.update { it.copy(transfer = null) } }
    fun onDismissTransferResult() { screen.update { it.copy(transferResult = null) } }

    fun onConfirmTransfer(destination: String, move: Boolean) {
        if (screen.value.busy) return
        val request = screen.value.transfer ?: return
        val version = request.row.version ?: return
        val result = when {
            directory.value.selected != request.source.id || shopping.value.listId != request.source.id -> ItemTransferResult.SOURCE_CHANGED
            transferTargets(directory.value, request.source.id).none { it.id == destination } -> ItemTransferResult.DESTINATION_UNAVAILABLE
            else -> null
        }
        if (result != null) {
            screen.update { it.copy(transfer = null, transferResult = result) }
            return
        }
        screen.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val outcome = withContext(background) { store.transfer(version, destination, move) }
                val moved = outcome == ItemTransferResult.MOVED
                if (moved || outcome == ItemTransferResult.COPIED) {
                    val name = directory.value.lists.firstOrNull { it.id == destination }?.name.orEmpty()
                    screen.update { it.copy(transfer = null, notice = ListNotice.Transferred(name, moved)) }
                } else screen.update { it.copy(transfer = null, transferResult = outcome) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(transfer = null, transferResult = ItemTransferResult.SOURCE_KEPT) } }
            finally { screen.update { it.copy(busy = false) } }
        }
    }

    fun onStoreFilter(store: String?) { screen.update { it.copy(selectedStore = store) } }
    fun onDismissNotice(notice: ListNotice) { screen.update { if (it.notice === notice) it.copy(notice = null) else it } }

    /** The person just added these, so a filter that hides them must say so. */
    private fun noticeHidden(added: List<Item>) {
        val filter = screen.value.selectedStore ?: return
        val hidden = added.filter { storeKey(it.store) != storeKey(filter) }
        if (hidden.isNotEmpty()) screen.update { it.copy(notice = ListNotice.Hidden(hidden.map { item -> displayName(item.name) }.distinct())) }
    }
    fun onSkipScanName(gtin: Gtin) {
        screen.update { it.copy(scanNames = it.scanNames.filterNot { offer -> offer.gtin == gtin }, lastScan = ScanResult(gtin, null)) }
    }
    fun onSkipScanNames() {
        scanNameGeneration++
        screen.update { state -> state.copy(scanNames = emptyList(), scanLookups = emptySet(),
            lastScan = state.scanNames.firstOrNull()?.let { ScanResult(it.gtin, null) } ?: state.lastScan) }
    }
    fun onRetryScanName(gtin: Gtin, draft: io.theficos.usuals.ui.scan.ScanNameDraft? = null) {
        if (screen.value.scanNames.none { it.gtin == gtin }) return
        screen.update { it.copy(scanNames = it.scanNames.filterNot { offer -> offer.gtin == gtin }) }
        queueScanName(gtin, scanNameGeneration, draft)
    }
    fun onConfirmScanName(gtin: Gtin, name: String, quantity: Quantity? = null) {
        val offer = screen.value.scanNames.firstOrNull { it.gtin == gtin } ?: return
        val scans = scanStore ?: return
        if (screen.value.busy || !name.any(Char::isLetter)) return
        fun List<ScanNameOffer>.marked(failed: Boolean) = map { if (it.gtin == gtin) it.copy(addFailed = failed) else it }
        screen.update { it.copy(busy = true, scanNames = it.scanNames.marked(failed = false)) }
        viewModelScope.launch {
            try {
                scans.add(offer, name, quantity)
                screen.update { it.copy(busy = false, scanNames = it.scanNames.filterNot { pending -> pending.gtin == gtin },
                    lastScan = ScanResult(gtin, name.trim())) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(busy = false, scanNames = it.scanNames.marked(failed = true)) } }
        }
    }

    private var recipeJob: Job? = null

    fun hasActiveImportOrEdit(): Boolean = screen.value.let { it.recipe != null || it.editingId != null }

    private fun captureDestination(): String? = shopping.value.listId.takeIf {
        directoryStore === NoListDirectory || it.isNotBlank() && it == directory.value.selected
    }
    fun hasCaptureDestination() = captureDestination() != null

    fun onOpenRecipe(url: String = "") {
        val scope = captureDestination() ?: return
        recipeJob?.cancel()
        screen.update { it.copy(recipe = RecipeUiState(url, disclosure = recipeStore.disclosure(), scope = scope), prompt = null, editingId = null, repeatOffer = null) }
        if (url.isNotBlank()) onReadRecipe()
    }
    fun onDismissRecipe() { recipeJob?.cancel(); screen.update { it.copy(recipe = null) } }
    fun onRecipeUrl(url: String) { screen.update { it.copy(recipe = it.recipe?.copy(url = url, result = null, selected = emptySet())) } }
    fun onRecipeSource(source: io.theficos.usuals.ui.recipe.RecipeSource) {
        if (screen.value.recipe?.busy != false) return
        recipeJob?.cancel()
        screen.update { it.copy(recipe = it.recipe?.copy(source = source, result = null, selected = emptySet())) }
    }
    fun onRecipeMarkdown(text: String) { screen.update { it.copy(recipe = it.recipe?.copy(markdown = text.take(30_001), result = null, selected = emptySet())) } }
    fun onReadRecipeMarkdown() = readRecipeMarkdown(emojiQuantities())
    private fun readRecipeMarkdown(emojiQuantities: Boolean) {
        val draft = screen.value.recipe ?: return
        val text = draft.markdown
        runRecipe {
            val plain = !text.any { it in "\r\n\u2028\u2029" } &&
                !Regex("[#\\[\\]`*_<>]|^(?:[-+•◦]\\s|[0-9]+[.)]\\s|[☐☑☒])").containsMatchIn(text.trim())
            if (draft.fromShare && plain && text.length <= io.theficos.usuals.recipe.MarkdownIngredients.MAX_TEXT) {
                val parsed = parser.parse(text)
                if (parsed.size > 1) recipeStore.review(parsed) else recipeStore.markdown(text, emojiQuantities)
            } else recipeStore.markdown(text, emojiQuantities)
        }
    }
    fun onRecipeMarkdownFile(uri: String) { if (screen.value.recipe?.source == io.theficos.usuals.ui.recipe.RecipeSource.MARKDOWN) runRecipe { recipeStore.markdownFile(uri, emojiQuantities()) } }
    private fun emojiQuantities() = shoppingTools.state.value.emojiQuantities
    /** A note already read is read again, so the review shows the names the new choice gives. */
    fun onEmojiQuantities(enabled: Boolean) {
        updateShoppingTools { it.emojiQuantities(enabled) }
        val draft = screen.value.recipe ?: return
        if (draft.result != null && draft.markdown.isNotBlank()) readRecipeMarkdown(enabled)
        else screen.update { it.copy(recipe = it.recipe?.copy(result = null, selected = emptySet())) }
    }
    fun onRecipePhoto(uri: String) {
        if (screen.value.recipe?.source == io.theficos.usuals.ui.recipe.RecipeSource.PHOTO) runRecipe { recipeStore.photoPreview(uri) }
        else recipeStore.releaseCamera(uri)
    }
    fun createRecipePhoto(): String? = try { recipeStore.cameraUri() } catch (_: Exception) { onRecipeFileFailure(); null }
    fun releaseRecipePhoto(uri: String) { recipeStore.releaseCamera(uri) }
    fun onRecipeFileFailure() { screen.update { it.copy(recipe = it.recipe?.copy(result = RecipeLoad.Failed(importProblem = io.theficos.usuals.ui.recipe.ImportProblem.READ))) } }

    fun onReadRecipe() {
        val typed = screen.value.recipe?.url?.trim() ?: return
        // People type "example.com/soup" as they would in a browser.
        val address = if (Regex("[a-z][a-z0-9+.-]*://.*", RegexOption.IGNORE_CASE).matches(typed)) typed else "https://$typed"
        runRecipe(otherwise = RecipeLoad.Failed(RecipeProblem.UNREACHABLE)) { recipeStore.read(address) }
    }
    fun onRecipeExcerpt(text: String) {
        screen.update { current ->
            val recipe = current.recipe ?: return@update current
            val excerpt = recipe.result as? RecipeLoad.Unstructured ?: return@update current
            if (recipe.busy || text.length > io.theficos.usuals.recipe.MarkdownIngredients.MAX_TEXT) current
            else current.copy(recipe = recipe.copy(result = excerpt.copy(text = text, failure = null)))
        }
    }

    fun onReviewExcerpt() {
        val excerpt = screen.value.recipe?.result as? RecipeLoad.Unstructured ?: return
        if (excerpt.text.isNotBlank()) runRecipe(excerpt) { recipeStore.markdown(excerpt.text, false) }
    }

    fun onRecipeModel() {
        val current = screen.value.recipe ?: return
        val disclosure = recipeStore.disclosure()
        if (current.disclosure != disclosure) {
            screen.update { it.copy(recipe = current.copy(disclosure = disclosure)) }
            return
        }
        when (val source = screen.value.recipe?.result) {
            is RecipeLoad.Unstructured -> if (source.text.isNotBlank()) runRecipe(source) { recipeStore.model(source.url, source.text) }
            is RecipeLoad.Photo -> runRecipe { recipeStore.photo(source.image) }
            else -> Unit
        }
    }
    /** [otherwise] is what an unexpected failure says. Only a link has a site that may be out of reach. */
    private fun runRecipe(excerpt: RecipeLoad.Unstructured? = null, otherwise: RecipeLoad.Failed = RecipeLoad.Failed(), read: suspend () -> RecipeLoad) {
        val current = screen.value.recipe ?: return
        if (current.busy || current.scope != captureDestination()) return
        val pending = current.copy(busy = true)
        screen.update { it.copy(recipe = pending) }
        recipeJob = viewModelScope.launch {
            val result = try { read() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: io.theficos.usuals.llm.ModelCallException) { RecipeLoad.Failed(callProblem = failure.problem) }
                catch (_: Exception) { otherwise }
            val selected = (result as? RecipeLoad.Review)?.rows?.mapIndexedNotNull { i, row ->
                i.takeIf { row.reason == IngredientReason.NONE }
            }?.toSet().orEmpty()
            val next = if (result is RecipeLoad.Failed && excerpt != null) excerpt.copy(failure = result) else result
            screen.update { if (it.recipe === pending) it.copy(recipe = pending.copy(busy = false, result = next, selected = selected)) else it }
        }
    }
    fun onRecipeChoose(index: Int) {
        val choices = screen.value.recipe?.result as? RecipeLoad.Choices ?: return
        val document = choices.documents.getOrNull(index) ?: return
        runRecipe { recipeStore.choose(choices.url, document) }
    }
    fun onRecipeEdit(index: Int, item: io.theficos.usuals.parse.ParsedItem) = changeRecipe { review -> recipeStore.revise(review, index, item) }
    fun onRecipeSetTotal(row: io.theficos.usuals.recipe.IngredientReview) = changeRecipe { review ->
        try { recipeStore.setTotal(review, row) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { review.copy(totalFailed = true) }
    }
    fun onRecipePantry(key: String, keep: Boolean) = changeRecipe { review -> recipeStore.pantry(review, key, keep) }
    fun onRecipeScale(target: Double) = changeRecipe { review ->
        val original = io.theficos.usuals.recipe.RecipeScaling.servings(review.servings) ?: return@changeRecipe review
        // A plain number: the next change of servings reads it back, and the sheet writes it the local way.
        review.copy(rows = io.theficos.usuals.recipe.RecipeScaling.scale(review.rows, original, target),
            servings = java.math.BigDecimal.valueOf(target).stripTrailingZeros().toPlainString())
    }
    private fun changeRecipe(change: suspend (RecipeLoad.Review) -> RecipeLoad.Review) {
        val current = screen.value.recipe ?: return
        val review = current.result as? RecipeLoad.Review ?: return
        if (current.busy || current.scope != captureDestination()) return
        val originals = current.selected.flatMap { index ->
            review.rows[index].sourceIndexes.ifEmpty { setOf(index) }
        }.toSet()
        val pending = current.copy(busy = true)
        screen.update { it.copy(recipe = pending) }
        recipeJob = viewModelScope.launch {
            try {
                val changed = change(review.copy(changeFailed = false))
                val selected = changed.rows.mapIndexedNotNull { index, row -> index.takeIf {
                    row.reason != IngredientReason.ON_LIST && row.sourceIndexes.ifEmpty { setOf(index) }.any { it in originals }
                } }.toSet()
                screen.update { if (it.recipe === pending) it.copy(recipe = current.copy(result = changed, selected = selected)) else it }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                screen.update { if (it.recipe === pending) it.copy(recipe = current.copy(result = review.copy(changeFailed = true))) else it }
            }
        }
    }
    fun onRecipeToggle(index: Int) {
        val current = screen.value.recipe ?: return
        val row = (current.result as? RecipeLoad.Review)?.rows?.getOrNull(index) ?: return
        if (current.busy || row.reason == IngredientReason.ON_LIST) return
        val selection = if (index in current.selected) current.selected - index else current.selected + index
        screen.update { it.copy(recipe = current.copy(selected = selection)) }
    }
    /** Selects every ingredient worth buying, or none when all of them already are. */
    fun onRecipeToggleAll() {
        val current = screen.value.recipe ?: return
        val wanted = (current.result as? RecipeLoad.Review)?.wanted ?: return
        if (current.busy) return
        val selection = if (current.selected.containsAll(wanted)) emptySet() else current.selected + wanted
        screen.update { it.copy(recipe = current.copy(selected = selection)) }
    }
    data class ImportProgress(val scope: String, val rows: List<io.theficos.usuals.recipe.IngredientReview>,
        val done: Int = 0, val failed: Boolean = false)
    private val pendingImports = MutableStateFlow<List<ImportProgress>>(emptyList())
    val imports: StateFlow<List<ImportProgress>> = pendingImports
    private var importing = false

    fun resolveImport(retry: Boolean) {
        if (imports.value.firstOrNull()?.failed != true) return
        pendingImports.update { if (retry) listOf(it.first().copy(failed = false)) + it.drop(1) else it.drop(1) }
        drainImports()
    }

    private fun drainImports() {
        if (importing || imports.value.firstOrNull()?.failed != false) return
        importing = true
        viewModelScope.launch {
            try {
                while (true) {
                    val current = imports.value.firstOrNull() ?: break
                    val end = minOf(current.rows.size, current.done + recipeStore.batchSize)
                    recipeStore.add(current.rows.subList(current.done, end), current.scope)
                    pendingImports.update { queue ->
                        if (end == current.rows.size) queue.drop(1) else listOf(current.copy(done = end)) + queue.drop(1)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                pendingImports.update { listOf(it.first().copy(failed = true)) + it.drop(1) }
            } finally { importing = false }
        }
    }

    fun onAddRecipe() {
        val current = screen.value.recipe ?: return
        val review = current.result as? RecipeLoad.Review ?: return
        if (current.busy || current.selected.isEmpty()) return
        val rows = review.rows.filterIndexed { index, _ -> index in current.selected }
        val scope = current.scope
        if (scope != captureDestination()) { onDismissRecipe(); return }
        // The sheet closes at once and rows appear batch by batch; closing or reopening the sheet does not stop it.
        screen.update { it.copy(recipe = null) }
        pendingImports.update { it + ImportProgress(scope, rows) }
        drainImports()
    }

    private fun ScreenState.hasActiveSheet(): Boolean = editingId != null || productInfo != null || basket != null ||
        transfer != null || transferResult != null || recipe != null || review != null || scanNames.isNotEmpty()

    private fun refreshOffers(rows: List<Item>, facts: HistorySnapshot) {
        val current = screen.value
        if (current.busy || current.capture != CaptureState.Idle || current.prompt != null || current.repeatOffer != null || current.captureMatches.isNotEmpty() || current.hasActiveSheet()) return
        val offer = smartStore.repeatOffers(rows, facts).firstOrNull { claimPrompt("repeat_offer:${it.key}", "v1") }
        if (offer != null) screen.update { it.copy(repeatOffer = offer) }
    }

    fun onRepeatOffer(accept: Boolean) {
        val offer = screen.value.repeatOffer ?: return
        if (screen.value.busy) return
        if (!accept) { screen.update { it.copy(repeatOffer = null) }; return }
        screen.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                smartStore.setRepeat(offer)
                screen.update { it.copy(busy = false, repeatOffer = null) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(busy = false, historyError = true) } }
        }
    }

    private suspend fun addCaptured(additions: List<CapturedDraft>) = captureLock.withLock {
        val snapshot = shopping.value
        val aliases = snapshot.history.aliases.associate { it.fromKey to it.toKey }
        val scope = snapshot.listId
        check(scope == captureDestination() && additions.all { it.expectedScope == null || scope == it.expectedScope })
        val matcher = smartStore.prepareNames(snapshot.history, snapshot.items)
        val named = if (matcher == null) additions else withContext(compute) {
            additions.map { incoming ->
                val usual = matcher.confirmedName(incoming.parsed.name)
                incoming.copy(parsed = if (usual == null) incoming.parsed else incoming.parsed.copy(name = usual),
                    expectedScope = scope.takeIf { it.isNotEmpty() })
            }
        }
        // Persist originals before proposing corrections, even if navigation interrupts the review.
        val captured = store.capture(named)
        noticeHidden(captured)
        if (matcher == null) return@withLock
        val proposed = withContext(compute) {
            named.map { incoming ->
                matcher.candidates(incoming.parsed.name)
                    .filterNot { captureMatchMemory.declined(scope, Normalizer.normalize(incoming.parsed.name), it.item.key) }
            }
        }
        if (shopping.value.listId != scope) return@withLock
        val reviews = captured.zip(proposed).mapNotNull { (incoming, matches) ->
            if (matches.isEmpty()) null else CaptureMatchReview(incoming, matches)
        }.distinctBy { it.incoming.id }
        val ready = reviews.map { review ->
            val candidate = review.candidates.singleOrNull()?.takeIf { it.automatic }
            val occupied = candidate != null && (snapshot.items + captured).any {
                it.id != review.incoming.id && !it.checked && io.theficos.usuals.parse.ItemIdentity.key(it, aliases) == candidate.item.key
            }
            if (automaticMatching() && candidate != null && !occupied) {
                val matched = try {
                    smartStore.matchCaptures(listOf(CaptureMatchChoice(review.incoming, candidate.item)), remember = false)?.singleOrNull()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
                review.copy(matched = matched)
            } else review
        }
        if (scope != captureDestination()) return@withLock
        screen.update { current -> current.copy(captureMatches = current.captureMatches + ready,
            matchingError = false, prompt = null, repeatOffer = null) }
    }

    fun onCaptureMatchSelect(id: ItemId, key: String?) {
        if (screen.value.matchingBusy || captureLock.isLocked) return
        screen.update { state -> state.copy(captureMatches = state.captureMatches.map {
            if (it.incoming.id == id && it.matched == null && (key == null || it.candidates.any { candidate -> candidate.item.key == key })) it.copy(selectedKey = key) else it
        }) }
    }

    private fun rememberDeclined(reviews: List<CaptureMatchReview>, scope: String) {
        for (review in reviews.filter { it.matched == null }) for (candidate in review.candidates) {
            if (candidate.item.key != review.selectedKey) captureMatchMemory.decline(scope, review.incoming.normalizedName, candidate.item.key)
        }
    }

    fun onKeepCaptureWording() {
        if (screen.value.matchingBusy || captureLock.isLocked) return
        val reviews = screen.value.captureMatches.map { it.copy(selectedKey = null) }
        rememberDeclined(reviews, shopping.value.listId)
        val pending = reviews.any { it.matched == null }
        screen.update { it.copy(captureMatches = if (pending) it.captureMatches.filter { row -> row.matched != null } else emptyList(), matchingError = false) }
    }

    fun onApplyCaptureMatches() {
        val reviews = screen.value.captureMatches
        if (screen.value.matchingBusy || captureLock.isLocked) return
        val choices = reviews.filter { it.matched == null }.mapNotNull { review ->
            review.candidates.firstOrNull { it.item.key == review.selectedKey }?.let { CaptureMatchChoice(review.incoming, it.item) }
        }
        if (choices.isEmpty()) return
        val scope = shopping.value.listId
        screen.update { it.copy(matchingBusy = true, matchingError = false) }
        viewModelScope.launch {
            try {
                val saved = captureLock.withLock { smartStore.matchCaptures(choices, remember = true) }
                if (saved != null) {
                    rememberDeclined(reviews, scope)
                    screen.update { it.copy(captureMatches = it.captureMatches.filterNot { row -> row in reviews && row.matched == null }) }
                }
                screen.update { it.copy(matchingBusy = false, matchingError = saved == null) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(matchingBusy = false, matchingError = true) } }
        }
    }

    fun onUndoCaptureMatch(id: ItemId) {
        if (screen.value.matchingBusy || captureLock.isLocked) return
        val review = screen.value.captureMatches.firstOrNull { it.incoming.id == id } ?: return
        val matched = review.matched ?: return
        screen.update { it.copy(matchingBusy = true, matchingError = false) }
        viewModelScope.launch {
            try {
                val original = ItemMemory(review.incoming.normalizedName, review.incoming.name, 0, 0)
                val saved = captureLock.withLock { smartStore.matchCaptures(listOf(CaptureMatchChoice(matched, original)), remember = false) }
                if (saved != null) {
                    rememberDeclined(listOf(review.copy(matched = null)), shopping.value.listId)
                    screen.update { it.copy(captureMatches = it.captureMatches.filterNot { row -> row.incoming.id == id }) }
                }
                screen.update { it.copy(matchingBusy = false, matchingError = saved == null) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(matchingBusy = false, matchingError = true) } }
        }
    }

    fun onOpenReview() {
        val current = screen.value
        if (current.busy || current.capture != CaptureState.Idle || current.hasActiveSheet()) return
        val snapshot = shopping.value
        if (directoryStore !== NoListDirectory && directory.value.selected != snapshot.listId) return
        val startedAt = clock()
        screen.update { it.copy(busy = true, prompt = null, repeatOffer = null) }
        openingReview = viewModelScope.launch {
            try {
                val candidates = withContext(compute) { smartStore.review(startedAt, snapshot.history, snapshot.items) }
                if (shopping.value.listId == snapshot.listId &&
                    (directoryStore === NoListDirectory || directory.value.selected == snapshot.listId)) {
                    screen.update { state ->
                        val seen = state.pausedReview?.takeIf { it.first == snapshot.listId }?.second.orEmpty()
                        val resume = candidates.any { it.key in seen } && candidates.any { it.key !in seen }
                        state.copy(review = ReviewSession(snapshot.listId, candidates, startedAt = startedAt,
                            seen = if (resume) seen else emptySet(), awaitingResume = resume))
                    }
                    refreshReview(shopping.value)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(historyError = true) } }
            finally { screen.update { it.copy(busy = false) } }
        }
    }

    fun onCloseReview() {
        screen.update { state ->
            val review = state.review ?: return@update state
            val progress = review.consumedKeys().takeIf { it.isNotEmpty() && review.cursor < review.queue.size }
            state.copy(review = null, pausedReview = progress?.let { review.scope to it })
        }
    }

    fun onResumeReview(restart: Boolean) {
        val review = screen.value.review?.takeIf { it.awaitingResume } ?: return
        val snapshot = shopping.value
        if (snapshot.listId != review.scope) return
        val seen = if (restart) emptySet() else review.seen
        val now = clock()
        val queue = smartStore.review(now, snapshot.history, snapshot.items).filterNot { it.key in seen }
        screen.update { if (it.review !== review) it else it.copy(
            review = ReviewSession(review.scope, queue, startedAt = now, seen = seen), pausedReview = null) }
    }

    fun onSkipReview() {
        val review = screen.value.review ?: return
        if (review.busy || review.awaitingResume || review.current == null) return
        screen.update { it.copy(review = review.advance()) }
        refreshReview(shopping.value)
    }

    fun onMoreReview() {
        val review = screen.value.review ?: return
        if (review.busy || review.current != null) return
        screen.update { it.copy(review = review.more()) }
        refreshReview(shopping.value)
    }

    fun onAddReview() = addReview(null)
    fun onAddReviewQuantity() = screen.value.review?.current?.quantityHint?.let { addReview(it) } ?: Unit

    private fun addReview(quantity: Quantity?) = reviewAction { review ->
        val candidate = review.current ?: return@reviewAction review.copy(busy = false)
        when (val result = smartStore.addReviewed(candidate.key, review.scope, clock(), quantity)) {
            is ReviewAddResult.Added -> review.advance(result.version)
            ReviewAddResult.AlreadyPresent, ReviewAddResult.Unavailable -> review.advance(undoable = false)
                .copy(skipped = ReviewSkipped(candidate.name, alreadyOnList = result == ReviewAddResult.AlreadyPresent))
        }
    }

    fun onMuteReview() = reviewAction { review ->
        val candidate = review.current ?: return@reviewAction review.copy(busy = false)
        if (smartStore.muteReviewed(candidate.key, review.scope, clock())) review.advance(undoable = false)
        else review.copy(busy = false, problem = ReviewProblem.SAVE)
    }

    fun onUndoReview() = reviewAction { review ->
        val last = review.last ?: return@reviewAction review.copy(busy = false)
        if (last.added == null) review.undo()
        else if (smartStore.undoReviewed(last.added)) {
            // Restore the card only after the list projection no longer excludes our removed row.
            shopping.first { it.listId != review.scope || it.items.none { row -> row.id.value == last.added.id } }
            review.undo()
        } else review.copy(busy = false, last = null, problem = ReviewProblem.UNDO_CHANGED)
    }

    private fun reviewAction(action: suspend (ReviewSession) -> ReviewSession) {
        val review = screen.value.review ?: return
        if (review.busy || review.awaitingResume) return
        val pending = review.copy(busy = true, problem = null)
        screen.update { it.copy(review = pending) }
        viewModelScope.launch {
            try {
                val result = action(pending)
                screen.update { if (it.review === pending) it.copy(review = result) else it }
                refreshReview(shopping.value)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                screen.update { if (it.review === pending) it.copy(review = pending.copy(busy = false, problem = ReviewProblem.SAVE)) else it }
            }
        }
    }

    private fun refreshReview(snapshot: ShoppingSnapshot) {
        val review = screen.value.review ?: return
        if (review.busy || review.awaitingResume || review.scope != snapshot.listId) return
        val eligible = smartStore.review(clock(), snapshot.history, snapshot.items).map { it.key }.toSet()
        screen.update { if (it.review === review) it.copy(review = review.reconcile(eligible)) else it }
    }

    fun onAutocomplete(memory: ItemMemory) {
        val typing = screen.value.capture as? CaptureState.Typing ?: return
        val scope = screen.value.captureScope
        if (typing.saving || scope != captureDestination()) return
        val saving = typing.copy(saving = true)
        screen.update { it.copy(capture = saving) }
        val result = parser.parseCapture(typing.draft)
        val parsed = result.items
        val remainder = result.remainder.takeIf { parsed.isNotEmpty() }.orEmpty()
        val selected = ParsedItem(memory.name, parsed.lastOrNull()?.quantity, parsed.lastOrNull()?.note)
        val drafts = parsed.dropLast(1) + selected
        viewModelScope.launch {
            try {
                noticeHidden(store.capture(drafts.map { CapturedDraft(it, typing.draft, expectedScope = scope.takeIf(String::isNotEmpty)) }))
                screen.update { if (it.capture === saving) it.copy(capture = typing.copy(draft = remainder, unrecognized = false, incomplete = remainder.isNotEmpty(), saving = false)) else it }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { if (it.capture === saving) it.copy(capture = typing, historyError = true) else it } }
        }
    }

    fun onMuteAutocomplete(memory: ItemMemory) {
        if (screen.value.capture !is CaptureState.Typing || state.value.autocomplete.none { it.key == memory.key }) return
        val scope = shopping.value.listId
        viewModelScope.launch {
            try { smartStore.muteSuggestion(memory.key, scope) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(historyError = true) } }
        }
    }

    private fun refreshPrompts(rows: List<Item>, history: HistorySnapshot) {
        if (screen.value.busy || screen.value.capture != CaptureState.Idle || screen.value.prompt != null || screen.value.repeatOffer != null || screen.value.captureMatches.isNotEmpty() || screen.value.hasActiveSheet()) return
        val cutoff = clock() - 12 * 60 * 60 * 1000L
        val oldChecks = rows.filter { it.checked && it.checkedAt?.let { at -> at <= cutoff } == true }
        if (oldChecks.isEmpty()) return
        val purchasedIds = history.purchases.map { it.id }.toSet()
        val stale = oldChecks.filterNot { it.id in purchasedIds }
        val staleBatch = stale.sortedBy { it.id.value }.joinToString("|") { "${it.id.value}:${it.checkedAt}" }
        if (stale.isNotEmpty() && claimPrompt("stale", staleBatch)) {
            screen.update { it.copy(prompt = ListPrompt(stale.map { row -> row.id }.toSet())) }
        }
    }

    fun onDismissPrompt() { screen.update { it.copy(prompt = null) } }
    fun onDismissFinished() { screen.update { it.copy(finishedTrip = null) } }
    fun onDismissHistoryError() { screen.update { it.copy(historyError = false, listProblem = null) } }

    fun onFinishShop(onlyIds: Set<ItemId>? = null, versions: List<ItemVersion>? = null) {
        if (screen.value.busy) return
        val finishedScope = shopping.value.listId
        val first = shopping.value.history.trips.isEmpty()
        val inShoppingMode = shoppingTools.state.value.mode
        val deferred = shoppingTools.state.value.deferred[finishedScope]
        screen.update { it.copy(busy = true, prompt = null) }
        viewModelScope.launch {
            try {
                val finished = if (versions == null) historyStore.finish(onlyIds) else historyStore.finishVersions(versions, onlyIds)
                val showHint = finished != null && first && finishedScope == shopping.value.listId &&
                    runCatching { claimPrompt("first_finish", "v1") }.getOrDefault(false)
                screen.update { it.copy(busy = false, firstShop = if (finished == null) it.firstShop else showHint,
                    pausedReview = if (finished != null) null else it.pausedReview, finishedTrip = finished ?: it.finishedTrip, finishedScope = if (finished != null) finishedScope else it.finishedScope, finishedInShoppingMode = if (finished != null) inShoppingMode else it.finishedInShoppingMode,
                    finishedDeferred = if (finished != null) deferred else it.finishedDeferred,
                    listProblem = if (finished == null) ListProblem.NOTHING_FINISHED else it.listProblem, checkedExpanded = false) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(busy = false, historyError = true) } }
            refreshPrompts(shopping.value.items, shopping.value.history)
        }
    }

    fun onUndoFinish() {
        val finished = screen.value.finishedTrip ?: return
        val scope = screen.value.finishedScope
        val deferred = screen.value.finishedDeferred
        if (screen.value.busy) return
        screen.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val undone = historyStore.undo(finished.trip.id)
                screen.update { it.copy(busy = false, finishedTrip = null, firstShop = false, listProblem = if (undone) null else ListProblem.UNDO) }
                if (undone && scope != null && deferred != null) viewModelScope.launch {
                    // While the list still shows the undone shop, that shop would release these rows again.
                    shopping.first { it.listId != scope || it.history.trips.none { trip -> trip.id == finished.trip.id } }
                    updateShoppingTools { it.deferAgain(scope, deferred) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(busy = false, listProblem = ListProblem.UNDO) } }
            refreshPrompts(shopping.value.items, shopping.value.history)
        }
    }

    /** Empties the list. Purchase history stays, so the usuals are still suggested. */
    fun onClearItems(target: ClearTarget = state.value.header.clearTarget) {
        if (target.scope != shopping.value.listId || (directoryStore !== NoListDirectory &&
            (target.scope != directory.value.selected || target.rows.any { it.second?.list != target.scope }))) return
        writeRows { store.removeAll(target.rows) }
    }

    private fun writeRows(write: suspend () -> Unit) {
        screen.update { it.copy(editingId = null) }
        viewModelScope.launch {
            try { write() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(historyError = true) } }
        }
    }

    private var listening: Job? = null
    /** Runs from the release of the band until the recogniser answers. */
    private var finalWait: Job? = null

    // Capture ------------------------------------------------------------

    fun onType() {
        val scope = captureDestination() ?: return
        if (screen.value.capture is CaptureState.Typing) return
        openKeyboard(scope)
    }

    /** Opens the field with the draft set aside earlier and the words heard so far, so changing to the keyboard loses neither. */
    private fun openKeyboard(scope: String, withoutSpeech: Boolean = false) {
        val heard = (screen.value.capture as? CaptureState.Listening)?.partial
        stopListening()
        val draft = hiddenDrafts.remove(scope) ?: CaptureState.Typing()
        screen.update { it.copy(captureScope = scope, editingId = null, capture = draft.copy(
            draft = listOfNotNull(draft.draft, heard).filter(String::isNotBlank).joinToString(", "),
            becauseSpeechIsUnavailable = withoutSpeech || draft.becauseSpeechIsUnavailable,
            microphoneRefused = if (withoutSpeech) permissionRefused else draft.microphoneRefused,
        )) }
    }

    private fun stopListening() {
        listening?.cancel()
        listening = null
        finalWait?.cancel()
        speech.stop()
    }

    /** The band has been pressed. */
    fun onMicrophoneGranted() {
        if (permissionRefused) {
            permissionRefused = false
            screen.update { it.copy(speechBlocked = false, speechRoute = speech.route()) }
        }
        onCaptureStart()
    }

    private var permissionRefused = false
    fun onCaptureStart() {
        val scope = captureDestination() ?: return
        val current = screen.value
        if (current.capture is CaptureState.Typing || captureLock.isLocked) return
        if (!current.speechBlocked && speech.isAvailable()) {
            (current.capture as? CaptureState.Listening)?.partial?.takeIf(String::isNotBlank)?.let { saveHeard(it, current.captureScope) }
            startListening(scope)
        } else openKeyboard(scope, withoutSpeech = true)
    }

    /**
     * The band has been released, or the gesture was cancelled. Both end the
     * capture: a person who slides their thumb off the band has still said the
     * thing, and throwing it away would be the more surprising behaviour.
     *
     * Some recognition services never answer a stop. After [FINAL_RESULT_WAIT]
     * the words heard so far are what was said.
     */
    fun onCaptureEnd() {
        if (screen.value.capture !is CaptureState.Listening) return
        speech.stop()
        if (finalWait?.isActive == true) return
        val scope = screen.value.captureScope
        finalWait = viewModelScope.launch {
            delay(FINAL_RESULT_WAIT)
            val capture = screen.value.capture as? CaptureState.Listening ?: return@launch
            listening?.cancel()
            listening = null
            commit(capture.partial, CaptureState.Idle, scope)
        }
    }

    fun onCaptureCancel() {
        val capture = screen.value.capture as? CaptureState.Listening ?: return
        stopListening()
        screen.update { it.copy(capture = if (capture.partial.isBlank()) CaptureState.Idle else CaptureState.Typing(capture.partial)) }
    }

    /**
     * The microphone was refused. Latch it, and open the keyboard now rather
     * than at the next press, so the gesture the person just made still ends in
     * a place they can type.
     */
    fun onSpeechUnavailable() {
        permissionRefused = true
        val scope = captureDestination() ?: return
        screen.update { it.copy(speechBlocked = true) }
        openKeyboard(scope, withoutSpeech = true)
    }

    fun onDraftChange(text: String) {
        screen.update {
            if (it.capture is CaptureState.Typing && !it.capture.saving) it.copy(capture = it.capture.copy(draft = text, unrecognized = false, incomplete = false)) else it
        }
    }

    fun onDraftSubmit() {
        val capture = screen.value.capture
        if (capture !is CaptureState.Typing || capture.saving) return
        val scope = screen.value.captureScope
        if (capture.draft.isBlank() || scope != captureDestination()) return
        screen.update { it.copy(capture = capture.copy(saving = true)) }
        // The field stays open with an empty draft: on a phone with no
        // recogniser this is the only way to add anything, and three items
        // should not cost three round trips to the band.
        val next = CaptureState.Typing(becauseSpeechIsUnavailable = capture.becauseSpeechIsUnavailable, microphoneRefused = capture.microphoneRefused)
        viewModelScope.launch { commit(capture.draft, next, scope) }
    }

    fun onDraftDismiss() {
        if ((screen.value.capture as? CaptureState.Typing)?.saving == true) return
        (screen.value.capture as? CaptureState.Typing)?.let { draft ->
            setAside(screen.value.captureScope, draft)
        }
        screen.update { it.copy(capture = CaptureState.Idle) }
    }

    /** Keeps a draft for the next time the keyboard opens on this list, after any text already waiting there. */
    private fun setAside(scope: String, draft: CaptureState.Typing) {
        if (draft.draft.isBlank()) return
        hiddenDrafts[scope] = draft.copy(draft = listOfNotNull(hiddenDrafts[scope]?.draft, draft.draft).joinToString(", "))
        saveDrafts()
    }

    private fun saveDrafts() {
        val drafts = hiddenDrafts.mapValuesTo(HashMap()) { it.value.draft }
        val open = screen.value
        val typed = (open.capture as? CaptureState.Typing)?.draft
        if (!typed.isNullOrBlank()) drafts[open.captureScope] = listOfNotNull(drafts[open.captureScope], typed).joinToString(", ")
        savedState[DRAFTS] = drafts
    }

    /** Shared notes are local drafts. Only a standalone recipe link may fetch a page. */
    fun onSharedText(text: String) {
        val trimmed = text.trim().replace('\u2028', '\n').replace('\u2029', '\n')
        val url = trimmed.takeIf { it.none(Char::isWhitespace) && Regex("https?://[^<>]+", RegexOption.IGNORE_CASE).matches(it) }
        if (url != null) onOpenRecipe(url) else {
            onOpenRecipe()
            screen.update { it.copy(recipe = it.recipe?.copy(fromShare = true)) }
            onRecipeMarkdown(text)
            onReadRecipeMarkdown()
        }
    }

    private fun startListening(scope: String) {
        listening?.cancel()
        finalWait?.cancel()
        screen.update { it.copy(captureScope = scope, capture = CaptureState.Listening(), editingId = null) }
        listening = viewModelScope.launch {
            var heard = ""
            var blankFinal = false
            try {
                speech.listen().collect { transcript ->
                    blankFinal = transcript.isFinal && transcript.text.isBlank()
                    if (transcript.text.isNotBlank()) heard = transcript.text
                    if (!transcript.isFinal) {
                        screen.update {
                            if (it.capture is CaptureState.Listening) {
                                it.copy(capture = CaptureState.Listening(transcript.text))
                            } else {
                                it
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                finalWait?.cancel()
                // A recogniser that dies mid-gesture must not eat what it heard.
                // Hand the partial to the keyboard and stop offering dictation.
                screen.update {
                    it.copy(
                        capture = CaptureState.Typing(heard, becauseSpeechIsUnavailable = true),
                        speechBlocked = true,
                    )
                }
                return@launch
            }
            finalWait?.cancel()
            if (blankFinal && heard.isNotBlank()) {
                screen.update { it.copy(capture = CaptureState.Typing(heard)) }
            } else commit(heard, CaptureState.Idle, scope)
        }
    }

    /**
     * Adds what an earlier press heard while the next press is already
     * listening. The band is busy, so anything that could not be added waits in
     * the keyboard's draft.
     */
    private fun saveHeard(utterance: String, scope: String) {
        viewModelScope.launch {
            val result = parser.parseCapture(utterance)
            val left = try {
                if (result.items.isEmpty()) utterance else {
                    addCaptured(result.items.map { CapturedDraft(it, utterance, expectedScope = scope.takeIf(String::isNotEmpty)) })
                    result.remainder
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                screen.update { it.copy(historyError = true) }
                utterance
            }
            setAside(scope, CaptureState.Typing(left))
        }
    }

    /** A capture remains editable until storage has accepted its parsed drafts. */
    private suspend fun commit(utterance: String, next: CaptureState, scope: String) {
        if (scope != captureDestination()) return
        val pending = screen.value.capture
        val result = parser.parseCapture(utterance)
        val parsed = result.items
        if (parsed.isEmpty()) {
            screen.update { it.copy(capture = if (utterance.isBlank()) next else
                (next as? CaptureState.Typing ?: CaptureState.Typing()).copy(draft = utterance, unrecognized = true)) }
            return
        }
        try {
            addCaptured(parsed.map { CapturedDraft(it, utterance, expectedScope = scope.takeIf(String::isNotEmpty)) })
            val capture = if (result.remainder.isBlank()) next else CaptureState.Typing(result.remainder, incomplete = true)
            screen.update { if (it.capture === pending) it.copy(capture = capture) else it }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            screen.update { if (it.capture === pending) it.copy(capture = CaptureState.Typing(utterance), historyError = true) else it }
        }
    }

    /**
     * A barcode came back from the scanner.
     *
     * Nothing is added yet. The barcode is looked up, or named from an earlier
     * confirmation, and the person confirms a name before the row exists. A
     * barcode alone is never a row: digits are not something to shop for.
     */
    fun onScanned(gtin: Gtin) {
        val state = screen.value
        if (gtin in state.scanLookups || state.scanNames.any { it.gtin == gtin }) return
        queueScanName(gtin, scanNameGeneration)
    }

    private fun queueScanName(gtin: Gtin, generation: Int, draft: io.theficos.usuals.ui.scan.ScanNameDraft? = null) {
        val scans = scanStore ?: return
        screen.update { it.copy(scanLookups = it.scanLookups + gtin) }
        viewModelScope.launch {
            val offer = try { scans.lookup(gtin) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { ScanNameOffer(gtin, null, null, false, ScanNameProblem.UNAVAILABLE) }
            if (generation != scanNameGeneration) return@launch
            screen.update { state -> state.copy(scanLookups = state.scanLookups - gtin,
                scanNames = if (state.scanNames.any { it.gtin == gtin }) state.scanNames else state.scanNames + offer.copy(draft = draft),
                prompt = null, repeatOffer = null) }
        }
    }

    /** New items go to the end of the list, which is where they were said. */

    // The list -----------------------------------------------------------

    fun updateShoppingTools(update: (io.theficos.usuals.ui.shopping.ShoppingToolsStore) -> Unit) {
        viewModelScope.launch(background) {
            try { update(shoppingTools) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(listProblem = ListProblem.PREFERENCES) } }
        }
    }
    fun onPin(row: ListRow) {
        val item = shopping.value.items.firstOrNull { it.id == row.id } ?: return
        updateShoppingTools { tools ->
            val existing = tools.state.value.portable.favorites.firstOrNull { it.matches(item.name, item.quantity, item.gtin, item.store) }
            if (existing != null) tools.unpin(existing.id)
            else if (tools.state.value.portable.favorites.size >= io.theficos.usuals.ui.shopping.MAX_FAVORITES)
                screen.update { it.copy(listProblem = ListProblem.FAVORITES_FULL) }
            else tools.pin(io.theficos.usuals.ui.shopping.SavedShoppingItem(
                UUID.randomUUID().toString(), item.name, item.quantity?.amount, item.quantity?.unit?.name, item.gtin?.value, item.store))
        }
    }
    fun onDefer(row: ListRow) {
        val snapshot = shopping.value
        val item = snapshot.items.firstOrNull { it.id == row.id && !it.checked } ?: return
        updateShoppingTools { tools ->
            tools.defer(snapshot.listId, item.id.value, item.version?.lifecycle ?: item.createdAt.toString(), snapshot.history.trips.map { it.id }.toSet())
            screen.update { it.copy(editingId = null) }
        }
    }
    fun onRestoreDeferred(row: ListRow) {
        val scope = shopping.value.listId
        updateShoppingTools { it.restore(scope, row.id.value) }
    }

    suspend fun updatePacks(update: (io.theficos.usuals.ui.shopping.ShoppingToolsStore) -> Unit): Boolean = try {
        withContext(background) { update(shoppingTools) }
        true
    } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { false }

    fun packOnList(row: io.theficos.usuals.ui.shopping.SavedShoppingItem): Boolean {
        val snapshot = shopping.value
        val aliases = snapshot.history.aliases.associate { it.fromKey to it.toKey }
        val key = io.theficos.usuals.parse.ItemIdentity.key(row.name, Normalizer.normalize(row.name), row.gtin?.let(Gtin::parse), aliases)
        return snapshot.items.any { io.theficos.usuals.parse.ItemIdentity.key(it, aliases) == key }
    }
    suspend fun addPack(rows: List<io.theficos.usuals.ui.shopping.SavedShoppingItem>, scope: String): Boolean = try {
        val added = smartStore.addPack(rows, scope)
        screen.update { it.copy(notice = ListNotice.PackAdded(added)) }
        true
    } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { false }

    fun onAddFavorite(item: io.theficos.usuals.ui.shopping.SavedShoppingItem) {
        val scope = shopping.value.listId
        viewModelScope.launch { try { smartStore.addAgain(listOf(item), scope) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(historyError = true) } } }
    }

    fun onCheckedRow(row: ListRow, checked: Boolean) {
        writeRows { store.setChecked(row.id, checked, row.version) }
    }
    fun onSwipeRemoveRow(row: ListRow) {
        val snapshot = shopping.value
        if (state.value.busy || snapshot.items.none { it.id == row.id && it.version == row.version }) return
        screen.update { current ->
            val pending = current.swipeRemoval?.takeIf { it.scope == snapshot.listId }
            if (pending?.rows?.any { it.id == row.id } == true || current.committingRemovals.any { batch -> batch.scope == snapshot.listId && batch.rows.any { it.id == row.id } }) current
            else current.copy(editingId = null, swipeRemoval = SwipeRemoval(++removalToken, snapshot.listId, pending?.rows.orEmpty() + row))
        }
    }

    fun onUndoSwipeRemoval(token: Long) {
        screen.update { if (it.swipeRemoval?.token == token) it.copy(swipeRemoval = null) else it }
    }

    fun onCommitSwipeRemoval(token: Long) {
        val pending = screen.value.swipeRemoval?.takeIf { it.token == token } ?: return
        if (shopping.value.listId != pending.scope || (directoryStore !== NoListDirectory && directory.value.selected != pending.scope)) {
            onUndoSwipeRemoval(token)
            return
        }
        screen.update { it.copy(swipeRemoval = null, committingRemovals = it.committingRemovals + pending) }
        viewModelScope.launch {
            try {
                store.removeAll(pending.rows.map { it.id to it.version })
                // Room emits after the transaction returns. Do not briefly show the old rows again.
                val projected = withTimeoutOrNull(5_000) {
                    shopping.first { snapshot ->
                        snapshot.listId != pending.scope || pending.rows.none { removed ->
                            snapshot.items.any { it.id == removed.id && it.version == removed.version }
                        }
                    }
                    shown.first { it.snapshot == shopping.value }
                }
                if (projected == null) screen.update { it.copy(listProblem = ListProblem.REMOVAL) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(listProblem = ListProblem.REMOVAL) } }
            finally { screen.update { it.copy(committingRemovals = it.committingRemovals.filterNot { batch -> batch.token == token }) } }
        }
    }

    fun onRemoveRow(row: ListRow) {
        writeRows { store.remove(row.id, row.version) }
    }
    fun onHintRow(row: ListRow) {
        val quantity = row.quantityHint ?: return
        viewModelScope.launch {
            try { smartStore.acceptQuantityHint(row.id, quantity, row.version) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { screen.update { it.copy(historyError = true) } }
        }
    }
    fun onCheckedChange(id: ItemId, checked: Boolean) {
        writeRows { store.setChecked(id, checked, shopping.value.items.firstOrNull { it.id == id }?.version) }
    }

    fun onToggleCheckedSection() {
        screen.update { it.copy(checkedExpanded = !it.checkedExpanded, editingId = null) }
    }

    fun onConfirmRemove(id: ItemId) {
        writeRows { store.remove(id, shopping.value.items.firstOrNull { it.id == id }?.version) }
    }

    override fun onCleared() {
        speech.stop()
        super.onCleared()
    }

    // Projection ---------------------------------------------------------

    private class Listed(
        val snapshot: ShoppingSnapshot = ShoppingSnapshot(),
        val ordered: List<Item> = emptyList(),
        val presentation: Map<ItemId, ItemPresentation> = emptyMap(),
        val memory: BarcodeMemory = BarcodeMemory(snapshot.history),
        val rows: ListUiState = ListUiState(),
    ) {
        /** Every product barcode a visible row stands for, its own or remembered. */
        val barcodes: Set<Gtin> = (rows.pending + rows.checked + rows.deferred).mapNotNull { it.productGtin }.toSet()

        fun withRows(next: ListUiState) = Listed(snapshot, ordered, presentation, memory, next)
    }

    private fun Listed.withFacts(facts: Map<Gtin, io.theficos.usuals.enrich.ProductQuality>, choices: io.theficos.usuals.ui.product.RowFactsChoices?): Listed {
        if (choices == null || facts.isEmpty()) return this
        fun ListRow.annotated(): ListRow {
            // A sister-database record has no grade to show, whatever its fields say.
            val quality = productGtin?.let(facts::get)?.takeIf { it.productType == io.theficos.usuals.enrich.ProductType.FOOD } ?: return this
            return copy(grade = quality.nutriScore.takeIf { choices.showGrades },
                allergens = io.theficos.usuals.smart.AllergenAvoidance.match(quality.allergens, quality.traces, choices.avoid).takeIf { it.flagged })
        }
        return withRows(rows.copy(pending = rows.pending.map { it.annotated() }, checked = rows.checked.map { it.annotated() },
            deferred = rows.deferred.map { it.annotated() }))
    }

    private fun list(snapshot: ShoppingSnapshot, personal: io.theficos.usuals.ui.shopping.ShoppingPreferences, selectedStore: String?): Listed {
        val facts = snapshot.history
        // Position first, then the timestamp, then the id: two items dropped at
        // the same position by two phones still land in the same order on both.
        val ordered = snapshot.items.sortedWith(
            compareBy({ it.position }, { it.createdAt }, { it.id.value }),
        )
        val stores = ordered.mapNotNull { item -> item.store?.trim()?.ifEmpty { null } }.distinctBy(::storeKey).sortedWith(String.CASE_INSENSITIVE_ORDER)
        val filter = selectedStore
        val visible = if (filter == null) ordered else ordered.filter { storeKey(it.store) == storeKey(filter) }
        val presentation = smartStore.present(ordered, facts)
        val memory = BarcodeMemory(facts)
        val saved = personal.deferred[snapshot.listId]
        val isDeferred = io.theficos.usuals.ui.shopping.deferredItems(saved, facts.trips.map { it.id })
        return Listed(snapshot, ordered, presentation, memory, ListUiState(
            personal = personal,
            packRows = ordered.map { toRow(it, presentation[it.id], memory) },
            favoritesOnList = personal.portable.favoritesOnList(ordered, facts),
            repeatSuggestionKeys = io.theficos.usuals.parse.ItemIdentity.preferences(facts.preferences,
                facts.aliases.associate { it.fromKey to it.toKey }).filterValues { it.repeatEveryDays != null && !it.muted }.keys,
            deferred = visible.filter(isDeferred).map { toRow(it, presentation[it.id], memory) },
            reviewCandidates = smartStore.review(clock(), facts, ordered),
            stores = stores, selectedStore = filter,
            // Everything on the list, bought or not. It is the size of the
            // shop, which is what the number is being read for.
            header = ListHeader(itemCount = visible.size, clearTarget = ClearTarget(
                snapshot.listId, snapshot.items.map { it.id to it.version })),
            pending = visible.filterNot { it.checked || isDeferred(it) }.map { toRow(it, presentation[it.id], memory) },
            // Latest first: the row ticked by mistake is the one looked for.
            checked = visible.filter { it.checked }.sortedByDescending { it.checkedAt }.map { toRow(it, presentation[it.id], memory) },
        ))
    }

    private fun project(listed: Listed, matches: List<ItemMemory>, screen: ScreenState): ListUiState {
        val removal = screen.swipeRemoval?.takeIf { it.scope == listed.snapshot.listId }
        val hidden = (screen.committingRemovals + listOfNotNull(removal)).filter { it.scope == listed.snapshot.listId }
            .flatMap { it.rows }.map { it.id }.toSet()
        return listed.rows.copy(
            swipeRemoval = removal,
            pending = listed.rows.pending.filterNot { it.id in hidden },
            checked = listed.rows.checked.filterNot { it.id in hidden },
            deferred = listed.rows.deferred.filterNot { it.id in hidden },
            header = listed.rows.header.copy(itemCount = (listed.rows.pending + listed.rows.checked + listed.rows.deferred).count { it.id !in hidden }),
            productInfo = screen.productInfo,
            basketAvailable = screen.basketAvailable,
            basket = screen.basket,
            captureMatches = screen.captureMatches,
            matchingBusy = screen.matchingBusy,
            matchingError = screen.matchingError,
            repeatOffer = screen.repeatOffer,
            recipe = screen.recipe?.takeIf { it.scope == listed.snapshot.listId },
            review = screen.review?.takeIf { it.scope == listed.snapshot.listId },
            scanNames = screen.scanNames,
            scanPending = screen.scanLookups + screen.scanNames.map { it.gtin },
            lastScan = screen.lastScan,
            checkedExpanded = screen.checkedExpanded,
            finishedInShoppingMode = screen.finishedInShoppingMode,
            firstShop = screen.firstShop && screen.finishedTrip != null,
            listProblem = screen.listProblem,
            notice = screen.notice,
            finishedTrip = screen.finishedTrip?.takeIf { screen.finishedScope == listed.snapshot.listId }?.takeIf { historyStore !is io.theficos.usuals.ui.history.ScopedHistoryStore || listed.snapshot.history.trips.any { trip -> trip.id == it.trip.id } },
            prompt = screen.prompt,
            busy = screen.busy,
            historyError = screen.historyError || screen.listProblem != null,
            capture = if (screen.captureScope == listed.snapshot.listId) screen.capture else CaptureState.Idle,
            speechRoute = screen.speechRoute,
            editing = if (screen.editingId == null) null else screen.editingSnapshot ?: listed.ordered.firstOrNull { it.id == screen.editingId }?.let { toRow(it, listed.presentation[it.id], listed.memory) },
            transfer = screen.transfer?.takeIf { it.source.id == listed.snapshot.listId },
            transferResult = screen.transferResult,
            autocomplete = matches,
        )
    }

    private fun toRow(item: Item, presentation: ItemPresentation?, memory: BarcodeMemory): ListRow {
        // Typed rows ask too, not only suggestions and repeats: a staple scanned
        // once then shows its product on every later trip.
        val remembered = if (item.gtin == null) memory.remembered(item) else null
        return ListRow(
            id = item.id,
            name = displayName(item.name),
            quantity = item.quantity,
            note = item.note,
            checked = item.checked,
            rawName = item.name,
            gtin = item.gtin,
            category = presentation?.category ?: Category.OTHER,
            categoryOverride = presentation?.override,
            categoryHint = presentation?.categoryHint,
            repeatEveryDays = presentation?.repeatEveryDays,
            useRepeatDetails = presentation?.useRepeatDetails ?: false,
            fromSuggestion = item.fromSuggestion,
            quantityHint = presentation?.quantityHint,
            store = item.store,
            version = item.version,
            productGtin = item.gtin ?: remembered?.gtin,
            provenance = if (item.gtin != null) io.theficos.usuals.ui.product.ProductProvenance.Scanned
                else remembered?.let { io.theficos.usuals.ui.product.ProductProvenance.Remembered(it.lastBoughtAt) },
        )
    }

    /**
     * Lift the first letter for display only.
     *
     * `Item.name` keeps the person's own words and casing, and a recogniser
     * hands back "leche entera" once the leading "añade" has been stripped. A
     * list of lowercase rows reads like a chat log rather than something
     * written down, so the row starts with a capital and the stored name does
     * not change.
     */
    private fun displayName(name: String): String =
        if (name.isNotEmpty() && name[0].isLowerCase()) {
            name.replaceFirstChar { it.uppercaseChar() }
        } else {
            name
        }

    private companion object { const val DRAFTS = "drafts" }
}
