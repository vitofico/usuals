package io.theficos.usuals.ui.list

import android.content.Intent
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.outlined.Repeat
import io.theficos.usuals.ui.recipe.RecipeImportSheet
import io.theficos.usuals.ui.scan.ScanNameSheet
import io.theficos.usuals.smart.ItemMemory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import io.theficos.usuals.ui.theme.ListHeaderArtwork
import io.theficos.usuals.ui.theme.BackgroundStyle
import io.theficos.usuals.ui.theme.LocalBackgroundStyle
import io.theficos.usuals.ui.theme.categoryAccent
import io.theficos.usuals.ui.theme.ambientLabelBacking
import io.theficos.usuals.ui.NutriScoreChip
import io.theficos.usuals.ui.allergenList
import io.theficos.usuals.ui.theme.cautionColor
import io.theficos.usuals.smart.AllergenMatch
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import io.theficos.usuals.smart.Category
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.theficos.usuals.ui.shopping.ListDensity
import io.theficos.usuals.ui.shopping.categoryOrder
import io.theficos.usuals.ui.shopping.storeKey
import io.theficos.usuals.ui.components.AccessRefused
import io.theficos.usuals.ui.components.ChoiceMenuItem
import io.theficos.usuals.R
import io.theficos.usuals.model.Quantity
import io.theficos.usuals.model.ItemId

/** Test handles. Named here so a test never has to match on translated copy. */
const val CaptureBandTag: String = "capture_band"
const val DraftFieldTag: String = "capture_draft"
const val CheckedDividerTag: String = "checked_divider"
const val ShoppingListTag: String = "shopping_list"

/**
 * Everything the list can do, in one bag.
 *
 * A dozen separate lambda parameters on [ListContent] would be unreadable at
 * both ends, and defaulting them all to no-ops lets a test or a preview supply
 * only the two it cares about.
 */
data class ListActions(
    val shoppingMode: Boolean = false,
    val onPin: (ListRow) -> Unit = {},
    val onDefer: (ListRow) -> Unit = {},
    val onRestoreDeferred: (ListRow) -> Unit = {},
    val onShoppingTools: () -> Unit = {},
    val onShoppingMode: () -> Unit = {},
    val onListDensity: (ListDensity) -> Unit = {},
    val onAutomaticDensity: () -> Unit = {},
    val onListDensityOpened: () -> Unit = {},
    val openListDensityMenu: Boolean = false,
    val onListDensityMenuOpened: () -> Unit = {},
    val listDensityIsNew: Boolean = false,
    val onCaptureStart: () -> Unit = {},
    val onCaptureEnd: () -> Unit = {},
    val onCaptureCancel: () -> Unit = {},
    val onType: () -> Unit = {},
    val onDraftChange: (String) -> Unit = {},
    val onDraftSubmit: () -> Unit = {},
    val onDraftDismiss: () -> Unit = {},
    val onCheckedChange: (ItemId, Boolean) -> Unit = { _, _ -> },
    val onToggleCheckedSection: () -> Unit = {},
    val onEditItem: (ItemId) -> Unit = {},
    val onEditRow: ((ListRow) -> Unit)? = null,
    val onCheckedRow: ((ListRow, Boolean) -> Unit)? = null,
    val onRemoveRow: ((ListRow) -> Unit)? = null,
    val onSwipeRemoveRow: ((ListRow) -> Unit)? = null,
    val onUndoSwipeRemoval: (Long) -> Unit = {},
    val onCommitSwipeRemoval: (Long) -> Unit = {},
    val onHintRow: (ListRow) -> Unit = {},
    val onDismissEdit: () -> Unit = {},
    val onProductInfo: (ListRow) -> Unit = {},
    val onDismissProduct: () -> Unit = {},
    val onRefreshProduct: () -> Unit = {},
    val onSaveEdit: (ItemEdit) -> Unit = {},
    val onTransferItem: (ListRow) -> Unit = {},
    val onConfirmTransfer: (String, Boolean) -> Unit = { _, _ -> },
    val onDismissTransfer: () -> Unit = {},
    val onDismissTransferResult: () -> Unit = {},
    val onStoreFilter: (String?) -> Unit = {},
    val onConfirmScanName: (io.theficos.usuals.model.Gtin, String, Quantity?) -> Unit = { _, _, _ -> },
    val onSkipScanName: (io.theficos.usuals.model.Gtin) -> Unit = {},
    val onSkipScanNames: () -> Unit = {},
    val onEnableScanLookup: (() -> Unit)? = null,
    val onRetryScanName: (io.theficos.usuals.model.Gtin, io.theficos.usuals.ui.scan.ScanNameDraft) -> Unit = { _, _ -> },
    val onOpenRecipe: () -> Unit = {},
    val onRecipeUrl: (String) -> Unit = {},
    val onReadRecipe: () -> Unit = {},
    val onRecipeModel: () -> Unit = {},
    val onRecipeExcerpt: (String) -> Unit = {},
    val onReviewExcerpt: () -> Unit = {},
    val onRecipeSetTotal: (io.theficos.usuals.recipe.IngredientReview) -> Unit = {},
    val onRecipeSource: (io.theficos.usuals.ui.recipe.RecipeSource) -> Unit = {},
    val onRecipeMarkdown: (String) -> Unit = {},
    val onReadRecipeMarkdown: () -> Unit = {},
    val onRecipeMarkdownFile: (String) -> Unit = {},
    val onRecipePhoto: (String) -> Unit = {},
    val onCreateRecipePhoto: () -> String? = { null },
    val onReleaseRecipePhoto: (String) -> Unit = {},
    val onRecipeFileFailure: () -> Unit = {},
    val onEmojiQuantities: (Boolean) -> Unit = {},
    val onRecipeChoose: (Int) -> Unit = {},
    val onRecipeEdit: (Int, io.theficos.usuals.parse.ParsedItem) -> Unit = { _, _ -> },
    val onRecipePantry: (String, Boolean) -> Unit = { _, _ -> },
    val onRecipeScale: (Double) -> Unit = {},
    val onRecipeToggle: (Int) -> Unit = {},
    val onRecipeToggleAll: () -> Unit = {},
    val onAddRecipe: () -> Unit = {},
    val onDismissRecipe: () -> Unit = {},
    val onCaptureMatchSelect: (ItemId, String?) -> Unit = { _, _ -> },
    val onApplyCaptureMatches: () -> Unit = {},
    val onKeepCaptureWording: () -> Unit = {},
    val onUndoCaptureMatch: (ItemId) -> Unit = {},
    val onRepeatOffer: (Boolean) -> Unit = {},
    val onOpenReview: () -> Unit = {},
    val onCloseReview: () -> Unit = {},
    val onAddReview: () -> Unit = {},
    val onAddReviewQuantity: () -> Unit = {},
    val onResumeReview: (Boolean) -> Unit = {},
    val onSkipReview: () -> Unit = {},
    val onUndoReview: () -> Unit = {},
    val onMoreReview: () -> Unit = {},
    val onMuteReview: () -> Unit = {},
    val onAutocomplete: (ItemMemory) -> Unit = {},
    val onMuteAutocomplete: (ItemMemory) -> Unit = {},
    val onConfirmRemove: (ItemId) -> Unit = {},
    val onOpenScan: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onOpenAccount: () -> Unit = {},
    val onRetrySync: () -> Unit = {},
    val onDismissRemovalNotice: () -> Unit = {},
    val onDismissConflict: (String) -> Unit = {},
    val onAddVariant: (String, String, String) -> Unit = { _, _, _ -> },
    val onReviewConflict: (ListConflict) -> Unit = {},
    val onSelectList: (String) -> Unit = {},
    val onCreateList: (String) -> Unit = {},
    val onOpenHistory: () -> Unit = {},
    val onOpenSavedShop: (String) -> Unit = {},
    val onOpenWallet: () -> Unit = {},
    val onOpenReceipt: (String) -> Unit = {},
    val onShareList: () -> Unit = {},
    val onShareText: () -> Unit = {},
    /** Null hides the menu entry: the basket overview is off. */
    val onBasketOverview: (() -> Unit)? = null,
    val onRenameList: (String, String) -> Unit = { _, _ -> },
    val onListColor: (NamedList, io.theficos.usuals.model.ListColor?) -> Unit = { _, _ -> },
    val onRemoveList: (String) -> Unit = {},
    val onArchiveList: (String, Boolean) -> Unit = { _, _ -> },
    val onFinishShop: (Set<ItemId>?) -> Unit = {},
    val onFinishRows: ((List<ListRow>, Set<ItemId>?) -> Unit)? = null,
    val onUndoFinish: () -> Unit = {},
    val onDismissPrompt: () -> Unit = {},
    val onDismissFinished: () -> Unit = {},
    val onDismissHistoryError: () -> Unit = {},
    val onDismissNotice: (ListNotice) -> Unit = {},
    val onClearItems: (ClearTarget) -> Unit = {},
)

