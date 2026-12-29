@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package io.theficos.usuals.ui.history

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.theficos.usuals.R
import io.theficos.usuals.ui.components.CameraRefused
import io.theficos.usuals.ui.components.announced
import io.theficos.usuals.ui.components.rememberCameraAllowed
import kotlinx.coroutines.launch

@Composable
fun ReceiptSheet(editor: ReceiptEditor) {
    val draft by editor.state.collectAsState()
    val current = draft ?: return
    val coroutines = rememberCoroutineScope()
    val previewBitmap by rememberReceiptBitmap(current.image)
    var removing by remember(current.id) { mutableStateOf(false) }
    var correctingLine by remember(current.id) { mutableStateOf<Int?>(null) }
    var viewingPhoto by remember(current.id) { mutableStateOf(false) }
    var capture by rememberSaveable(current.id) { mutableStateOf<String?>(null) }
    var photoRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var exportRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraAllowed by rememberCameraAllowed()
    var cameraRefused by rememberSaveable { mutableStateOf(false) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        capture?.let { uri -> if (success && draft?.id == photoRequest) editor.photo(uri) else editor.releaseCamera(uri) }
        capture = null
        photoRequest = null
    }
    fun takePhoto() {
        editor.cameraUri()?.let { uri ->
            capture = uri
            photoRequest = current.id
            try { camera.launch(Uri.parse(uri)) } catch (_: Exception) { editor.releaseCamera(uri); capture = null; editor.failed() }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraAllowed = granted
        if (granted && draft?.id == photoRequest) takePhoto()
        else if (!granted) cameraRefused = true
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && draft?.id == photoRequest) editor.photo(uri.toString())
        photoRequest = null
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        if (uri != null) editor.export(exportRequest, uri.toString())
        exportRequest = null
    }
    correctingLine?.let { index ->
        val lines = current.text?.lines().orEmpty()
        if (index in lines.indices) previewBitmap?.let { bitmap ->
            val remaining = 30_000 - (current.text.orEmpty().length - lines[index].length)
            ReceiptLineCorrection(bitmap, current.image, lines[index], remaining, { correctingLine = null }) { value ->
                editor.text(lines.mapIndexed { i, line -> if (i == index) value else line }.joinToString("\n"))
                correctingLine = null
            }
        }
    }
    if (removing) AlertDialog(onDismissRequest = { removing = false },
        title = { Text(stringResource(R.string.receipt_remove)) },
        text = { Text(stringResource(R.string.receipt_remove_confirm, current.date)) },
        confirmButton = { TextButton(onClick = { removing = false; editor.remove() }) { Text(stringResource(R.string.receipt_remove)) } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.edit_cancel)) } })
    val saving by rememberUpdatedState(current.saving)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !saving || it != SheetValue.Hidden })
    var discarding by remember(current.id) { mutableStateOf<(() -> Unit)?>(null) }
    /** Lines read by the model or typed by hand are lost with the draft and with its photo, so that asks first. */
    fun leave(action: () -> Unit) { if (current.text.isNullOrBlank()) action() else discarding = action }
    // A swipe or the back key has already moved the sheet away, so staying brings it back.
    fun stay() { discarding = null; coroutines.launch { sheet.show() } }
    discarding?.let { action -> AlertDialog(onDismissRequest = ::stay, title = { Text(stringResource(R.string.draft_discard_title)) },
        text = { Text(stringResource(R.string.draft_discard_help)) },
        confirmButton = { TextButton(onClick = { discarding = null; action() }) { Text(stringResource(R.string.draft_discard)) } },
        dismissButton = { TextButton(onClick = ::stay) { Text(stringResource(R.string.draft_keep_editing)) } }) }
    ModalBottomSheet(onDismissRequest = { if (current.saving) stay() else leave(editor::close) }, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row {
                Text(stringResource(R.string.receipt_title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { leave(editor::close) }, enabled = !current.saving) { Text(stringResource(R.string.recipe_close)) }
            }
            Text(stringResource(R.string.receipt_local), style = MaterialTheme.typography.bodyMedium)
            current.image?.let { image ->
                previewBitmap?.let {
                    if (viewingPhoto) ReceiptPhotoViewer(it, image) { viewingPhoto = false }
                    Box(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.receipt_view)) { viewingPhoto = true }.testTag("receipt_preview")) {
                        Image(it.asImageBitmap(), stringResource(R.string.receipt_preview), Modifier.fillMaxWidth().heightIn(max = 240.dp), contentScale = ContentScale.Fit)
                        Icon(Icons.Outlined.ZoomIn, null, Modifier.align(Alignment.BottomEnd).background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.small).padding(8.dp))
                    }
                }
            }
            if (!current.busy) {
                OutlinedButton(onClick = { leave {
                    photoRequest = current.id
                    try { choose.launch(arrayOf("image/*")) } catch (_: Exception) { editor.failed() }
                } }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.recipe_choose_photo)) }
                if (cameraRefused && !cameraAllowed) CameraRefused()
                else OutlinedButton(onClick = { leave {
                    if (cameraAllowed) takePhoto()
                    else { photoRequest = current.id; permission.launch(Manifest.permission.CAMERA) }
                } }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.recipe_take_photo)) }
            }
            if (current.trip == null) {
                ShopDateField(current.date, editor::date, editor.today(), Modifier.testTag("receipt_date"), enabled = !current.busy)
                if (current.image != null && current.text == null) {
                    Text(stringResource(R.string.receipt_model_privacy), style = MaterialTheme.typography.bodyMedium)
                    Text(io.theficos.usuals.ui.recipe.modelDisclosureText(current.disclosure))
                    Text(stringResource(R.string.receipt_model_attempts), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = editor::read, enabled = !current.busy, modifier = Modifier.fillMaxWidth().testTag("receipt_read")) { Text(stringResource(R.string.receipt_read)) }
                    TextButton(onClick = { editor.text("") }, enabled = !current.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.receipt_manual)) }
                }
                current.text?.let { text ->
                    Text(stringResource(R.string.receipt_review_hint))
                    Text(stringResource(R.string.receipt_compare))
                    if (current.previewPending) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (current.preview.any { it.number > 500 }) {
                        Text(stringResource(R.string.receipt_line_limit), color = MaterialTheme.colorScheme.error)
                    }
                    val lines = current.preview.takeWhile { it.number <= 500 }
                    if (lines.isNotEmpty()) LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                        items(lines, key = { it.number }) { line ->
                            TextButton(onClick = { correctingLine = line.number - 1 }, enabled = !current.busy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(line.source)
                                    Text(if (line.item == null) stringResource(R.string.receipt_invalid_line, line.number)
                                        else stringResource(R.string.receipt_parsed_line, line.number, line.item.name,
                                            line.item.quantity?.let { io.theficos.usuals.ui.list.quantityText(it) }.orEmpty()),
                                        color = if (line.item == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    OutlinedTextField(text, editor::text, enabled = !current.busy, minLines = 3, maxLines = 8,
                        label = { Text(stringResource(R.string.receipt_items)) }, modifier = Modifier.fillMaxWidth().testTag("receipt_items"))
                }
            }
            if (current.busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("receipt_busy"))
            current.problem?.let { problem -> Text(current.callProblem?.takeIf { problem == ReceiptProblem.MODEL }
                ?.let { io.theficos.usuals.ui.settings.modelProblemText(it) } ?: stringResource(when (problem) {
                ReceiptProblem.NOT_CONFIGURED -> R.string.recipe_model_missing
                ReceiptProblem.NO_IMAGES -> R.string.recipe_no_images
                ReceiptProblem.UNREACHABLE -> R.string.model_problem_unreachable
                ReceiptProblem.NO_STRUCTURE -> R.string.model_problem_json
                ReceiptProblem.BUDGET -> R.string.model_problem_budget
                ReceiptProblem.EMPTY -> R.string.receipt_empty
                ReceiptProblem.DATE -> R.string.history_invalid_date
                ReceiptProblem.SCOPE -> R.string.receipt_scope_changed
                ReceiptProblem.MODEL -> R.string.receipt_model_failed
                ReceiptProblem.READ -> R.string.recipe_file_failed
                ReceiptProblem.PHOTO_TOO_LARGE -> R.string.recipe_file_large
                ReceiptProblem.PHOTO_INVALID -> R.string.recipe_image_invalid
                ReceiptProblem.SAVE -> R.string.receipt_save_failed
                ReceiptProblem.CONNECTION_CHANGED -> R.string.receipt_connection_changed
            }), Modifier.announced(), color = MaterialTheme.colorScheme.error) }
            if (current.exported) Text(stringResource(R.string.receipt_exported), Modifier.announced())
            if (current.image != null) {
                if (!current.existing || current.trip == null) Button(onClick = editor::save,
                    enabled = !current.busy && !current.previewPending && (current.trip != null || !current.text.isNullOrBlank() && current.preview.none { it.item == null }),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("receipt_save")) {
                    Text(stringResource(if (current.trip == null) R.string.receipt_save_purchases else R.string.receipt_save_photo))
                }
                TextButton(onClick = {
                    exportRequest = current.id
                    try { export.launch("usuals-receipt.jpg") } catch (_: Exception) { editor.failed(ReceiptProblem.SAVE) }
                }, enabled = !current.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.receipt_export)) }
            }
            if (current.existing) TextButton(onClick = { removing = true }, enabled = !current.busy, modifier = Modifier.fillMaxWidth().testTag("receipt_remove")) { Text(stringResource(R.string.receipt_remove)) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ReceiptLineCorrection(bitmap: android.graphics.Bitmap, image: io.theficos.usuals.llm.ModelImage?, line: String,
    remaining: Int, onDismiss: () -> Unit, save: (String) -> Unit) {
    var text by remember(line) { mutableStateOf(line) }
    var fullImage by remember { mutableStateOf(false) }
    if (fullImage) ReceiptPhotoViewer(bitmap, image) { fullImage = false }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.receipt_correct_line)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            bitmap.let { original ->
                Image(original.asImageBitmap(), stringResource(R.string.receipt_preview),
                    Modifier.fillMaxWidth().heightIn(max = 220.dp).clickable(onClickLabel = stringResource(R.string.receipt_view)) { fullImage = true }, contentScale = ContentScale.Fit)
                TextButton(onClick = { fullImage = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.receipt_view)) }
            }
            if (text.length > remaining) Text(stringResource(R.string.receipt_text_limit), color = MaterialTheme.colorScheme.error)
            OutlinedTextField(text, { text = it.replace("\n", " ") }, label = { Text(stringResource(R.string.receipt_items)) }, modifier = Modifier.fillMaxWidth())
        } },
        confirmButton = { TextButton(enabled = text.length <= remaining, onClick = { save(text) }) { Text(stringResource(R.string.pack_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.pack_cancel)) } })
}
