package io.theficos.usuals

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.theficos.usuals.di.ServiceLocator
import io.theficos.usuals.di.UsualsViewModelFactories
import io.theficos.usuals.ui.history.HistoryScreen
import io.theficos.usuals.ui.history.HistoryViewModel
import io.theficos.usuals.ui.list.ListScreen
import io.theficos.usuals.ui.list.ListViewModel
import io.theficos.usuals.ui.scan.BarcodeCamera
import io.theficos.usuals.ui.scan.LocalBarcodeCamera
import io.theficos.usuals.ui.scan.ScanScreen
import io.theficos.usuals.ui.scan.ScanNameSheet
import io.theficos.usuals.ui.scan.rememberBarcodeCamera
import io.theficos.usuals.ui.settings.SettingsScreen
import io.theficos.usuals.ui.settings.SettingsViewModel
import io.theficos.usuals.ui.settings.WhatsNewScreen
import io.theficos.usuals.ui.settings.LATEST_UPDATE
import io.theficos.usuals.ui.theme.AppPalette
import io.theficos.usuals.ui.theme.BackgroundStyle

/**
 * Three screens, and the list is the one the app is for. Route names are plain
 * strings because they are also what a share target or a notification would
 * have to name, and a string is the thing that survives that.
 */
object Routes {
    const val LIST = "list"
    const val SETTINGS = "settings"
    const val ADVANCED = "advanced-settings"
    const val WHATS_NEW = "whats-new"
    const val SCAN = "scan"
    const val HISTORY = "history"
    const val ACCOUNT = "account"

    /**
     * Every destination the graph is supposed to contain.
     *
     * It exists so a test can compare this list against the graph the [NavHost]
     * actually built. That is a narrow assertion and it is worth having: the
     * app once shipped with two routes present in the graph but bound to
     * nothing, so their buttons navigated to a destination that popped itself
     * before drawing a frame, while every unit test stayed green.
     */
    val ALL: List<String> = listOf(LIST, SETTINGS, SCAN, HISTORY, ACCOUNT, ADVANCED, WHATS_NEW)
}

/** A second tap on the same button finds the screen already on top. */
private fun NavHostController.open(route: String) = navigate(route) { launchSingleTop = true }

/** A screen stays touchable while it animates away, so only the one on top may go back. */
private fun NavHostController.close(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id) popBackStack()
}

/**
 * The navigation graph.
 *
 * The list view model is hoisted to the graph rather than scoped to the list
 * entry, on purpose: the scanner needs to hand a barcode back to the list. One
 * list, one view model, for as long as the activity lives.
 *
 * Settings view models are scoped to their destination, including the scanner's
 * lookup control. Each loads the same persisted opt-in and is cleared on exit.
 *
 * Each factory is a parameter so a test can supply its own, and each one
 * defaults to the real wiring rather than to nothing. That default is the
 * point: a screen whose factory can be omitted is a screen that ships as a
 * route which pops itself.
 *
 * @param barcodeCamera what the scan screen gets when it asks for a preview.
 *   It is a parameter for the same reason the factories are, and it defaults to
 *   the phone's own camera. Passed as a [BarcodeCamera] rather than built here
 *   so that CameraX stays inside `ui/scan/`: this file knows there is a camera
 *   and not what it is made of.
 */