/**
 * The list, wired up: state from the view model, and the one piece of Android
 * the view model must not know about, which is the microphone permission.
 *
 * The permission is asked for on the first press of the band and never again.
 * A refusal is not an error state and it does not put a dialog on screen: the
 * band opens a text field in the same place, and dictation stops being offered
 * for the rest of the session. That is the design's rule for a denied camera
 * applied to the microphone, and it is the same rule for both because a person
 * who said no once should not be asked on every item.
 */
@Composable
fun ListScreen(
    vm: ListViewModel,
    onOpenScan: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    sharedText: String? = null,
    sharedFile: String? = null,
    requestTyping: Boolean = false,
    onEnableScanLookup: (() -> Unit)? = null,
    onSharedTextConsumed: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenSavedShop: (String) -> Unit = {},
    onOpenSharing: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    onOpenWallet: () -> Unit = {},
    onChooseWallet: () -> Unit = {},
    onOpenReceipt: (String) -> Unit = {},
    openListDensityMenu: Boolean = false,
    onListDensityMenuOpened: () -> Unit = {},
    listDensityIsNew: Boolean = false,
    onListDensityDiscovered: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val imports by vm.imports.collectAsStateWithLifecycle()
    imports.firstOrNull()?.let { job ->
        if (job.failed) AlertDialog(
            onDismissRequest = {},
            text = { Text(stringResource(R.string.capture_failed, job.done, job.rows.size - job.done)) },
            confirmButton = { TextButton(onClick = { vm.resolveImport(true) }) { Text(stringResource(R.string.capture_retry)) } },
            dismissButton = { TextButton(onClick = { vm.resolveImport(false) }) { Text(stringResource(R.string.edit_cancel)) } },
        ) else if (job.rows.size > 100) {
            androidx.compose.ui.window.Popup(alignment = Alignment.TopCenter) {
                androidx.compose.material3.Surface {
                    Text(stringResource(R.string.capture_progress, job.done, job.rows.size), Modifier.padding(12.dp))
                }
            }
        }
    }
    val context = LocalContext.current
    var toolsOpen by rememberSaveable { mutableStateOf(false) }
    var packsOpen by rememberSaveable { mutableStateOf(false) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val view = androidx.compose.ui.platform.LocalView.current
    var reminderOpen by rememberSaveable { mutableStateOf(false) }
    var shareOpen by rememberSaveable(state.directory.selected) { mutableStateOf(false) }
    if (shareOpen) ShareTextDialog(state, onShare = { text ->
        shareOpen = false
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }, context.getString(R.string.share_list)))
    }, onDismiss = { shareOpen = false })
    if (reminderOpen) vm.reminders?.let { io.theficos.usuals.ui.shopping.ReminderSheet(it) { reminderOpen = false } }
    state.basket?.let { io.theficos.usuals.ui.basket.BasketOverviewSheet(it, vm::onDismissBasket) }
    if (toolsOpen) io.theficos.usuals.ui.shopping.ShoppingToolsSheet(state.personal, state.selectedStore,
        vm::updateShoppingTools, vm::onAddFavorite, { toolsOpen = false },
        onReminder = vm.reminders?.let { { toolsOpen = false; reminderOpen = true } }, alreadyAdded = state.favoritesOnList, onChooseWallet = onChooseWallet,
        onPacks = { toolsOpen = false; packsOpen = true })
    if (packsOpen) key(state.directory.selected, state.personal.packOwner) {
        io.theficos.usuals.ui.shopping.OccasionPacksSheet(state.personal, state.packRows, vm::packOnList,
            vm::updatePacks, { vm.addPack(it, state.directory.selected) }, { packsOpen = false })
    }
    var microphoneAsked by rememberSaveable { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.onOpened()
            if (event == Lifecycle.Event.ON_PAUSE) vm.onCaptureCancel()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); vm.onCaptureCancel() }
    }

    DisposableEffect(owner, view, state.personal.mode, state.personal.keepAwake) {
        val previous = view.keepScreenOn
        fun update() { view.keepScreenOn = previous || state.personal.mode && state.personal.keepAwake && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        val observer = LifecycleEventObserver { _, _ -> update() }
        owner.lifecycle.addObserver(observer); update()
        onDispose { owner.lifecycle.removeObserver(observer); view.keepScreenOn = previous }
    }

    // Granting does not start a capture: by the time the system dialog closes
    // the person has long since let go of the band. They press again, and this
    // time it listens.
    val microphone = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (!granted) vm.onSpeechUnavailable() }

    fun consumeIncoming() {
        if (sharedFile != null) {
            vm.onOpenRecipe()
            vm.onRecipeMarkdownFile(sharedFile)
        } else if (!sharedText.isNullOrBlank()) vm.onSharedText(sharedText)
        onSharedTextConsumed()
    }
    // Cold-start shares wait until the directory and shopping snapshot agree on the destination.
    val destinationReady = !state.busy && vm.hasCaptureDestination()
    if (destinationReady && (!sharedText.isNullOrBlank() || sharedFile != null)) {
        if (vm.hasActiveImportOrEdit()) {
            AlertDialog(onDismissRequest = onSharedTextConsumed,
                text = { Text(stringResource(R.string.capture_replace)) },
                confirmButton = { TextButton(onClick = { consumeIncoming() }, enabled = !state.busy) { Text(stringResource(R.string.capture_replace_action)) } },
                dismissButton = { TextButton(onClick = onSharedTextConsumed) { Text(stringResource(R.string.draft_keep_editing)) } })
        } else LaunchedEffect(sharedText, sharedFile) { consumeIncoming() }
    }
    LaunchedEffect(requestTyping, state.directory.selected, destinationReady) {
        if (requestTyping && destinationReady && state.directory.selected.isNotBlank()) {
            if (!vm.hasActiveImportOrEdit() && state.capture == CaptureState.Idle) vm.onType()
            onSharedTextConsumed()
        }
    }

    // Read when tapped, not captured as a value, so the row lambdas stay equal and unchanged rows skip recomposition.
    val haptics by rememberUpdatedState(state.personal.mode && state.personal.haptics)
    ListContent(
        state = state,
        actions = ListActions(
            shoppingMode = state.personal.mode,
            onShoppingTools = { toolsOpen = true },
            onShoppingMode = { vm.updateShoppingTools { it.mode(!it.state.value.mode) } },
            onAutomaticDensity = { vm.updateShoppingTools { it.listDensity(null) } },
            onListDensity = { density -> vm.updateShoppingTools { it.listDensity(density) } },
            onListDensityOpened = onListDensityDiscovered,
            openListDensityMenu = openListDensityMenu,
            onListDensityMenuOpened = onListDensityMenuOpened,
            listDensityIsNew = listDensityIsNew,
            onPin = vm::onPin, onDefer = vm::onDefer, onRestoreDeferred = vm::onRestoreDeferred,
            onCaptureStart = {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                when {
                    state.speechRoute == SpeechRoute.UNAVAILABLE -> vm.onType()
                    granted -> vm.onMicrophoneGranted()
                    !microphoneAsked -> {
                        microphoneAsked = true
                        microphone.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    else -> vm.onSpeechUnavailable()
                }
            },
            onCaptureEnd = vm::onCaptureEnd,
            onCaptureCancel = vm::onCaptureCancel,
            onType = vm::onType,
            onDraftChange = vm::onDraftChange,
            onDraftSubmit = vm::onDraftSubmit,
            onDraftDismiss = vm::onDraftDismiss,
            onCheckedChange = vm::onCheckedChange,
            onToggleCheckedSection = vm::onToggleCheckedSection,
            onEditItem = vm::onEditItem,
            onEditRow = vm::onEditRow, onCheckedRow = { row, checked ->
                if (haptics) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                vm.onCheckedRow(row, checked)
            }, onRemoveRow = vm::onRemoveRow, onHintRow = vm::onHintRow,
            onSwipeRemoveRow = vm::onSwipeRemoveRow,
            onUndoSwipeRemoval = vm::onUndoSwipeRemoval,
            onCommitSwipeRemoval = vm::onCommitSwipeRemoval,
            onDismissEdit = vm::onDismissEdit,
            onProductInfo = vm::onProductInfo,
            onDismissProduct = vm::onDismissProduct,
            onRefreshProduct = vm::onRefreshProduct,
            onSaveEdit = vm::onSaveEdit,
            onTransferItem = vm::onTransferItem,
            onConfirmTransfer = vm::onConfirmTransfer,
            onDismissTransfer = vm::onDismissTransfer,
            onDismissTransferResult = vm::onDismissTransferResult,
            onAutocomplete = vm::onAutocomplete,
            onMuteAutocomplete = vm::onMuteAutocomplete,
            onOpenReview = vm::onOpenReview,
            onCloseReview = vm::onCloseReview,
            onAddReview = vm::onAddReview,
            onAddReviewQuantity = vm::onAddReviewQuantity,
            onResumeReview = vm::onResumeReview,
            onSkipReview = vm::onSkipReview,
            onUndoReview = vm::onUndoReview,
            onMoreReview = vm::onMoreReview,
            onMuteReview = vm::onMuteReview,
            onStoreFilter = vm::onStoreFilter,
            onConfirmScanName = vm::onConfirmScanName,
            onSkipScanName = vm::onSkipScanName,
            onSkipScanNames = vm::onSkipScanNames,
            onEnableScanLookup = onEnableScanLookup,
            onRetryScanName = vm::onRetryScanName,
            onOpenRecipe = { vm.onOpenRecipe() },
            onRecipeUrl = vm::onRecipeUrl,
            onReadRecipe = vm::onReadRecipe,
            onRecipeModel = vm::onRecipeModel,
            onRecipeExcerpt = vm::onRecipeExcerpt,
            onReviewExcerpt = vm::onReviewExcerpt,
            onRecipeSetTotal = vm::onRecipeSetTotal,
            onRecipeSource = vm::onRecipeSource,
            onRecipeMarkdown = vm::onRecipeMarkdown,
            onReadRecipeMarkdown = vm::onReadRecipeMarkdown,
            onRecipeMarkdownFile = vm::onRecipeMarkdownFile,
            onRecipePhoto = vm::onRecipePhoto,
            onCreateRecipePhoto = vm::createRecipePhoto,
            onReleaseRecipePhoto = vm::releaseRecipePhoto,
            onRecipeFileFailure = vm::onRecipeFileFailure,
            onEmojiQuantities = vm::onEmojiQuantities,
            onRecipeChoose = vm::onRecipeChoose, onRecipeEdit = vm::onRecipeEdit,
            onRecipePantry = vm::onRecipePantry, onRecipeScale = vm::onRecipeScale,
            onRecipeToggle = vm::onRecipeToggle,
            onRecipeToggleAll = vm::onRecipeToggleAll,
            onAddRecipe = vm::onAddRecipe,
            onDismissRecipe = vm::onDismissRecipe,
            onCaptureMatchSelect = vm::onCaptureMatchSelect,
            onApplyCaptureMatches = vm::onApplyCaptureMatches,
            onKeepCaptureWording = vm::onKeepCaptureWording,
            onUndoCaptureMatch = vm::onUndoCaptureMatch,
            onRepeatOffer = vm::onRepeatOffer,
            onConfirmRemove = vm::onConfirmRemove,
            onOpenScan = onOpenScan,
            onOpenSettings = onOpenSettings,
            onOpenAccount = onOpenAccount,
            onOpenHistory = onOpenHistory,
            onOpenSavedShop = onOpenSavedShop,
            onOpenWallet = onOpenWallet,
            onOpenReceipt = onOpenReceipt,
            onSelectList = vm::onSelectList,
            onRetrySync = vm::onRetrySync,
            onDismissRemovalNotice = vm::onDismissRemovalNotice,
            onDismissConflict = vm::onDismissConflict,
            onAddVariant = vm::onAddVariant,
            onReviewConflict = vm::onReviewConflict,
            onCreateList = vm::onCreateList,
            onShareList = onOpenSharing,
            onRenameList = vm::onRenameList,
            onListColor = vm::onListColor,
            onRemoveList = vm::onRemoveList,
            onBasketOverview = if (state.basketAvailable) vm::onBasketOverview else null,
            onArchiveList = vm::onArchiveList,
            onShareText = { shareOpen = true },
            onFinishShop = { vm.onFinishShop(it) },
            onFinishRows = { rows, ids -> vm.onFinishShop(ids, rows.mapNotNull { it.version }.takeIf { it.size == rows.size }) },
            onUndoFinish = vm::onUndoFinish,
            onDismissPrompt = vm::onDismissPrompt,
            onDismissFinished = vm::onDismissFinished,
            onDismissHistoryError = vm::onDismissHistoryError,
            onDismissNotice = vm::onDismissNotice,
            onClearItems = vm::onClearItems,
        ),
        modifier = modifier,
    )
}

