@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package io.theficos.usuals.ui.recipe

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.Manifest
import android.net.Uri
import android.graphics.BitmapFactory
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.theficos.usuals.R
import io.theficos.usuals.recipe.IngredientReason
import io.theficos.usuals.recipe.IngredientReview
import io.theficos.usuals.recipe.RecipeProblem
import io.theficos.usuals.recipe.RecipeScaling
import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.model.Quantity
import io.theficos.usuals.model.MeasureUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import io.theficos.usuals.ui.list.parseEditableAmount
import io.theficos.usuals.ui.list.quantityText
import io.theficos.usuals.ui.list.unitLabel
import io.theficos.usuals.ui.components.actionFor
import io.theficos.usuals.ui.components.announced
import io.theficos.usuals.ui.components.opens
import io.theficos.usuals.ui.components.rememberLinkOpener
import io.theficos.usuals.ui.components.rememberCameraAllowed
import io.theficos.usuals.ui.components.CameraRefused
import io.theficos.usuals.ui.components.CheckRow
import io.theficos.usuals.ui.components.DiscardDialog
import io.theficos.usuals.ui.components.UnsavedSheet
import io.theficos.usuals.ui.components.SwitchRow

@Composable
fun RecipeImportSheet(state: RecipeUiState, onUrl: (String) -> Unit, onRead: () -> Unit, onModel: () -> Unit,
                      onToggle: (Int) -> Unit, onAdd: () -> Unit, onDismiss: () -> Unit,
                      onSource: (RecipeSource) -> Unit = {}, onMarkdown: (String) -> Unit = {},
                      onReadMarkdown: () -> Unit = {}, onMarkdownFile: (String) -> Unit = {},
                      onPhoto: (String) -> Unit = {}, cameraUri: () -> String? = { null },
                      releasePhoto: (String) -> Unit = {}, onFileFailure: () -> Unit = {},
                      emojiQuantities: Boolean = false, onEmojiQuantities: (Boolean) -> Unit = {},
                      onChoose: (Int) -> Unit = {}, onEdit: (Int, ParsedItem) -> Unit = { _, _ -> },
                      onPantry: (String, Boolean) -> Unit = { _, _ -> }, onScale: (Double) -> Unit = {},
                      onExcerpt: (String) -> Unit = {}, onReviewExcerpt: () -> Unit = {},
                      onSetTotal: (IngredientReview) -> Unit = {}, onToggleAll: () -> Unit = {}) {
    var editing by remember { mutableStateOf<Pair<Int, ParsedItem>?>(null) }
    var scaling by remember { mutableStateOf(false) }
    var setTotal by remember(state.result) { mutableStateOf<IngredientReview?>(null) }
    setTotal?.let { row ->
        AlertDialog(onDismissRequest = { setTotal = null }, title = { Text(stringResource(R.string.capture_set_total)) },
            text = { Text(stringResource(R.string.capture_confirm, row.item.name, quantityText(row.listed!!), quantityText(row.item.quantity!!))) },
            confirmButton = { TextButton(onClick = { setTotal = null; onSetTotal(row) }, enabled = !state.busy) {
                Text(stringResource(R.string.capture_set_total))
            } },
            dismissButton = { TextButton(onClick = { setTotal = null }) { Text(stringResource(R.string.pack_cancel)) } })
    }
    editing?.let { (index, item) -> IngredientEditor(item, { editing = null }) { onEdit(index, it); editing = null } }
    if (scaling) ServingEditor({ scaling = false }) { onScale(it); scaling = false }
    var capture by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraAllowed by rememberCameraAllowed()
    var cameraRefused by rememberSaveable { mutableStateOf(false) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { onPhoto(it.toString()) } }
    val markdown = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { onMarkdownFile(it.toString()) } }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        capture?.let { if (ok) onPhoto(it) else releasePhoto(it) }; capture = null
    }
    fun takePhoto() {
        val uri = cameraUri() ?: return
        capture = uri
        try { camera.launch(Uri.parse(uri)) } catch (_: Exception) { releasePhoto(uri); capture = null; onFileFailure() }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraAllowed = granted
        if (granted) takePhoto() else cameraRefused = true
    }
    // A pasted text and a finished review, perhaps paid for with a model call, are gone once the sheet closes.
    val unsaved = state.result is RecipeLoad.Review || state.markdown.isNotBlank()
    var discarding by remember { mutableStateOf(false) }
    if (discarding) DiscardDialog({ discarding = false }) { discarding = false; onDismiss() }
    UnsavedSheet(unsaved, onAsk = { discarding = true }, onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 700.dp).padding(24.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.MenuBook, null, tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(end = 12.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                        .padding(8.dp).size(24.dp))
                Text(stringResource(R.string.recipe_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                TextButton(onClick = { if (unsaved) discarding = true else onDismiss() }) { Text(stringResource(R.string.recipe_close)) }
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.result !is RecipeLoad.Review) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecipeSource.entries.forEach { source -> FilterChip(selected = state.source == source, enabled = !state.busy,
                        onClick = { onSource(source) }, label = { Text(stringResource(when (source) {
                            RecipeSource.URL -> R.string.recipe_source_url
                            RecipeSource.MARKDOWN -> R.string.recipe_source_markdown
                            RecipeSource.PHOTO -> R.string.recipe_source_photo
                        })) }) }
                }
                // Above the input, so it stays visible over the keyboard after a long paste.
                (state.result as? RecipeLoad.Failed)?.let { Text(recipeProblem(it), Modifier.announced(), color = MaterialTheme.colorScheme.error) }
                when (state.source) {
                    RecipeSource.URL -> {
                        val ready = state.url.isNotBlank() && !state.busy
                        OutlinedTextField(state.url, onUrl, label = { Text(stringResource(R.string.recipe_url)) }, singleLine = true,
                            enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { if (ready) onRead() }))
                        Button(onClick = onRead, enabled = ready, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.recipe_read)) }
                    }
                    RecipeSource.MARKDOWN -> {
                        Text(stringResource(R.string.recipe_markdown_help))
                        OutlinedTextField(state.markdown, onMarkdown, label = { Text(stringResource(R.string.recipe_markdown_text)) }, minLines = 4, maxLines = 7,
                            enabled = !state.busy, modifier = Modifier.fillMaxWidth())
                        EmojiQuantitySwitch(emojiQuantities, onEmojiQuantities, !state.busy)
                        OutlinedButton(enabled = !state.busy, onClick = { if (!opens { markdown.launch(arrayOf("text/*", "application/octet-stream")) }) onFileFailure() }) { Text(stringResource(R.string.recipe_markdown_file)) }
                        Button(enabled = !state.busy && state.markdown.isNotBlank(), onClick = onReadMarkdown) { Text(stringResource(R.string.recipe_read_markdown)) }
                    }
                    RecipeSource.PHOTO -> {
                        Text(modelDisclosureText(state.disclosure))
                        Text(stringResource(R.string.recipe_model_attempts))
                        OutlinedButton(enabled = !state.busy, onClick = { if (!opens { photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) onFileFailure() }) { Text(stringResource(R.string.recipe_choose_photo)) }
                        if (cameraRefused && !cameraAllowed) CameraRefused()
                        else OutlinedButton(enabled = !state.busy, onClick = {
                            if (cameraAllowed) takePhoto()
                            else permission.launch(Manifest.permission.CAMERA)
                        }) { Text(stringResource(R.string.recipe_take_photo)) }
                    }
                }
                when (val result = state.result) {
                    null -> if (state.source == RecipeSource.URL) Text(stringResource(R.string.recipe_intro, stringResource(R.string.app_name)))
                    is RecipeLoad.Failed -> Unit
                    is RecipeLoad.Unstructured -> {
                        result.failure?.let { Text(recipeProblem(it), Modifier.announced(), color = MaterialTheme.colorScheme.error) }
                        Text(stringResource(R.string.recipe_no_structured))
                        if (result.truncated) Text(stringResource(R.string.capture_truncated))
                        OutlinedTextField(result.text, onExcerpt, label = { Text(stringResource(R.string.capture_excerpt)) },
                            modifier = Modifier.fillMaxWidth(), minLines = 4, maxLines = 8, enabled = !state.busy,
                            supportingText = { Text(stringResource(R.string.capture_excerpt_count, result.text.length)) })
                        val ready = !state.busy && result.text.isNotBlank()
                        Button(onClick = onReviewExcerpt, enabled = ready) { Text(stringResource(R.string.capture_local)) }
                        if (state.disclosure.configured) {
                            val provider = state.disclosure.provider ?: stringResource(R.string.recipe_recipient_unknown)
                            val server = state.disclosure.server
                            Text(if (server == null) stringResource(R.string.capture_direct, provider)
                                else stringResource(R.string.capture_routed, server, provider))
                            Text(stringResource(R.string.recipe_model_privacy), style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = onModel, enabled = ready) { Text(stringResource(R.string.recipe_use_model)) }
                        } else Text(stringResource(R.string.recipe_model_missing))
                    }
                    is RecipeLoad.Photo -> {
                        val bitmap by produceState<android.graphics.Bitmap?>(null, result.image) {
                            var owned: android.graphics.Bitmap? = null
                            try {
                                withContext(Dispatchers.IO) {
                                    val bytes = result.image.bytes()
                                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                                    val options = BitmapFactory.Options().apply {
                                        inSampleSize = 1
                                        while (bounds.outWidth / inSampleSize > 1280 || bounds.outHeight / inSampleSize > 1280) inSampleSize *= 2
                                    }
                                    owned = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                                }
                                value = owned
                                awaitDispose { }
                            } finally { owned?.recycle() }
                        }
                        bitmap?.let { Image(it.asImageBitmap(), stringResource(R.string.recipe_photo_preview), Modifier.fillMaxWidth().height(180.dp)) }
                        Button(enabled = !state.busy, onClick = onModel) { Text(stringResource(R.string.recipe_read_photo)) }
                    }
                    is RecipeLoad.Choices -> result.documents.forEachIndexed { index, document ->
                        OutlinedButton(onClick = { onChoose(index) }, enabled = !state.busy) {
                            Column {
                                Text(pluralStringResource(R.plurals.recipe_choice, document.sourceIngredientCount, document.title ?: stringResource(R.string.recipe_title), document.sourceIngredientCount))
                                document.servings?.let { Text(stringResource(R.string.recipe_servings, it)) }
                            }
                        }
                    }
                    is RecipeLoad.Review -> Unit
                }
            }
            when (val result = state.result) {
                is RecipeLoad.Review -> {
                    val rowsState = rememberLazyListState()
                    LaunchedEffect(result.changeFailed, result.totalFailed, state.busy) {
                        if (!state.busy && (result.changeFailed || result.totalFailed)) rowsState.animateScrollToItem(0)
                    }
                    // The heading scrolls with the rows, so a small screen or large text still leaves room for them.
                    LazyColumn(Modifier.weight(1f, fill = false), rowsState) {
                        item(key = 0) {
                            Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                if (result.changeFailed) Text(stringResource(R.string.recipe_change_failed), Modifier.announced(), color = MaterialTheme.colorScheme.error)
                                if (result.totalFailed) Text(stringResource(R.string.capture_changed), Modifier.announced(), color = MaterialTheme.colorScheme.error)
                                result.title?.let { Text(it, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall) }
                                result.servings?.let { Text(stringResource(R.string.recipe_servings, servingsText(it))) }
                                if (RecipeScaling.servings(result.servings) != null) TextButton(onClick = { scaling = true }, enabled = !state.busy) { Text(stringResource(R.string.recipe_scale)) }
                                if (result.sourceIngredientCount > 150 && result.url.isNotBlank()) {
                                    Text(pluralStringResource(R.plurals.recipe_truncated, result.rows.size, result.rows.size, result.sourceIngredientCount))
                                    val openLink = rememberLinkOpener()
                                    TextButton(onClick = { openLink(result.url) }) { Text(stringResource(R.string.recipe_continue_source)) }
                                }
                                Text(stringResource(if (result.viaModel) R.string.recipe_model_review else R.string.recipe_review_hint), style = MaterialTheme.typography.bodySmall)
                                if (result.rows.isEmpty()) Text(stringResource(R.string.recipe_empty))
                                if (result.wanted.isNotEmpty()) TextButton(onClick = onToggleAll, enabled = !state.busy) {
                                    Text(stringResource(if (state.selected.containsAll(result.wanted)) R.string.recipe_select_none else R.string.recipe_select_all))
                                }
                            }
                        }
                        itemsIndexed(result.rows, key = { _, row -> row.key }) { index, row ->
                            Surface(shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, if (index in state.selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                color = if (index in state.selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
                                val selectable = !state.busy && row.reason != IngredientReason.ON_LIST
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(index in state.selected, enabled = selectable, role = Role.Checkbox) { onToggle(index) },
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Checkbox(index in state.selected, onCheckedChange = null, enabled = selectable)
                                    Column(Modifier.weight(1f).padding(top = 8.dp)) {
                                        Text(row.item.name, style = MaterialTheme.typography.bodyLarge)
                                        Text(row.original, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Column(Modifier.padding(start = 36.dp)) {
                                    TextButton(onClick = { editing = index to row.item }, enabled = !state.busy, modifier = Modifier.actionFor(stringResource(R.string.recipe_edit_ingredient), row.item.name)) { Text(stringResource(R.string.recipe_edit_ingredient)) }
                                    if (row.reason != IngredientReason.ON_LIST) CheckRow(stringResource(R.string.recipe_usually_keep), row.reason == IngredientReason.PANTRY,
                                        { onPantry(row.key, it) }, enabled = !state.busy, style = MaterialTheme.typography.bodySmall)
                                    row.item.quantity?.let { Text(quantityText(it), style = MaterialTheme.typography.labelMedium) }
                                    row.listed?.let { Text(stringResource(R.string.capture_listed, quantityText(it))) }
                                    row.shortfall?.let { Text(stringResource(R.string.capture_gap, quantityText(it))) }
                                    if (row.canSetTotal) TextButton(onClick = { setTotal = row }, enabled = !state.busy, modifier = Modifier.actionFor(stringResource(R.string.capture_set_total), row.item.name)) {
                                        Text(stringResource(R.string.capture_set_total))
                                    }
                                    if (row.checked) Text(stringResource(R.string.recipe_ticked), style = MaterialTheme.typography.labelSmall)
                                    if (row.reason != IngredientReason.NONE) Text(stringResource(when (row.reason) {
                                        IngredientReason.ON_LIST -> R.string.recipe_on_list
                                        IngredientReason.PANTRY -> R.string.recipe_pantry
                                        IngredientReason.RECENT -> R.string.recipe_recent
                                        IngredientReason.NONE -> error("unreachable")
                                    }), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            }
                        }
                    }
                    Button(onClick = onAdd, enabled = state.selected.isNotEmpty() && !state.busy, modifier = Modifier.fillMaxWidth()) {
                        Text(pluralStringResource(R.plurals.recipe_add, state.selected.size, state.selected.size))
                    }
                }
                else -> Unit
            }
        }
    }
}

/** A changed number of servings is a plain number; anything else is the recipe's own words. */
@Composable
private fun servingsText(servings: String): String {
    val number = servings.toBigDecimalOrNull() ?: return servings
    return NumberFormat.getNumberInstance(androidx.compose.ui.platform.LocalConfiguration.current.locales[0]).apply {
        maximumFractionDigits = 3
        isGroupingUsed = false
    }.format(number)
}

@Composable
private fun EmojiQuantitySwitch(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean) =
    SwitchRow(stringResource(R.string.recipe_emoji_quantities), checked, onChange, enabled) {
        Text(stringResource(R.string.recipe_emoji_quantities_help), style = MaterialTheme.typography.bodySmall)
    }

@Composable
private fun recipeProblem(result: RecipeLoad.Failed): String {
    result.callProblem?.let { return io.theficos.usuals.ui.settings.modelProblemText(it) }
    result.importProblem?.let { return stringResource(when (it) {
        ImportProblem.READ -> R.string.recipe_file_failed
        ImportProblem.TOO_LARGE -> R.string.recipe_file_large
        ImportProblem.INVALID_IMAGE -> R.string.recipe_image_invalid
        ImportProblem.INVALID_MARKDOWN -> R.string.recipe_markdown_invalid
    }) }
    return stringResource(when (result.modelProblem) {
    RecipeModelProblem.NOT_CONFIGURED -> R.string.recipe_model_missing
    RecipeModelProblem.BUDGET -> R.string.model_problem_budget
    RecipeModelProblem.EMPTY -> R.string.recipe_model_empty
    RecipeModelProblem.NOT_CONNECTED -> R.string.model_problem_unreachable
    RecipeModelProblem.NO_IMAGES -> R.string.recipe_no_images
    null -> when (result.problem) {
        RecipeProblem.INVALID_URL -> R.string.recipe_invalid_url
        RecipeProblem.BLOCKED -> R.string.recipe_blocked
        RecipeProblem.HTTP -> R.string.recipe_http
        RecipeProblem.UNREACHABLE -> R.string.recipe_unreachable
        RecipeProblem.TIMEOUT -> R.string.recipe_timeout
        RecipeProblem.TOO_LARGE -> R.string.recipe_too_large
        RecipeProblem.NOT_HTML -> R.string.recipe_not_html
        null -> R.string.recipe_failed
    }
}, result.httpCode ?: 0)
}

@Composable
fun modelDisclosureText(disclosure: ModelDisclosure): String = when {
    !disclosure.configured -> stringResource(R.string.recipe_recipient_none)
    disclosure.server != null -> stringResource(R.string.recipe_recipient_server, disclosure.server,
        disclosure.provider ?: stringResource(R.string.recipe_recipient_unknown))
    else -> stringResource(R.string.recipe_recipient_direct, disclosure.provider ?: stringResource(R.string.recipe_recipient_unknown))
}

@Composable
private fun IngredientEditor(item: ParsedItem, close: () -> Unit, save: (ParsedItem) -> Unit) {
    var name by remember(item) { mutableStateOf(item.name) }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    var amount by remember(item) { mutableStateOf(io.theficos.usuals.ui.list.editableAmount(item.quantity, locale)) }
    var unit by remember(item) { mutableStateOf(item.quantity?.unit ?: MeasureUnit.PIECE) }
    var note by remember(item) { mutableStateOf(item.note.orEmpty()) }
    val numeric = parseEditableAmount(amount)
    val validName = name.any(Char::isLetter)
    val validAmount = amount.isBlank() || numeric?.let { it.isFinite() && it > 0 && it <= 1e9 } == true
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.recipe_edit_ingredient)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name, { name = it.take(160) }, label = { Text(stringResource(R.string.edit_name)) }, isError = !validName,
                supportingText = { if (!validName) Text(stringResource(R.string.edit_name_invalid)) })
            OutlinedTextField(amount, { amount = it }, label = { Text(stringResource(R.string.pack_quantity)) }, isError = !validAmount,
                supportingText = { if (!validAmount) Text(stringResource(R.string.recipe_quantity_invalid)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Row(Modifier.horizontalScroll(rememberScrollState())) { MeasureUnit.entries.forEach { value ->
                FilterChip(unit == value, { unit = value }, label = { Text(unitLabel(value)) })
            } }
            OutlinedTextField(note, { note = it.take(500) }, label = { Text(stringResource(R.string.pack_note)) })
        }
    }, confirmButton = { TextButton(onClick = { save(ParsedItem(name.trim(), numeric?.let { Quantity(it, unit) }, note.ifBlank { null })) }, enabled = validName && validAmount) { Text(stringResource(R.string.pack_save)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.pack_cancel)) } })
}

@Composable
private fun ServingEditor(close: () -> Unit, save: (Double) -> Unit) {
    var amount by remember { mutableStateOf("") }
    val most = 10_000
    val target = parseEditableAmount(amount)?.takeIf { it.isFinite() && it > 0 && it <= most }
    val invalid = amount.isNotBlank() && target == null
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.recipe_scale)) }, text = {
        Column {
            Text(stringResource(R.string.recipe_scale_hint))
            OutlinedTextField(amount, { amount = it }, label = { Text(stringResource(R.string.recipe_target_servings)) }, isError = invalid,
                supportingText = { if (invalid) Text(stringResource(R.string.recipe_servings_invalid, servingsText(most.toString()))) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
    }, confirmButton = { TextButton(onClick = { target?.let(save) }, enabled = target != null) { Text(stringResource(R.string.pack_save)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.pack_cancel)) } })
}
