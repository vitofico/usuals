package io.theficos.usuals.ui.history

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.theficos.usuals.R
import io.theficos.usuals.ui.components.opens
import kotlinx.coroutines.*

internal class HistoryTransfers(val export: () -> Unit, val importArchive: () -> Unit)

/** File pickers only name a document; the view model moves its bytes, and review and explicit confirmation own the import decision. */
@Composable
internal fun rememberHistoryTransfers(vm: HistoryViewModel): HistoryTransfers {
    val scope = rememberCoroutineScope()
    var exportOpen by remember { mutableStateOf(false) }
    var includePhotos by remember { mutableStateOf(true) }
    var protect by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var photoCount by remember { mutableIntStateOf(0) }
    var listCount by remember { mutableIntStateOf(0) }
    var counting by remember { mutableStateOf(false) }
    val transferring by vm.transferring.collectAsState()
    val busy = counting || transferring
    var destinationPhotos by rememberSaveable { mutableStateOf(true) }
    var destinationProtected by rememberSaveable { mutableStateOf(false) }
    var destinationPassword by remember { mutableStateOf<CharArray?>(null) }
    val locked by vm.lockedArchive.collectAsState()
    var importPassword by remember { mutableStateOf("") }
    val draft by vm.pendingImport.collectAsState()
    val state by vm.state.collectAsState()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val secret = destinationPassword
        destinationPassword = null
        if (uri != null && destinationProtected && secret == null) {
            vm.fileFailed(ArchiveProtectionLost())
            return@rememberLauncherForActivityResult
        }
        if (uri != null) vm.exportArchive(uri.toString(), destinationPhotos, secret) else secret?.fill('\u0000')
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.readArchive(uri.toString()) }
    locked?.let { archive -> AlertDialog(onDismissRequest = { if (!busy) { vm.forgetLockedArchive(); importPassword = "" } },
        title = { Text(stringResource(R.string.archive_unlock)) },
        text = { Column { OutlinedTextField(importPassword, { importPassword = it }, label = { Text(stringResource(R.string.archive_passphrase)) }, visualTransformation = PasswordVisualTransformation(), enabled = !busy)
            // Submitting empties the field, so typing again hides the last answer.
            if (archive.rejected && importPassword.isEmpty()) Text(stringResource(R.string.archive_error_passphrase), color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { TextButton(onClick = { vm.readArchive(archive.uri, importPassword.toCharArray()); importPassword = "" }, enabled = !busy && importPassword.isNotBlank()) { Text(stringResource(R.string.archive_unlock)) } },
        dismissButton = { TextButton(onClick = { vm.forgetLockedArchive(); importPassword = "" }, enabled = !busy) { Text(stringResource(R.string.edit_cancel)) } }) }
    if (exportOpen) AlertDialog(onDismissRequest = { if (!busy) { exportOpen = false; password = "" } },
        title = { Text(stringResource(R.string.history_export)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.archive_export_summary, pluralStringResource(R.plurals.archive_count_lists, listCount, listCount), pluralStringResource(R.plurals.archive_count_photos, photoCount, photoCount)))
            Text(stringResource(R.string.archive_sensitive))
            Row { Checkbox(includePhotos, { includePhotos = it }); Text(stringResource(R.string.archive_include_photos)) }
            if (!includePhotos) Text(pluralStringResource(R.plurals.archive_omitted_photos, photoCount, photoCount))
            Row { Checkbox(protect, { protect = it }); Text(stringResource(R.string.archive_protect)) }
            if (protect) {
                OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.archive_passphrase)) }, visualTransformation = PasswordVisualTransformation())
                Text(stringResource(R.string.archive_passphrase_help))
            }
        } },
        confirmButton = { TextButton(onClick = {
            destinationPhotos = includePhotos
            destinationProtected = protect
            destinationPassword = if (protect) password.toCharArray() else null
            password = ""; exportOpen = false
            try { export.launch("usuals-${vm.today()}.${if (protect) "zip" else "json"}") }
            catch (failure: Exception) { destinationPassword?.fill('\u0000'); destinationPassword = null; vm.fileFailed(failure) }
        }, enabled = !busy && (!protect || password.length >= 8)) { Text(stringResource(R.string.history_export)) } },
        dismissButton = { TextButton(onClick = { exportOpen = false; password = "" }) { Text(stringResource(R.string.edit_cancel)) } })
    draft?.let { pending -> AlertDialog(onDismissRequest = vm::cancelImport,
        title = { Text(stringResource(R.string.archive_restore_preview)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            pending.preview.lists.forEach { list ->
                Text(stringResource(if (list.copy && !list.existing) R.string.archive_copy_list else R.string.archive_merge_list, list.name))
                if (list.existing) Text(stringResource(R.string.archive_existing_destination, list.destinationName))
                Text(stringResource(R.string.archive_list_counts, pluralStringResource(R.plurals.archive_count_rows, list.items, list.items), pluralStringResource(R.plurals.archive_count_shops, list.shops, list.shops), pluralStringResource(R.plurals.archive_count_purchases, list.purchases, list.purchases), pluralStringResource(R.plurals.archive_count_unchanged, list.skipped, list.skipped)))
            }
            Text(pluralStringResource(R.plurals.archive_photo_count, pending.preview.receipts, pending.preview.receipts))
            if (pending.preview.agedOut > 0) Text(pluralStringResource(R.plurals.archive_retention_warning, pending.preview.agedOut, pending.preview.agedOut))
            Text(stringResource(R.string.archive_restore_help))
            state.notice?.takeIf { it.isProblem }?.let { Text(historyNotice(it, state.added), color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(onClick = vm::confirmImport, enabled = !state.importing) { Text(stringResource(R.string.history_import)) } },
        dismissButton = { TextButton(onClick = vm::cancelImport, enabled = !state.importing) { Text(stringResource(R.string.edit_cancel)) } }) }
    return HistoryTransfers(export = {
        if (!busy) scope.launch {
            counting = true
            try {
                withContext(Dispatchers.IO) {
                    val summary = vm.exportSummary()
                    listCount = summary.lists
                    photoCount = summary.photos
                }
                includePhotos = true; exportOpen = true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { vm.fileFailed(failure) }
            finally { counting = false }
        }
    }, importArchive = {
        if (!busy && !opens { importPicker.launch(arrayOf("application/json", "application/zip", "text/plain", "application/octet-stream")) })
            vm.fileFailed(java.io.IOException(), reading = true)
    })
}