/**
 * The list surface itself, with no view model and no Android permissions in
 * sight, so it can be rendered by a test or a preview from a plain state
 * object.
 *
 * Three bands, top to bottom: who this list belongs to, the list, and the
 * capture surface. The middle one gets all the remaining height and the other
 * two are as short as they can be.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListContent(
    state: ListUiState,
    actions: ListActions,
    modifier: Modifier = Modifier,
) {
    val removalSnackbar = remember { SnackbarHostState() }
    val removal = state.swipeRemoval
    val removalMessage = if (removal != null) pluralStringResource(R.plurals.swipe_removed, removal.rows.size, removal.rows.size) else ""
    val undoLabel = stringResource(R.string.finish_shop_undo)
    val currentActions by rememberUpdatedState(actions)
    LaunchedEffect(removal?.token) {
        removalSnackbar.currentSnackbarData?.dismiss()
        if (removal != null) {
            val result = removalSnackbar.showSnackbar(removalMessage, undoLabel, withDismissAction = true, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) currentActions.onUndoSwipeRemoval(removal.token)
            else currentActions.onCommitSwipeRemoval(removal.token)
        }
    }
    val notice = state.notice
    val noticeText = notice?.let { noticeText(it) }.orEmpty()
    val showAll = stringResource(R.string.store_all)
    // A removal can still be undone, so a notice waits until that offer is gone.
    LaunchedEffect(notice, removal == null) {
        if (notice != null && removal == null) {
            val hidden = notice is ListNotice.Hidden
            val result = removalSnackbar.showSnackbar(noticeText, if (hidden) showAll else null, withDismissAction = hidden,
                duration = if (hidden) SnackbarDuration.Long else SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) currentActions.onStoreFilter(null)
            currentActions.onDismissNotice(notice)
        }
    }
    var repeatToMute by remember(state.directory.selected) { mutableStateOf<ItemMemory?>(null) }
    repeatToMute?.let { pending ->
        AlertDialog(onDismissRequest = { repeatToMute = null },
            title = { Text(stringResource(R.string.memory_stop_repeat_title, pending.name)) },
            text = { Text(stringResource(R.string.memory_stop_repeat_help)) },
            confirmButton = { TextButton(onClick = {
                repeatToMute = null
                actions.onMuteAutocomplete(pending)
            }) { Text(stringResource(R.string.memory_stop_suggesting)) } },
            dismissButton = { TextButton(onClick = { repeatToMute = null }) { Text(stringResource(R.string.edit_cancel)) } })
    }
    state.editing?.let { row ->
        EditItemSheet(row, state.busy, actions.onSaveEdit, actions.onDismissEdit,
            onRemove = { actions.onRemoveRow?.invoke(row) ?: actions.onConfirmRemove(it) },
            onPin = { actions.onPin(row) }, onDefer = { actions.onDefer(row) },
            pinned = state.personal.portable.favorites.any { it.matches(row.rawName, row.quantity, row.gtin, row.store) },
            onProductInfo = row.productGtin?.let { { actions.onProductInfo(row) } },
            onTransfer = row.version?.takeIf { it.list == state.directory.selected }?.let { { actions.onTransferItem(row) } }, stores = state.stores)
    }
    state.transfer?.let { request ->
        TransferItemDialog(request.row, request.source, state.directory, state.busy,
            actions.onConfirmTransfer, actions.onDismissTransfer)
    }
    state.transferResult?.let { outcome ->
        AlertDialog(onDismissRequest = actions.onDismissTransferResult,
            text = { Text(stringResource(when (outcome) {
                io.theficos.usuals.model.ItemTransferResult.SOURCE_CHANGED -> R.string.transfer_source_changed
                io.theficos.usuals.model.ItemTransferResult.DESTINATION_UNAVAILABLE -> R.string.transfer_destination_unavailable
                // An item that was copied or moved is a notice under the list, not a dialog.
                else -> R.string.transfer_source_kept
            })) },
            confirmButton = { TextButton(onClick = actions.onDismissTransferResult) { Text(stringResource(android.R.string.ok)) } })
    }
    state.productInfo?.let { info ->
        io.theficos.usuals.ui.product.ProductInfoSheet(info, actions.onRefreshProduct,
            { actions.onDismissProduct(); actions.onOpenSettings() }, actions.onDismissProduct)
    }
    state.recipe?.let { RecipeImportSheet(it, actions.onRecipeUrl, actions.onReadRecipe, actions.onRecipeModel,
        actions.onRecipeToggle, actions.onAddRecipe, actions.onDismissRecipe,
        actions.onRecipeSource, actions.onRecipeMarkdown, actions.onReadRecipeMarkdown, actions.onRecipeMarkdownFile,
        actions.onRecipePhoto, actions.onCreateRecipePhoto, actions.onReleaseRecipePhoto, actions.onRecipeFileFailure,
        state.personal.emojiQuantities, actions.onEmojiQuantities,
        onExcerpt = actions.onRecipeExcerpt, onReviewExcerpt = actions.onReviewExcerpt, onSetTotal = actions.onRecipeSetTotal,
        onChoose = actions.onRecipeChoose, onEdit = actions.onRecipeEdit, onPantry = actions.onRecipePantry, onScale = actions.onRecipeScale,
        onToggleAll = actions.onRecipeToggleAll) }
    if (state.productInfo == null && state.recipe == null && state.editing == null && state.transfer == null && state.transferResult == null) state.scanNames.firstOrNull()?.let {
        ScanNameSheet(it, state.scanNames.size, state.busy, { name, quantity -> actions.onConfirmScanName(it.gtin, name, quantity) },
            { actions.onSkipScanName(it.gtin) }, actions.onSkipScanNames,
            onEnableLookup = actions.onEnableScanLookup?.let { enable ->
                { draft -> enable(); actions.onRetryScanName(it.gtin, draft) }
            },
            onRetry = { draft -> actions.onRetryScanName(it.gtin, draft) })
    }
    SmartAssistanceDialogs(state, actions)
    ListHistoryDialogs(state, actions)
    state.review?.let { ReviewSheet(it, actions.onCloseReview, actions.onAddReview, actions.onSkipReview,
        actions.onUndoReview, actions.onMoreReview, actions.onMuteReview, actions.onAddReviewQuantity, actions.onResumeReview) }
    val typing = state.capture as? CaptureState.Typing
    var showDensity by rememberSaveable { mutableStateOf(false) }
    var previewDensity by rememberSaveable { mutableStateOf<ListDensity?>(null) }
    val density = previewDensity ?: state.personal.effectiveListDensity
    // Each list opens at its top. One shared position would open the next list as far down as the last one was.
    val listState = rememberSaveable(state.directory.selected, saver = LazyListState.Saver) { LazyListState() }
    val matching = state.captureMatches.isNotEmpty()
    // The cards go above the rows, and the list keeps the row in view when something is inserted above it.
    LaunchedEffect(listState, matching) { if (matching) listState.animateScrollToItem(0) }
    if (showDensity) {
        ListDensitySheet(
            density = density,
            onPreview = {
                if (it != density) listState.requestScrollToItem(listState.firstVisibleItemIndex)
                previewDensity = it
            },
            onAutomatic = {
                previewDensity = null
                showDensity = false
                actions.onAutomaticDensity()
            },
            onDismiss = {
                previewDensity?.let(actions.onListDensity)
                previewDensity = null
                showDensity = false
            },
        )
    }
    BackHandler(enabled = typing != null) { actions.onDraftDismiss() }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Box(Modifier.fillMaxSize()) {
        io.theficos.usuals.ui.theme.BrandBackdrop(Modifier.matchParentSize())
        // The window draws behind the system bars and the keyboard, so the list keeps clear of all three.
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
          val availableHeight = maxHeight
          val sideBySide = typing == null && maxWidth >= 600.dp && availableHeight < 500.dp
          val header: @Composable () -> Unit = {
            ListHeaderBar(
                header = state.header,
                shoppingRemaining = state.pending.size.takeIf { state.personal.mode },
                selectedStore = state.selectedStore,
                directory = state.directory,
                busy = state.busy || state.matchingBusy || state.capture != CaptureState.Idle,
                actions = actions,
                compact = typing != null || state.personal.mode,
                typing = typing != null,
                showReview = !state.personal.mode && state.reviewCandidates.isNotEmpty(),
                onOpenDensity = { showDensity = true; actions.onListDensityOpened() },
            )
            if (typing == null) {
                if (state.personal.mode) ShoppingModeBar(actions.onShoppingMode)
                if (state.stores.isNotEmpty() || state.selectedStore != null) {
                    StoreFilter(state.stores, state.selectedStore, actions.onStoreFilter)
                }
            }
          }
          val groceries: @Composable () -> Unit = {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val rowSpace = (maxWidth - 40.dp).value / LocalDensity.current.fontScale
                if (state.isEmpty && state.captureMatches.isEmpty()) {
                    if (typing == null && !state.loading) {
                        if (state.finishedTrip == null || state.selectedStore != null) {
                            if (state.selectedStore == null) EmptyInstruction() else Text(stringResource(R.string.store_empty), modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp))
                        }
                    }
                } else {
                    ItemList(state = state, actions = actions, density = density, listState = listState, rowSpace = rowSpace)
                }
            }

          }
          val controls: @Composable () -> Unit = {
            if (typing == null) ShopCompletion(state, actions)
            SnackbarHost(removalSnackbar, Modifier.fillMaxWidth().testTag("swipe_removal_snackbar"))
            if (typing == null && state.checked.isNotEmpty()) {
                Button(
                    onClick = {
                        val ids = state.checked.map { it.id }.toSet()
                        actions.onFinishRows?.invoke(state.checked, ids) ?: actions.onFinishShop(ids)
                    },
                    enabled = !state.busy && !state.matchingBusy && state.capture == CaptureState.Idle,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 48.dp)
                        .testTag("shopping_finish"),
                ) {
                    if (state.pending.isEmpty() && state.deferred.isEmpty()) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.finish_shop_count, state.checked.size))
                }
            }
            CaptureBand(capture = state.capture, speechRoute = state.speechRoute, actions = actions.copy(onMuteAutocomplete = { memory ->
                if (memory.key in state.repeatSuggestionKeys) repeatToMute = memory
                else actions.onMuteAutocomplete(memory)
            }), autocomplete = state.autocomplete)
          }
          // Reserve list space even with a stacked dock, an active store and a completed trip.
          // In landscape, checking another grocery must never require scrolling past capture.
          val listArea: @Composable (Modifier) -> Unit = { area ->
              Column(area.closesDraft(typing != null, actions.onDraftDismiss)) {
                  Column(Modifier.fillMaxWidth().heightIn(max = availableHeight * 0.39f)
                      .verticalScroll(rememberScrollState())) { header() }
                  Box(Modifier.weight(1f).fillMaxWidth()) { groceries() }
              }
          }
          if (sideBySide) {
              Row(Modifier.fillMaxSize()) {
                  listArea(Modifier.weight(0.56f).fillMaxHeight())
                  Column(Modifier.weight(0.44f).fillMaxHeight().verticalScroll(rememberScrollState()),
                      verticalArrangement = Arrangement.Bottom) { controls() }
              }
          } else {
              Column(Modifier.fillMaxSize()) {
                  listArea(Modifier.weight(1f).fillMaxWidth())
                  val dockHeight = if (typing != null) 0.77f else 0.43f
                  Column(Modifier.fillMaxWidth().heightIn(max = availableHeight * dockHeight)
                      .verticalScroll(rememberScrollState())) { controls() }
              }
          }
        }
      }
    }
}

/** While typing, a tap above the band closes the field and its keyboard instead of reaching what is under it. */
private fun Modifier.closesDraft(typing: Boolean, onClose: () -> Unit): Modifier = if (!typing) this else pointerInput(onClose) {
    awaitEachGesture {
        awaitFirstDown(pass = PointerEventPass.Initial).consume()
        onClose()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ShoppingModeBar(onStop: () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.shopping_mode), style = MaterialTheme.typography.labelLarge)
        }
        TextButton(onClick = onStop) { Text(stringResource(R.string.shopping_stop)) }
    }
}

