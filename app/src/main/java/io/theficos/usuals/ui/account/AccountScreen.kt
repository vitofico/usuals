package io.theficos.usuals.ui.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.theficos.usuals.R
import io.theficos.usuals.sync.Pairing
import io.theficos.usuals.ui.components.SectionCard
import io.theficos.usuals.ui.components.SwitchRow
import io.theficos.usuals.ui.components.DisclosureSection
import io.theficos.usuals.ui.components.rememberLinkOpener
import io.theficos.usuals.ui.components.announced
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay

/** The browser's "Return to Usuals" link: it only brings the person back, the sign-in poll does the rest. */
internal const val RETURNED_FROM_SIGN_IN = "usuals://connected"

/** Settings > Account: connect this phone to a server account, or see and leave the one it uses. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(vm: AccountViewModel, onBack: () -> Unit, link: String? = null, onLinkConsumed: () -> Unit = {}, onExport: () -> Unit = {}) {
    val state by vm.state.collectAsState()
    var scanning by remember { mutableStateOf(false) }
    LaunchedEffect(vm) { vm.load() }
    LaunchedEffect(link) {
        if (link == null) return@LaunchedEffect
        if (!link.startsWith(RETURNED_FROM_SIGN_IN)) vm.scanned(link)
        onLinkConsumed()
    }
    val pending = state.connecting
    LaunchedEffect(pending?.ticket?.id) {
        if (pending == null) return@LaunchedEffect
        // Runs until the sign-in completes, is cancelled or expires: each of them clears the pending one.
        while (true) {
            delay(if (pending.offered) 1000 else 2500)
            vm.check()
        }
    }
    // An edge-to-edge window no longer resizes for the keyboard, so the content pads for it.
    Scaffold(containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = WindowInsets.safeDrawing, topBar = {
        TopAppBar(title = { Text(stringResource(R.string.account_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.settings_back)) }
        })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.problem?.let { Text(accountProblem(it), Modifier.announced(), color = MaterialTheme.colorScheme.error) }
            if (state.done && state.connection != null) Text(stringResource(R.string.account_connected), Modifier.announced(), color = MaterialTheme.colorScheme.primary)
            val saved = state.connection
            val offer = state.offer
            when {
                state.uploadReview != null -> UploadReview(state, vm, onExport)
                saved != null -> SignedIn(state, vm, onSignOut = vm::prepareSignOut)
                pending != null -> Connecting(state, vm)
                offer != null -> SectionCard {
                    Text(stringResource(R.string.account_offer_title, offer.origin), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.account_offer_help))
                    Button(enabled = !state.busy, onClick = vm::connectOffer, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.account_connect)) }
                    TextButton(enabled = !state.busy, onClick = vm::dismissOffer) { Text(stringResource(R.string.account_not_now)) }
                }
                else -> AccountSignIn(state, vm::field, vm::signInInBrowser, onScan = { scanning = true }, onSignOut = vm::prepareSignOut)
            }
            if (state.failedChanges.isNotEmpty()) FailedChanges(state, vm)
            Spacer(Modifier.height(32.dp))
        }
    }
    if (scanning) QrCameraDialog(onDismiss = { scanning = false }) { code -> scanning = false; vm.scanned(code) }
    val unsent = state.unsent
    if (state.signOutReview || unsent != null) AlertDialog(onDismissRequest = vm::keepSignedIn,
        title = { Text(stringResource(R.string.account_sign_out_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (unsent != null) pluralStringResource(R.plurals.account_unsent, unsent, unsent) else stringResource(R.string.account_sign_out_help))
            if (state.receiptPhotos > 0) {
                Text(pluralStringResource(R.plurals.account_receipts_removed, state.receiptPhotos, state.receiptPhotos))
                TextButton(onClick = { vm.keepSignedIn(); onExport() }) { Text(stringResource(R.string.account_export_history)) }
            }
        } },
        confirmButton = { TextButton(enabled = !state.busy, onClick = { vm.signOut(force = unsent != null) }) {
            Text(stringResource(if (unsent != null) R.string.account_sign_out_anyway else R.string.account_sign_out))
        } },
        dismissButton = { TextButton(onClick = vm::keepSignedIn) { Text(stringResource(R.string.edit_cancel)) } })
}

@Composable
internal fun AccountSignIn(state: AccountState, onOriginChange: (String) -> Unit, onSignIn: () -> Unit, onScan: () -> Unit, onSignOut: () -> Unit) {
    var browserExpanded by rememberSaveable { mutableStateOf(state.origin.isNotBlank()) }
    LaunchedEffect(state.origin, state.problem) {
        if (state.origin.isNotBlank()) browserExpanded = true
    }
    if (state.expired) SectionCard {
        Text(stringResource(R.string.account_expired_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.account_expired_help))
        TextButton(enabled = !state.busy, onClick = onSignOut) { Text(stringResource(R.string.account_sign_out)) }
    } else Text(stringResource(R.string.account_intro), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SectionCard {
        Text(stringResource(R.string.account_scan_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.account_scan_help))
        Button(enabled = !state.busy, onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.account_scan)) }
    }
    DisclosureSection(stringResource(R.string.quiet_account_browser), browserExpanded, { browserExpanded = it }) {
        Text(stringResource(R.string.account_browser_help))
        val ready = !state.busy && state.origin.isNotBlank()
        OutlinedTextField(state.origin, onOriginChange, enabled = !state.busy, label = { Text(stringResource(R.string.account_server)) },
            placeholder = { Text("https://usuals.example.org") }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (ready) { defaultKeyboardAction(ImeAction.Done); onSignIn() } }), modifier = Modifier.fillMaxWidth())
        OutlinedButton(enabled = ready, onClick = onSignIn, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.connection_signin))
        }
    }
    Text(stringResource(R.string.account_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A scanned offer completes at once; the browser sign-in shows the code to compare while it waits. */
