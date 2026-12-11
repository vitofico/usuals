package io.theficos.usuals.ui.history

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.theficos.usuals.R
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal class HistoryTransfers(val export: () -> Unit, val importArchive: () -> Unit)

/** File pickers only transfer bytes; review and explicit confirmation own the import decision. */
@Composable
internal fun rememberHistoryTransfers(vm: HistoryViewModel): HistoryTransfers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportOpen by remember { mutableStateOf(false) }
    var includePhotos by remember { mutableStateOf(true) }
    var protect by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var photoCount by remember { mutableIntStateOf(0) }
    var listCount by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var destinationPhotos by rememberSaveable { mutableStateOf(true) }
    var destinationProtected by rememberSaveable { mutableStateOf(false) }
    var destinationPassword by remember { mutableStateOf<CharArray?>(null) }
    var awaitingPassword by remember { mutableStateOf<Uri?>(null) }
    var importPassword by remember { mutableStateOf("") }
    var passwordFailed by remember { mutableStateOf(false) }
    val draft by vm.pendingImport.collectAsState()
    val state by vm.state.collectAsState()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val secret = destinationPassword
        destinationPassword = null
        if (uri != null && destinationProtected && secret == null) {
            vm.fileFailed(ArchiveProtectionLost())
            return@rememberLauncherForActivityResult
        }
        if (uri != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    val staged = vm.stageExport(context.cacheDir, destinationPhotos)
                    try { requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { ArchiveFileCodec.writeFile(staged, it, secret, context.cacheDir) } }
                    finally { staged.delete() }
                }
                vm.exported()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { vm.fileFailed(failure) }
            finally { secret?.fill('\u0000'); busy = false }
        } else secret?.fill('\u0000')
    }
    fun read(uri: Uri, secret: CharArray? = null) {
        scope.launch {
            busy = true
            try {
                val text = withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { ArchiveFileCodec.read(it, secret, context.cacheDir) }
                }
                withContext(Dispatchers.IO) { vm.prepareImport(text) }
                awaitingPassword = null
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: ArchivePassphraseRequired) { awaitingPassword = uri; passwordFailed = false }
            catch (failure: ArchivePassphraseRejected) { passwordFailed = true; vm.fileFailed(failure, reading = true) }
            catch (failure: Exception) { vm.fileFailed(failure, reading = true) }
            finally { secret?.fill('\u0000'); busy = false }
        }
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) read(uri) }
    if (awaitingPassword != null) AlertDialog(onDismissRequest = { if (!busy) { awaitingPassword = null; importPassword = "" } },
        title = { Text(stringResource(R.string.archive_unlock)) },
        text = { Column { OutlinedTextField(importPassword, { importPassword = it; passwordFailed = false }, label = { Text(stringResource(R.string.archive_passphrase)) }, visualTransformation = PasswordVisualTransformation(), enabled = !busy)
            if (passwordFailed) Text(stringResource(R.string.archive_error_passphrase), color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { TextButton(onClick = { awaitingPassword?.let { read(it, importPassword.toCharArray()); importPassword = "" } }, enabled = !busy && importPassword.isNotBlank()) { Text(stringResource(R.string.archive_unlock)) } },
        dismissButton = { TextButton(onClick = { awaitingPassword = null; importPassword = "" }, enabled = !busy) { Text(stringResource(R.string.edit_cancel)) } })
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
        } },
        confirmButton = { TextButton(onClick = vm::confirmImport, enabled = !state.importing) { Text(stringResource(R.string.history_import)) } },
        dismissButton = { TextButton(onClick = vm::cancelImport, enabled = !state.importing) { Text(stringResource(R.string.edit_cancel)) } }) }
    return HistoryTransfers(export = {
        if (!busy) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    listCount = Json.parseToJsonElement(vm.exportJson(false)).jsonObject.getValue("lists").jsonArray.size
                    photoCount = vm.receiptCount()
                }
                includePhotos = true; exportOpen = true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { vm.fileFailed(failure) }
            finally { busy = false }
        }
    }, importArchive = { if (!busy) importPicker.launch(arrayOf("application/json", "application/zip", "text/plain", "application/octet-stream")) })
}