@Composable
private fun ListHeaderBar(header: ListHeader, shoppingRemaining: Int?, selectedStore: String?, directory: ListDirectory, busy: Boolean, actions: ListActions, compact: Boolean, typing: Boolean, showReview: Boolean, onOpenDensity: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val cutLetterArtwork = LocalBackgroundStyle.current == BackgroundStyle.CUT_LETTER
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
        .clip(RoundedCornerShape(20.dp))) {
        Box {
            if (!cutLetterArtwork) ListHeaderArtwork(Modifier.matchParentSize(), compact)
            val controlsBacking = if (cutLetterArtwork) Modifier.background(colors.background) else Modifier
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()
                .then(controlsBacking)
                .heightIn(min = when { typing -> 56.dp; compact -> 72.dp; cutLetterArtwork -> 66.dp; else -> 80.dp })
                .padding(horizontal = 12.dp, vertical = if (compact) 2.dp else 6.dp)) {
                val narrow = maxWidth < 326.dp || LocalDensity.current.fontScale > 1.3f && maxWidth < 440.dp
                val count: @Composable () -> Unit = {
                    val summary = if (shoppingRemaining == null) pluralStringResource(R.plurals.list_item_count, header.itemCount, header.itemCount)
                        else stringResource(R.string.shopping_remaining, shoppingRemaining)
                    Text(if (selectedStore == null) summary else stringResource(R.string.shopping_store_summary, selectedStore, summary),
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.ambientLabelBacking().padding(end = 4.dp),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                val shortcuts: @Composable () -> Unit = {
                  Row {
                    if (showReview) IconButton(onClick = actions.onOpenReview, enabled = !busy,
                        modifier = Modifier.background(colors.surface, CircleShape).testTag("review_entry"),
                        colors = IconButtonDefaults.iconButtonColors(contentColor = colors.primary)) {
                        Icon(Icons.AutoMirrored.Outlined.PlaylistAddCheck, stringResource(R.string.review_title), Modifier.size(22.dp))
                    }
                    IconButton(onClick = actions.onOpenHistory, enabled = !busy,
                        modifier = Modifier.background(colors.surface, CircleShape),
                        colors = IconButtonDefaults.iconButtonColors(contentColor = colors.primary)) {
                        Icon(Icons.Outlined.History, stringResource(R.string.history_title), Modifier.size(22.dp))
                    }
                    Box(Modifier.background(colors.surface, CircleShape)) {
                        ListMenu(header, directory, busy, actions, onOpenDensity)
                    }
                }
                }
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            NamedListPicker(header.name, directory, busy, actions, compact)
                            if (!typing && !narrow) count()
                        }
                        if (!typing && !narrow) shortcuts()
                    }
                    if (!typing && narrow) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { count() }
                        shortcuts()
                    }
                }
            }
        }
        if (cutLetterArtwork && !compact) ListHeaderArtwork(Modifier.fillMaxWidth().height(42.dp), compact = false)
    }
}