@Composable
private fun Connecting(state: AccountState, vm: AccountViewModel) {
    val openLink = rememberLinkOpener()
    val pending = state.connecting ?: return
    SectionCard {
        Text(pending.origin, style = MaterialTheme.typography.bodySmall)
        if (pending.offered) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp))
            Text(stringResource(R.string.account_connecting))
        } else {
            Text(stringResource(R.string.connection_compare))
            Text(Pairing.connectionCode(pending.fingerprint).chunked(3).joinToString(" "), style = MaterialTheme.typography.headlineMedium)
            Button(onClick = { openLink(pending.browserUrl) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.connection_signin))
            }
            Text(stringResource(R.string.connection_waiting))
        }
        TextButton(onClick = vm::cancel) { Text(stringResource(R.string.edit_cancel)) }
    }
}

/** The signed-in account, its server's optional AI, and signing out. */
@Composable
private fun SignedIn(state: AccountState, vm: AccountViewModel, onSignOut: () -> Unit) {
    val openLink = rememberLinkOpener()
    val saved = state.connection ?: return
    var showDetails by remember { mutableStateOf(false) }
    LaunchedEffect(saved.token) { vm.loadAi() }
    SectionCard {
        Text(state.name?.let { stringResource(R.string.account_signed_in_as, it) } ?: stringResource(R.string.account_signed_in), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        saved.account?.takeIf { it.id == saved.userId }?.login?.takeIf { it != state.name }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }
        Text(saved.info.name, style = MaterialTheme.typography.bodyMedium)
        Text(saved.origin, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { openLink(saved.origin) }) { Text(stringResource(R.string.settings_server_account)) }
        OutlinedButton(enabled = !state.busy, onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.account_sign_out)) }
    }
    if (saved.aiEnabled || saved.info.ai || state.ai?.profiles?.isNotEmpty() == true) SectionCard {
        val selected = state.ai?.let { settings -> settings.profiles.firstOrNull { it.id == settings.selected } }
        SwitchRow(stringResource(R.string.settings_ai), saved.aiEnabled, vm::enableAi, enabled = saved.aiEnabled || (!state.busy && state.ai?.revision != null))
        Text(stringResource(R.string.settings_ai_help), style = MaterialTheme.typography.bodySmall)
        selected?.let {
            Text(it.label, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { showDetails = !showDetails }) { Text(stringResource(R.string.settings_ai_details)) }
            if (showDetails) {
                Text(it.model, style = MaterialTheme.typography.bodySmall)
                if (it.imageModel != it.model) Text(it.imageModel, style = MaterialTheme.typography.bodySmall)
                Text(it.baseUrl, style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(if (it.isLocal) R.string.connection_local else R.string.connection_external), style = MaterialTheme.typography.bodySmall)
        }
        if (saved.aiEnabled && state.ai?.revision != null && saved.aiRevision != state.ai.revision) {
            Text(stringResource(R.string.settings_ai_changed), color = MaterialTheme.colorScheme.error)
            TextButton(enabled = !state.busy, onClick = { vm.enableAi(true) }) { Text(stringResource(R.string.settings_ai_update)) }
        }
        Text(stringResource(R.string.connection_privacy), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun accountProblem(problem: AccountProblem) = stringResource(when (problem) {
    AccountProblem.NOT_USUALS -> R.string.account_problem_not_usuals
    AccountProblem.ADDRESS -> R.string.account_problem_address
    AccountProblem.OUTDATED -> R.string.account_problem_outdated
    AccountProblem.ALREADY -> R.string.account_problem_already
    AccountProblem.OFFLINE -> R.string.account_problem_offline
    AccountProblem.EXPIRED_CODE -> R.string.account_problem_expired_code
    AccountProblem.UPGRADE -> R.string.account_problem_upgrade
    AccountProblem.REFUSED -> R.string.account_problem_refused
})

@Composable
private fun UploadReview(state: AccountState, vm: AccountViewModel, onExport: () -> Unit) {
    val review = state.uploadReview ?: return
    val account = state.connection ?: return
    SectionCard {
        Text(stringResource(R.string.account_upload_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.account_upload_destination, account.account?.label ?: account.userId, account.origin))
        Text(pluralStringResource(R.plurals.account_upload_lists, review.lists, review.lists))
        Text(pluralStringResource(R.plurals.account_upload_archived, review.archived, review.archived))
        Text(stringResource(R.string.account_upload_help))
        Button(enabled = !state.busy, onClick = vm::approveUpload, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.account_upload_approve)) }
        TextButton(enabled = !state.busy, onClick = onExport) { Text(stringResource(R.string.account_export_history)) }
        TextButton(enabled = !state.busy, onClick = vm::cancelUpload) { Text(stringResource(R.string.settings_back)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FailedChanges(state: AccountState, vm: AccountViewModel) {
    var editing by remember { mutableStateOf<FailedChange?>(null) }
    var name by remember { mutableStateOf("") }
    var discarding by remember { mutableStateOf<FailedChange?>(null) }
    @Composable fun label(change: FailedChange) = change.listName + ": " + change.name.ifBlank { stringResource(R.string.account_failed_generic) }
    SectionCard {
        Text(stringResource(R.string.account_failed_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.account_failed_help))
        state.failedChanges.forEach { change ->
            Text(label(change), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (change.editable) TextButton(enabled = !state.busy, onClick = { name = change.name; editing = change }) { Text(stringResource(R.string.account_failed_edit)) }
                TextButton(enabled = !state.busy, onClick = { vm.retryChange(change) }) { Text(stringResource(R.string.account_failed_retry)) }
                TextButton(enabled = !state.busy, onClick = { discarding = change }) { Text(stringResource(R.string.account_failed_discard), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    discarding?.let { change -> AlertDialog(onDismissRequest = { discarding = null },
        title = { Text(stringResource(R.string.account_failed_discard)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label(change))
            Text(stringResource(R.string.account_failed_discard_help))
        } },
        confirmButton = { TextButton(enabled = !state.busy, onClick = { discarding = null; vm.discardChange(change) }, modifier = Modifier.testTag("discard_confirm")) {
            Text(stringResource(R.string.account_failed_discard), color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { discarding = null }) { Text(stringResource(R.string.edit_cancel)) } }) }
    editing?.let { change -> AlertDialog(onDismissRequest = { editing = null },
        title = { Text(stringResource(R.string.account_failed_edit)) },
        text = { OutlinedTextField(name, { name = it.take(500) }, label = { Text(stringResource(R.string.account_failed_name)) }) },
        confirmButton = { TextButton(enabled = name.isNotBlank() && !state.busy, onClick = { editing = null; vm.retryChange(change, name) }) { Text(stringResource(R.string.account_failed_retry)) } },
        dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.edit_cancel)) } }) }
}