@Composable
fun UsualsApp(
    navController: NavHostController = rememberNavController(),
    listViewModel: ListViewModel = viewModel(factory = UsualsViewModelFactories.list),
    settingsViewModelFactory: () -> ViewModelProvider.Factory = UsualsViewModelFactories::settings,
    barcodeCamera: BarcodeCamera = rememberBarcodeCamera(),
    historyViewModelFactory: () -> ViewModelProvider.Factory = UsualsViewModelFactories::history,
    accountViewModelFactory: () -> ViewModelProvider.Factory = UsualsViewModelFactories::account,
    shareViewModelFactory: (String) -> ViewModelProvider.Factory = UsualsViewModelFactories::share,
    sharedText: String? = null,
    openListRequest: Int = 0,
    sharedFile: String? = null,
    requestTyping: Boolean = false,
    onSharedTextConsumed: () -> Unit = {},
    palette: AppPalette = AppPalette.AUBERGINE,
    onPaletteChange: (AppPalette) -> Unit = {},
    rowFacts: io.theficos.usuals.ui.product.RowFactsStore? = null,
    showTutorial: Boolean = false,
    onTutorialFinished: () -> Unit = {},
    backgroundStyle: BackgroundStyle = BackgroundStyle.ARTWORK,
    onBackgroundStyleChange: (BackgroundStyle) -> Unit = {},
) {
    var tutorialRequested by rememberSaveable { mutableStateOf(false) }
    // A completed tour can remain in the restored registry. Give each requested tour fresh state.
    var tutorialSession by rememberSaveable { mutableIntStateOf(0) }
    val openWallet = io.theficos.usuals.ui.shopping.rememberWalletLauncher(ServiceLocator.wallet)
    var receiptScope by rememberSaveable { mutableStateOf<String?>(null) }
    var receiptTrip by rememberSaveable { mutableStateOf<String?>(null) }
    var sharing by rememberSaveable { mutableStateOf<String?>(null) }
    var openListDensityMenu by rememberSaveable { mutableStateOf(false) }
    // A camera refusal, remembered above the scan destination. Design section
    // 12 says to fall back to typed entry and not to re-prompt, and the scan
    // screen cannot keep that promise on its own: pressing back pops its entry
    // and takes its state with it, so the next visit would re-read
    // checkSelfPermission, which cannot tell "refused" from "never asked", and
    // offer the camera again. Held here it lasts as long as the graph does,
    // which is the same span the microphone refusal already gets.
    var cameraRefused by rememberSaveable { mutableStateOf(false) }

    // Connect and sign-in-return links open the account screen; any other shared text is for the list.
    val accountLink = sharedText?.takeIf { it.startsWith("usuals:") || io.theficos.usuals.ui.account.ConnectScan.read(it) is io.theficos.usuals.ui.account.ConnectScan.Offer }
    LaunchedEffect(openListRequest) {
        if (openListRequest > 0 && accountLink == null) navController.navigate(Routes.LIST) {
            popUpTo(Routes.LIST) { inclusive = false }
            launchSingleTop = true
        }
    }
    LaunchedEffect(accountLink) {
        if (accountLink != null) navController.open(Routes.ACCOUNT)
    }
    val touring = showTutorial || tutorialRequested
    // The tour is drawn over the graph in the same window, so the screen underneath leaves the accessibility tree.
    NavHost(navController = navController, startDestination = Routes.LIST,
        modifier = if (touring) Modifier.clearAndSetSemantics {} else Modifier) {

        composable(Routes.LIST) {
            val settings = ServiceLocator.settingsStore
            val listDensityDiscovered by settings.listDensityDiscovered.collectAsStateWithLifecycle()
            ListScreen(
                vm = listViewModel,
                onOpenScan = { navController.open(Routes.SCAN) },
                onOpenSettings = { navController.open(Routes.SETTINGS) },
                onOpenHistory = { navController.open(Routes.HISTORY) },
                onOpenSavedShop = { trip ->
                    navController.open(Routes.HISTORY)
                    navController.currentBackStackEntry?.savedStateHandle?.set("initialTrip", trip)
                },
                onOpenReceipt = { trip -> receiptScope = listViewModel.state.value.directory.selected; receiptTrip = trip; navController.open(Routes.HISTORY) },
                onOpenWallet = { openWallet(false) },
                onChooseWallet = { openWallet(true) },
                onOpenSharing = { sharing = listViewModel.state.value.directory.selected },
                onOpenAccount = { navController.open(Routes.ACCOUNT) },
                sharedText = sharedText?.takeIf { accountLink == null },
                sharedFile = sharedFile,
                requestTyping = requestTyping,
                onEnableScanLookup = { settings.setScanLookupEnabled(true) },
                onSharedTextConsumed = onSharedTextConsumed,
                openListDensityMenu = openListDensityMenu,
                onListDensityMenuOpened = { openListDensityMenu = false },
                listDensityIsNew = !listDensityDiscovered,
                onListDensityDiscovered = settings::markListDensityDiscovered,
            )
        }

        composable(Routes.SETTINGS) { entry ->
            val factory = remember(settingsViewModelFactory) { settingsViewModelFactory() }
            val vm: SettingsViewModel = viewModel(factory = factory)
            val seen by ServiceLocator.settingsStore.whatsNewSeen.collectAsStateWithLifecycle()
            SettingsScreen(vm = vm, speechPreferences = ServiceLocator.speechPreferences, onBack = { navController.close(entry) },
                onOpenTutorial = { tutorialSession++; tutorialRequested = true },
                onOpenAccount = { navController.open(Routes.ACCOUNT) },
                onOpenAdvanced = { navController.open(Routes.ADVANCED) },
                onOpenWhatsNew = { navController.open(Routes.WHATS_NEW) },
                whatsNewUnread = seen != LATEST_UPDATE,
                palette = palette, onPaletteChange = onPaletteChange, rowFacts = rowFacts,
                backgroundStyle = backgroundStyle, onBackgroundStyleChange = onBackgroundStyleChange,
                notifications = ServiceLocator.sharedNotifications, reminders = ServiceLocator.reminders)
        }

        composable(Routes.WHATS_NEW) { entry ->
            LaunchedEffect(Unit) { ServiceLocator.settingsStore.markWhatsNewSeen(LATEST_UPDATE) }
            WhatsNewScreen(
                onBack = { navController.close(entry) },
                onFindListDensity = {
                    openListDensityMenu = true
                    navController.popBackStack(Routes.LIST, inclusive = false)
                },
            )
        }

        composable(Routes.ADVANCED) { entry ->
            val factory = remember(settingsViewModelFactory) { settingsViewModelFactory() }
            val vm: SettingsViewModel = viewModel(factory = factory)
            SettingsScreen(vm = vm, onBack = { navController.close(entry) }, advanced = true)
        }
        composable(Routes.ACCOUNT) { entry ->
            val factory = remember(accountViewModelFactory) { accountViewModelFactory() }
            val vm: io.theficos.usuals.ui.account.AccountViewModel = viewModel(factory = factory)
            io.theficos.usuals.ui.account.AccountScreen(vm, { navController.close(entry) }, onExport = { navController.open(Routes.HISTORY) }, link = accountLink, onLinkConsumed = onSharedTextConsumed)
        }
        composable(Routes.HISTORY) { entry ->
            val factory = remember(historyViewModelFactory) { historyViewModelFactory() }
            val vm: HistoryViewModel = viewModel(factory = factory)
            val historyState by vm.state.collectAsState()
            LaunchedEffect(receiptTrip, historyState.scope, historyState.history.trips) {
                if (historyState.scope.isNotBlank()) receiptTrip?.let { id ->
                    if (historyState.scope == receiptScope) vm.openReceipt(id)
                    receiptTrip = null
                }
            }
            HistoryScreen(vm = vm, initialTrip = entry.savedStateHandle.get<String>("initialTrip"), onBack = { navController.close(entry) })
        }

        composable(Routes.SCAN) { entry ->
            val factory = remember(settingsViewModelFactory) { settingsViewModelFactory() }
            val settings: SettingsViewModel = viewModel(factory = factory)
            LaunchedEffect(settings) { settings.loadIfNeeded() }
            val lookupState by settings.state.collectAsStateWithLifecycle()
            val listState by listViewModel.state.collectAsStateWithLifecycle()
            // Provided here rather than around the whole graph, so the camera
            // is only ever in the composition of the one screen that shows it.
            // A composition local held over the list would keep a camera object
            // alive behind every screen for the sake of one.
            CompositionLocalProvider(LocalBarcodeCamera provides barcodeCamera) {
                ScanScreen(
                    onScanned = { gtin ->
                        listViewModel.onScanned(gtin)
                    },
                    onBack = { navController.close(entry) },
                    cameraRefused = cameraRefused,
                    onCameraRefused = { cameraRefused = true },
                    lookupEnabled = lookupState.settings.scanLookupEnabled,
                    lookupReady = lookupState.loaded,
                    onLookupChanged = settings::setScanLookup,
                    pendingCodes = listState.scanPending.mapTo(mutableSetOf()) { it.value },
                    lastScan = listState.lastScan,
                )
            }
            listState.scanNames.firstOrNull()?.let { offer ->
                ScanNameSheet(
                    offer, listState.scanNames.size, listState.busy,
                    { name, quantity -> listViewModel.onConfirmScanName(offer.gtin, name, quantity) },
                    { listViewModel.onSkipScanName(offer.gtin) }, listViewModel::onSkipScanNames,
                    onEnableLookup = if (lookupState.loaded) ({ draft ->
                        settings.setScanLookup(true)
                        listViewModel.onRetryScanName(offer.gtin, draft)
                    }) else null,
                    onRetry = { draft -> listViewModel.onRetryScanName(offer.gtin, draft) },
                )
            }
        }
    }
    sharing?.let { list ->
        val vm: io.theficos.usuals.ui.share.ShareViewModel = viewModel(key = "share-$list", factory = remember(list) { shareViewModelFactory(list) })
        io.theficos.usuals.ui.share.ShareSheet(vm, onDismiss = { sharing = null }, onOpenAccount = { navController.open(Routes.ACCOUNT) })
    }
    if (touring) key(tutorialSession) {
        io.theficos.usuals.ui.tutorial.TutorialScreen(
            onFinish = { account ->
                tutorialRequested = false
                onTutorialFinished()
                navController.navigate(if (account) Routes.ACCOUNT else Routes.LIST) {
                    if (!account) popUpTo(Routes.LIST) { inclusive = false }
                    launchSingleTop = true
                }
            },
        )
    }
}