@Composable
private fun StoreFilter(stores: List<String>, selected: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
        val label = stringResource(R.string.quiet_list_store_filter, selected ?: stringResource(R.string.store_all))
        TextButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = label }) {
            Icon(Icons.Outlined.Storefront, null, Modifier.size(20.dp))
            Text(label, Modifier.padding(horizontal = 8.dp))
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ChoiceMenuItem(stringResource(R.string.store_all), selected == null) { open = false; onSelect(null) }
            stores.forEach { store ->
                ChoiceMenuItem(store, selected != null && storeKey(store) == storeKey(selected)) { open = false; onSelect(store) }
            }
        }
    }
}

/** Secondary list actions stay available without competing with capture and grocery rows. */
@Composable
private fun ListMenu(header: ListHeader, directory: ListDirectory, busy: Boolean, actions: ListActions, onOpenDensity: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    LaunchedEffect(actions.openListDensityMenu, busy) {
        if (actions.openListDensityMenu && !busy) {
            managing = false
            open = true
            actions.onListDensityMenuOpened()
        }
    }
    // Each dialog keeps the list it was opened for: sync can change the selection while it is open.
    var coloring by remember { mutableStateOf<NamedList?>(null) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    var archiving by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var clearing by remember(directory.selected) { mutableStateOf<ClearTarget?>(null) }
    coloring?.let { list -> ListColorDialog(list, { coloring = null }) { actions.onListColor(list, it) } }
    val selected = directory.lists.firstOrNull { it.id == directory.selected }
    Box {
        IconButton(onClick = { managing = false; open = true }, enabled = !busy, colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary)) {
            Icon(Icons.Outlined.MoreVert, stringResource(R.string.list_more), Modifier.size(22.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
          if (!managing) {
            DropdownMenuItem(text = { Text(stringResource(R.string.quiet_list_import)) }, onClick = { open = false; actions.onOpenRecipe() })
            DropdownMenuItem(text = { Text(stringResource(R.string.history_title)) }, onClick = { open = false; actions.onOpenHistory() })
            DropdownMenuItem(text = { Text(stringResource(R.string.shopping_tools_menu)) }, onClick = { open = false; actions.onShoppingTools() })
            DropdownMenuItem(text = { Text(stringResource(if (actions.shoppingMode) R.string.shopping_stop else R.string.shopping_start)) }, onClick = { open = false; actions.onShoppingMode() })
            DropdownMenuItem(
                text = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.list_density))
                        if (actions.listDensityIsNew) {
                            Text(stringResource(R.string.whats_new_badge), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
                onClick = { open = false; onOpenDensity() },
            )
            HorizontalDivider()
            DropdownMenuItem(text = { Text(stringResource(R.string.list_share)) }, onClick = { open = false; actions.onShareList() })
            DropdownMenuItem(text = { Text(stringResource(R.string.share_list)) }, enabled = header.itemCount > 0, onClick = { open = false; actions.onShareText() })
            actions.onBasketOverview?.let { overview ->
                DropdownMenuItem(text = { Text(stringResource(R.string.basket_title)) }, enabled = header.itemCount > 0, onClick = { open = false; overview() })
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text(stringResource(R.string.quiet_list_manage)) }, onClick = { managing = true })
            DropdownMenuItem(text = { Text(stringResource(R.string.open_settings)) }, onClick = { open = false; actions.onOpenSettings() })
          } else {
            DropdownMenuItem(text = { Text(stringResource(R.string.quiet_list_options)) }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null) }, onClick = { managing = false })
            HorizontalDivider()
            DropdownMenuItem(text = { Text(stringResource(R.string.list_color_title)) }, onClick = { open = false; coloring = selected })
            DropdownMenuItem(text = { Text(stringResource(R.string.list_rename)) }, onClick = { open = false; renaming = selected?.id; draft = selected?.name.orEmpty() })
            DropdownMenuItem(text = { Text(stringResource(R.string.list_clear)) }, enabled = header.itemCount > 0, onClick = { open = false; clearing = header.clearTarget })
            if (!directory.unused) DropdownMenuItem(text = { Text(stringResource(R.string.list_archive)) }, onClick = { open = false; archiving = selected?.id })
            DropdownMenuItem(text = { Text(stringResource(if (selected?.editor == true) R.string.share_leave else R.string.list_delete)) }, onClick = { open = false; removing = selected?.id })
          }
        }
    }
    directory.lists.firstOrNull { it.id == renaming }?.let { list ->
        fun rename() { renaming = null; actions.onRenameList(list.id, draft.trim()) }
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text(stringResource(R.string.list_rename)) },
            text = { ListNameField(draft, { draft = it }, ::rename) },
            confirmButton = { TextButton(enabled = draft.isNotBlank(), onClick = ::rename) { Text(stringResource(R.string.list_rename)) } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.edit_cancel)) } })
    }
    directory.lists.firstOrNull { it.id == archiving }?.let { list ->
        AlertDialog(onDismissRequest = { archiving = null },
            title = { Text(stringResource(R.string.list_archive_title, list.name.ifBlank { stringResource(R.string.household_fallback_name) })) },
            text = { Text(stringResource(if (list.editor) R.string.list_archive_help_editor else R.string.list_archive_help)) },
            confirmButton = { TextButton(onClick = { archiving = null; actions.onArchiveList(list.id, true) }) { Text(stringResource(R.string.list_archive)) } },
            dismissButton = { TextButton(onClick = { archiving = null }) { Text(stringResource(R.string.edit_cancel)) } })
    }
    directory.lists.firstOrNull { it.id == removing }?.let { list -> RemoveListDialog(list, { removing = null }, actions) }
    clearing?.let { target ->
        val id = target.scope
        val name = (directory.lists.firstOrNull { it.id == id }?.name ?: header.name).orEmpty().ifBlank { stringResource(R.string.household_fallback_name) }
        AlertDialog(onDismissRequest = { clearing = null },
            title = { Text(stringResource(R.string.list_clear_title, name)) },
            text = { Text(stringResource(R.string.list_clear_help)) },
            confirmButton = { TextButton(onClick = { clearing = null; actions.onClearItems(target) }) { Text(stringResource(R.string.list_clear)) } },
            dismissButton = { TextButton(onClick = { clearing = null }) { Text(stringResource(R.string.edit_cancel)) } })
    }
}

/** Confirms deleting a list, or leaving it when someone else owns it. */
@Composable
internal fun RemoveListDialog(list: NamedList, onDismiss: () -> Unit, actions: ListActions) {
    val leaves = list.editor
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(if (leaves) R.string.share_leave_title else R.string.list_delete_title, list.name.ifBlank { stringResource(R.string.household_fallback_name) })) },
        text = { Text(stringResource(if (leaves) R.string.share_leave_help else R.string.list_delete_help)) },
        confirmButton = { TextButton(onClick = { onDismiss(); actions.onRemoveList(list.id) }) { Text(stringResource(if (leaves) R.string.share_leave else R.string.list_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.edit_cancel)) } })
}

@Composable
private fun EmptyInstruction() {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val artworkHeight = (maxHeight - 160.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale)
            .coerceIn(0.dp, 156.dp)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (artworkHeight >= 96.dp) {
                io.theficos.usuals.ui.theme.BrandCollage(Modifier.size(width = 240.dp, height = artworkHeight).padding(bottom = 16.dp))
            }
            Text(stringResource(R.string.quiet_list_empty_title), style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(stringResource(R.string.quiet_list_empty_help), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.ambientLabelBacking())
        }
    }
}

@Composable
private fun CategoryHeader(category: Category, count: Int, color: io.theficos.usuals.model.ListColor?, compactMode: Boolean) {
    val ground = MaterialTheme.colorScheme.background
    val dark = ground.luminance() < 0.5f
    val accent = categoryAccent(category, dark)
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }.padding(
        start = 24.dp, end = 28.dp, top = if (compactMode) 8.dp else 18.dp, bottom = if (compactMode) 4.dp else 10.dp,
    ),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(28.dp).background(accent.copy(alpha = 0.08f).compositeOver(ground), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center) {
            Icon(when (category) {
                Category.PRODUCE -> Icons.Outlined.Eco
                Category.DAIRY -> Icons.Outlined.Egg
                Category.BAKERY -> Icons.Outlined.BakeryDining
                Category.MEAT -> Icons.Outlined.Restaurant
                Category.FISH -> Icons.Outlined.SetMeal
                Category.FROZEN -> Icons.Outlined.AcUnit
                Category.PANTRY -> Icons.Outlined.Kitchen
                Category.DRINKS -> Icons.Outlined.LocalCafe
                Category.SNACKS -> Icons.Outlined.Cookie
                Category.HOUSEHOLD -> Icons.Outlined.CleaningServices
                Category.PERSONAL_CARE -> Icons.Outlined.Spa
                Category.OTHER -> Icons.Outlined.ShoppingBag
            }, null, modifier = Modifier.size(18.dp), tint = accent)
        }
        Text(categoryLabel(category), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(count.toString(), style = MaterialTheme.typography.labelMedium,
            color = io.theficos.usuals.ui.theme.listAccent(color, MaterialTheme.colorScheme),
            modifier = Modifier.background(io.theficos.usuals.ui.theme.listAccentFill(color, MaterialTheme.colorScheme), RoundedCornerShape(12.dp)).padding(horizontal = 9.dp, vertical = 3.dp))
    }
}

@Composable
private fun ItemList(
    state: ListUiState,
    actions: ListActions,
    density: ListDensity,
    listState: LazyListState,
    rowSpace: Float,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(ShoppingListTag),
        state = listState,
        contentPadding = PaddingValues(top = 6.dp, bottom = 18.dp),
    ) {
        if (state.captureMatches.isNotEmpty()) {
            item(key = "capture-match-header") { CaptureMatchHeader(state) }
            items(state.captureMatches, key = { "capture-match:${it.incoming.id.value}" }) { review ->
                CaptureMatchRow(review, state.matchingBusy, actions)
            }
            item(key = "capture-match-actions") { CaptureMatchActions(state, actions) }
        }
        val aisles = state.personal.portable.categoryOrder(state.selectedStore)
        state.pending.groupBy { it.category }.toSortedMap(compareBy { aisles.indexOf(it) }).forEach { (category, rows) ->
            item(key = "category:${category.name}") {
                CategoryHeader(category, rows.size,
                    state.directory.lists.firstOrNull { it.id == state.directory.selected }?.color, density == ListDensity.DENSE)
            }
            itemsIndexed(rows, key = { _, row -> "item:${row.id.value}" }) { index, row ->
                RemovableItemRow(row, state.busy, actions, density, rowSpace, RoundedCornerShape(
                    topStart = if (index == 0) 16.dp else 0.dp, topEnd = if (index == 0) 16.dp else 0.dp,
                    bottomStart = if (index == rows.lastIndex) 16.dp else 0.dp,
                    bottomEnd = if (index == rows.lastIndex) 16.dp else 0.dp), divider = index < rows.lastIndex)
            }
        }

        if (state.deferred.isNotEmpty()) {
            item(key = "deferred-heading") {
                Column(Modifier.padding(20.dp)) {
                    Text(stringResource(R.string.shopping_next_time), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.shopping_next_time_help), style = MaterialTheme.typography.bodySmall)
                }
            }
            items(state.deferred, key = { "deferred:${it.id.value}" }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.name)
                        val details = listOfNotNull(row.quantity?.let { quantityText(it) }, row.store, row.note)
                        if (details.isNotEmpty()) Text(details.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium.withFontSize(density.detailFontSize))
                    }
                    val restoreLabel = stringResource(R.string.shopping_restore_item, row.name)
                    TextButton(onClick = { actions.onRestoreDeferred(row) }, modifier = Modifier.semantics { contentDescription = restoreLabel }) { Text(stringResource(R.string.shopping_restore)) }
                }
            }
        }

        if (state.checked.isNotEmpty()) {
            item(key = "checked-divider") {
                CheckedDivider(
                    count = state.checked.size,
                    expanded = state.checkedExpanded,
                    onClick = actions.onToggleCheckedSection,
                )
            }
            if (state.checkedExpanded) {
                items(state.checked, key = { "item:${it.id.value}" }) { row ->
                    RemovableItemRow(
                        row = row,
                        busy = state.busy,
                        rowSpace = rowSpace,
                        actions = actions,
                        density = density,
                    )
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun RemovableItemRow(row: ListRow, busy: Boolean, actions: ListActions, density: ListDensity, rowSpace: Float, shape: Shape = RoundedCornerShape(16.dp), divider: Boolean = false) {
    key(row.id, row.version ?: row) {
        val current by rememberUpdatedState(actions)
        val refused by rememberUpdatedState(busy)
        fun remove() {
            val remove = current.onSwipeRemoveRow ?: current.onRemoveRow
            if (remove != null) remove(row) else current.onConfirmRemove(row.id)
        }
        val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
            when {
                value == SwipeToDismissBoxValue.Settled -> true
                refused -> false
                else -> { remove(); true }
            }
        })
        // An accepted removal takes the row out of the list. One still here after the swipe was refused.
        LaunchedEffect(dismiss.currentValue) { if (dismiss.currentValue != SwipeToDismissBoxValue.Settled) dismiss.reset() }
        SwipeToDismissBox(state = dismiss,
            modifier = Modifier.padding(horizontal = 20.dp).clip(shape), backgroundContent = {
            val fromStart = dismiss.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer)
                .padding(horizontal = 12.dp).clearAndSetSemantics {},
                contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd) {
                val ink = MaterialTheme.colorScheme.onErrorContainer
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (fromStart) Icon(Icons.Outlined.Delete, null, tint = ink)
                    Text(stringResource(R.string.item_remove), color = ink, style = MaterialTheme.typography.labelLarge)
                    if (!fromStart) Icon(Icons.Outlined.Delete, null, tint = ink)
                }
            }
        }) {
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                val complex = row.grade != null || row.fromSuggestion && row.repeatEveryDays != null ||
                    (row.quantity ?: row.quantityHint)?.let { it.amount >= 1000 || it.amount % 1.0 != 0.0 } == true
                ItemRow(row, actions, { remove() }, divider, density, stacked = rowSpace < (if (complex) 360f else 235f))
            }
        }
    }
}

/** A tap checks the row, a hold edits it, and a swipe removes it. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ItemRow(
    row: ListRow,
    actions: ListActions,
    onRemove: () -> Unit,
    divider: Boolean,
    density: ListDensity,
    stacked: Boolean,
) {
    val checkLabel = stringResource(
        if (row.checked) R.string.item_uncheck else R.string.item_check,
        row.name,
    )
    // A screen reader takes over the swipe, so the row offers the same removal by name.
    val removeLabel = stringResource(R.string.item_remove)
    val deferLabel = stringResource(R.string.shopping_next_time)
    val line = MaterialTheme.colorScheme.outlineVariant
    val typography = MaterialTheme.typography
    val itemStyle = if (actions.shoppingMode) typography.titleLarge else typography.bodyLarge
    val detailStyle = typography.labelMedium.withFontSize(density.detailFontSize)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = density.rowHeight.dp)
            .semantics {
                toggleableState = if (row.checked) ToggleableState.On else ToggleableState.Off
                customActions = listOfNotNull(
                    CustomAccessibilityAction(removeLabel) { onRemove(); true },
                    if (row.checked) null else CustomAccessibilityAction(deferLabel) { actions.onDefer(row); true },
                )
            }
            .combinedClickable(
                role = Role.Checkbox,
                onClickLabel = checkLabel,
                onLongClickLabel = stringResource(R.string.item_edit_action, row.name),
                onLongClick = { actions.onEditRow?.invoke(row) ?: actions.onEditItem(row.id) },
                onClick = { actions.onCheckedRow?.invoke(row, !row.checked) ?: actions.onCheckedChange(row.id, !row.checked) },
            )
            .drawBehind {
                if (divider) drawLine(line,
                    start = androidx.compose.ui.geometry.Offset(58.dp.toPx(), size.height),
                    end = androidx.compose.ui.geometry.Offset(size.width - 16.dp.toPx(), size.height),
                    strokeWidth = 1.dp.toPx())
            }
            .padding(horizontal = 18.dp, vertical = density.rowPadding.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(end = 14.dp).size(24.dp)
            .background(if (row.checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface, CircleShape)
            .border(if (row.checked) 0.dp else 1.5.dp, MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center) {
            if (row.checked) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.name,
                style = itemStyle.withFontSize(density.itemFontSize),
                textDecoration = if (row.checked) TextDecoration.LineThrough else TextDecoration.None,
                color = if (row.checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            row.allergens?.let { AllergenLine(it, row.checked, detailStyle) }
            row.store?.let {
                Text(it, style = typography.labelSmall.withFontSize(density.detailFontSize), color = MaterialTheme.colorScheme.secondary)
            }
            row.note?.let { note ->
                Text(
                    text = note,
                    style = typography.bodySmall.withFontSize(density.detailFontSize),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (stacked) {
                FlowRow(Modifier.fillMaxWidth()) { ItemDetails(row, actions, detailStyle) }
            }
        }
        if (!stacked) {
            Spacer(modifier = Modifier.width(12.dp))
            ItemDetails(row, actions, detailStyle)
        }
    }
}

@Composable
private fun ItemDetails(row: ListRow, actions: ListActions, detailStyle: TextStyle) {
    row.grade?.let { grade ->
        // Its own tap target, so the grade opens the facts behind it instead of checking the row.
        Box(Modifier.minimumInteractiveComponentSize()
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.product_details)) { actions.onProductInfo(row) }
            .alpha(if (row.checked) 0.5f else 1f), contentAlignment = Alignment.Center) {
            NutriScoreChip(grade)
        }
    }
    if (row.fromSuggestion && row.repeatEveryDays != null) {
        Icon(Icons.Outlined.Repeat, stringResource(R.string.repeat_added),
            tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 7.dp, end = 8.dp).size(18.dp))
    }
    if (row.quantity != null) {
        QuantityText(row.quantity, detailStyle)
    } else if (row.quantityHint != null && !row.checked && !actions.shoppingMode) {
        val hint = quantityText(row.quantityHint)
        val label = stringResource(R.string.quantity_hint_use, hint, row.name)
        TextButton(onClick = { actions.onHintRow(row) },
            modifier = Modifier.semantics { contentDescription = label }) {
            Text(hint, style = detailStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun TextStyle.withFontSize(size: Int): TextStyle =
    copy(fontSize = size.sp, lineHeight = lineHeight * (size / fontSize.value))

/** "Contains milk" under the name, in amber with an icon, so it reads as a warning without relying on colour. */
@Composable
private fun AllergenLine(match: AllergenMatch, checked: Boolean, style: TextStyle) {
    val contains = allergenList(match.contains)
    val traces = allergenList(match.mayContain)
    val text = when {
        match.mayContain.isEmpty() -> stringResource(R.string.row_allergen_contains, contains)
        match.contains.isEmpty() -> stringResource(R.string.row_allergen_may_contain, traces)
        else -> stringResource(R.string.row_allergen_both, contains, traces)
    }
    // A bought row is dimmed like its name; the warning mattered before it went in the trolley.
    val color = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else cautionColor(MaterialTheme.colorScheme.background.luminance() < 0.5f)
    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.WarningAmber, null, tint = color, modifier = Modifier.padding(end = 4.dp).size(14.dp))
        Text(text, style = style, color = color)
    }
}

@Composable
private fun QuantityText(quantity: Quantity, style: TextStyle) {
    val text = quantityText(quantity)
    Text(
        text = text,
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.background(MaterialTheme.colorScheme.background, RoundedCornerShape(6.dp))
            .padding(horizontal = 9.dp, vertical = 5.dp),
    )
}

/** What is being said right now, beside the button being held. A long sentence keeps its latest words in view. */
@Composable
private fun PartialTranscript(partial: String) {
    Text(
        text = partial,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().heightIn(max = 96.dp)
            .verticalScroll(rememberScrollState(), reverseScrolling = true).padding(vertical = 4.dp),
    )
}

/**
 * Done is done: everything in the cart collapses into one counted rule, and the
 * remaining list stays clean. Tapping opens it, for the moment when someone
 * asks whether the olives were already picked up.
 */
@Composable
private fun CheckedDivider(
    count: Int,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val label = pluralStringResource(R.plurals.list_checked_count, count, count)
    val state = stringResource(if (expanded) R.string.settings_expanded else R.string.settings_collapsed)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics { stateDescription = state }
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(
                    if (expanded) R.string.list_checked_collapse else R.string.list_checked_expand,
                ),
                onClick = onClick,
            )
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp)
            .testTag(CheckedDividerTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp).ambientLabelBacking(),
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

/** Voice, keyboard and barcode capture share a reachable bottom dock. */
@Composable
private fun CaptureBand(capture: CaptureState, speechRoute: SpeechRoute, actions: ListActions, autocomplete: List<ItemMemory>) {
    val listening = capture is CaptureState.Listening
    val typing = capture as? CaptureState.Typing
    val current by rememberUpdatedState(actions)
    val hold = Modifier.pointerInput(Unit) {
        detectTapGestures(onPress = {
            current.onCaptureStart()
            tryAwaitRelease()
            current.onCaptureEnd()
        })
    }
    Surface(color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(22.dp), modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(10.dp)) {
            val stacked = maxWidth < 308.dp || LocalDensity.current.fontScale > 1.3f
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (typing == null) Text(stringResource(when (speechRoute) {
                SpeechRoute.DEVICE -> R.string.speech_route_device
                SpeechRoute.SYSTEM -> R.string.speech_route_system
                SpeechRoute.UNAVAILABLE -> R.string.speech_route_unavailable
            }), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            (capture as? CaptureState.Listening)?.partial?.takeIf(String::isNotBlank)?.let { PartialTranscript(it) }
            if (typing != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DraftField(typing, actions, autocomplete, Modifier.weight(1f))
                    CaptureScanButton(actions.onOpenScan)
                }
            } else if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CaptureTypeButton(actions.onType, Modifier.weight(1f))
                        CaptureScanButton(actions.onOpenScan)
                    }
                    CaptureVoiceButton(listening, current.onCaptureStart, current.onCaptureEnd, current.onCaptureCancel, Modifier.fillMaxWidth(), hold)
                }
            } else Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Hold-to-speak labels run longer than add labels in every language; one that still
                // wraps must not leave its neighbour shorter.
                CaptureTypeButton(actions.onType, Modifier.weight(1f).fillMaxHeight())
                CaptureVoiceButton(listening, current.onCaptureStart, current.onCaptureEnd, current.onCaptureCancel, Modifier.weight(1.3f).fillMaxHeight(), hold)
                CaptureScanButton(actions.onOpenScan)
            }
            }
        }
    }
}

@Composable
private fun CaptureTypeButton(onType: () -> Unit, modifier: Modifier) {
    val label = stringResource(R.string.capture_type)
    Row(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
        .clickable(role = Role.Button, onClick = onType).semantics { contentDescription = label }
        .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Add, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, Modifier.weight(1f).padding(start = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CaptureVoiceButton(listening: Boolean, start: () -> Unit, stop: () -> Unit, cancel: () -> Unit, modifier: Modifier, hold: Modifier) {
    val cancelLabel = stringResource(R.string.capture_cancel_voice)
    val action = stringResource(if (listening) R.string.capture_stop_voice else R.string.capture_start_voice)
    val label = stringResource(if (listening) R.string.capture_listening else R.string.capture_hint)
    val colors = MaterialTheme.colorScheme
    val ink = if (listening) colors.onError else colors.onPrimary
    val shape = RoundedCornerShape(14.dp)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // Two rings, so one of them stands out from the button and the other from what is around it.
    val ring = if (focused) Modifier.border(2.dp, colors.onSurface, shape).border(4.dp, ink, shape) else Modifier
    Row(modifier.clip(shape).background(if (listening) colors.error else colors.primary).then(ring).then(hold)
        .onPreviewKeyEvent { event ->
            if (event.key == Key.Enter || event.key == Key.Spacebar) {
                if (event.type == KeyEventType.KeyUp) { if (listening) stop() else start() }
                true
            } else false
        }.focusable(interactionSource = interaction).clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            testTag = CaptureBandTag
            onClick(label = action) { if (listening) stop() else start(); true }
            liveRegion = LiveRegionMode.Polite
            if (listening) customActions = listOf(CustomAccessibilityAction(cancelLabel) { cancel(); true })
        }
        .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (listening) Icons.Outlined.GraphicEq else Icons.Outlined.Mic, null, tint = ink, modifier = Modifier.size(20.dp))
        Text(label,
            style = MaterialTheme.typography.labelLarge, color = ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 6.dp))
    }
}

@Composable
private fun CaptureScanButton(onScan: () -> Unit) {
    IconButton(onClick = onScan, modifier = Modifier.size(48.dp),
        colors = IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer)) {
        Icon(Icons.Outlined.QrCodeScanner, stringResource(R.string.capture_scan))
    }
}

/**
 * The keyboard fallback. Same band, same place, no dialog: a phone with no
 * recogniser is not an error condition, it is a phone that types.
 */
@Composable
private fun DraftField(
    typing: CaptureState.Typing,
    actions: ListActions,
    choices: List<ItemMemory>,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val fieldLabel = stringResource(R.string.capture_field_label)
    Column(modifier = modifier) {
        if (typing.unrecognized || typing.incomplete) Text(stringResource(if (typing.incomplete) R.string.capture_incomplete else R.string.capture_unrecognized), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (typing.microphoneRefused) AccessRefused(R.string.capture_microphone_refused)
        else if (typing.becauseSpeechIsUnavailable) {
            Text(
                text = stringResource(R.string.capture_speech_unavailable),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.weight(1f)) {
                if (typing.draft.isEmpty()) {
                    Text(
                        text = stringResource(R.string.capture_write_hint),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
                BasicTextField(
                    value = typing.draft,
                    onValueChange = actions.onDraftChange,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    // Keep the IME connected while the view model guards edits during a save.
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { actions.onDraftSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .semantics { contentDescription = fieldLabel }
                        .testTag(DraftFieldTag),
                )
            }
            TextButton(
                onClick = actions.onDraftSubmit,
                enabled = typing.draft.isNotBlank() && !typing.saving,
            ) {
                Text(
                    text = stringResource(R.string.capture_add),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        if (choices.isNotEmpty()) {
            Text(stringResource(R.string.memory_from_history), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(choices, key = { it.key }) { choice ->
                    HistoryCompletion(choice, actions)
                }
            }
        }

    }
}

@Composable
private fun HistoryCompletion(choice: ItemMemory, actions: ListActions) {
    var menuOpen by remember(choice.key) { mutableStateOf(false) }
    val addLabel = stringResource(R.string.autocomplete_add, choice.name)
    val muteLabel = stringResource(R.string.memory_mute_item, choice.name)
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { actions.onAutocomplete(choice) },
                modifier = Modifier.semantics { contentDescription = addLabel }) { Text(choice.name) }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Outlined.MoreVert, stringResource(R.string.memory_suggestion_options, choice.name))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.memory_dont_suggest)) },
                        modifier = Modifier.semantics { contentDescription = muteLabel },
                        onClick = { menuOpen = false; actions.onMuteAutocomplete(choice) })
                }
            }
        }
    }
}

@Composable
private fun noticeText(notice: ListNotice): String = when (notice) {
    is ListNotice.Hidden -> stringResource(R.string.store_filter_hides, notice.names.joinToString(", "))
    is ListNotice.PackAdded -> pluralStringResource(R.plurals.review_added, notice.count, notice.count)
    is ListNotice.Transferred -> stringResource(if (notice.moved) R.string.transfer_moved else R.string.transfer_copied,
        notice.list.ifBlank { stringResource(R.string.transfer_unnamed_list) })
}

@Composable
private fun ListHistoryDialogs(state: ListUiState, actions: ListActions) {
    state.prompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = actions.onDismissPrompt,
            title = { Text(stringResource(R.string.finish_shop_question)) },
            text = { Text(pluralStringResource(R.plurals.history_stale_question, prompt.ids.size, prompt.ids.size)) },
            confirmButton = {
                TextButton(onClick = {
                    // By id: the rows on screen may be limited to one store, and the question counts them all.
                    actions.onFinishShop(prompt.ids)
                }) { Text(stringResource(R.string.finish_shop)) }
            },
            dismissButton = {
                TextButton(onClick = actions.onDismissPrompt) { Text(stringResource(R.string.history_not_now)) }
            },
        )
    }
    if (state.historyError) {
        AlertDialog(onDismissRequest = actions.onDismissHistoryError,
            text = { Text(when (state.listProblem) {
                ListProblem.UNDO -> stringResource(R.string.undo_not_available)
                ListProblem.REMOVAL -> stringResource(R.string.removal_uncertain)
                ListProblem.PREFERENCES -> stringResource(R.string.shopping_save_failed)
                ListProblem.FAVORITES_FULL -> stringResource(R.string.shopping_favorites_full, io.theficos.usuals.ui.shopping.MAX_FAVORITES)
                ListProblem.ITEM_CHANGED -> stringResource(R.string.edit_item_changed)
                ListProblem.ITEM_GONE -> stringResource(R.string.edit_item_gone)
                ListProblem.NOTHING_FINISHED -> stringResource(R.string.finish_shop_nothing)
                null -> stringResource(R.string.history_failed)
            }) },
            confirmButton = { TextButton(onClick = actions.onDismissHistoryError) { Text(stringResource(R.string.history_dismiss)) } },
        )
    }
}
