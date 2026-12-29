@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package io.theficos.usuals.ui.shopping

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.dp
import io.theficos.usuals.R
import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.smart.Category
import io.theficos.usuals.ui.list.ListRow
import io.theficos.usuals.ui.list.categoryLabel
import io.theficos.usuals.ui.list.editableAmount
import io.theficos.usuals.ui.list.parseEditableAmount
import io.theficos.usuals.ui.list.unitLabel
import io.theficos.usuals.ui.components.DiscardDialog
import io.theficos.usuals.ui.components.UnsavedSheet
import io.theficos.usuals.ui.components.announced
import kotlinx.coroutines.launch
import java.util.UUID

private val packSaver = Saver<OccasionPack?, String>(save = { it?.let { value -> Json.encodeToString(value) } ?: "" },
    restore = { if (it.isBlank()) null else runCatching { Json.decodeFromString<OccasionPack>(it) }.getOrNull() })
private val packItemSaver = Saver<SavedShoppingItem?, String>(save = { it?.let { value -> Json.encodeToString(value) } ?: "" },
    restore = { if (it.isBlank()) null else runCatching { Json.decodeFromString<SavedShoppingItem>(it) }.getOrNull() })

/** A dismissed review never writes shopping rows. Saved drafts remain local to the current account and list. */
@Composable
fun OccasionPacksSheet(preferences: ShoppingPreferences, current: List<ListRow>,
    onList: (SavedShoppingItem) -> Boolean, update: suspend ((ShoppingToolsStore) -> Unit) -> Boolean,
    add: suspend (List<SavedShoppingItem>) -> Boolean, onDismiss: () -> Unit) {
    var draft by rememberSaveable(stateSaver = packSaver) { mutableStateOf<OccasionPack?>(null) }
    var review by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(stateSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })) { mutableStateOf(setOf<String>()) }
    var edit by rememberSaveable(stateSaver = packItemSaver) { mutableStateOf<SavedShoppingItem?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf<PackLimit?>(null) }
    var dirty by rememberSaveable { mutableStateOf(false) }
    var discard by remember { mutableStateOf<(() -> Unit)?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    fun leave(action: () -> Unit) { if (draft != null && dirty) discard = action else action() }
    val coroutine = rememberCoroutineScope()
    fun open(pack: OccasionPack, use: Boolean, ids: Set<String> = pack.items.map { it.id }.toSet()) {
        draft = pack; dirty = false; review = use; selected = ids; error = false
    }
    fun back() { draft = null; error = false; full = null }
    fun save(pack: OccasionPack) {
        error = false
        full = preferences.limitFor(pack)
        if (full != null) return
        busy = true
        coroutine.launch { val ok = update { it.savePack(pack) }; busy = false; if (ok) draft = null else error = true }
    }
    UnsavedSheet(busy || draft != null && dirty, onAsk = { if (!busy) discard = onDismiss }, onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (draft != null && review) R.string.pack_review else R.string.pack_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.pack_local), style = MaterialTheme.typography.bodyMedium)
                val value = draft
                if (preferences.unavailable) UnreadableChoices(R.string.shopping_reset_help) {
                    error = false; coroutine.launch { error = !update { it.startOver() } }
                }
                else if (value == null) {
                    Button(onClick = { open(OccasionPack(UUID.randomUUID().toString(), ""), false) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pack_new)) }
                    OutlinedButton(onClick = {
                        val rows = current.map { SavedShoppingItem(UUID.randomUUID().toString(), it.rawName,
                            it.quantity?.amount, it.quantity?.unit?.name, it.gtin?.value, it.store, it.note, it.categoryOverride?.name) }
                        open(OccasionPack(UUID.randomUUID().toString(), "", rows), false,
                            rows.zip(current).filterNot { it.second.checked }.map { it.first.id }.toSet())
                    }, enabled = current.isNotEmpty() && current.size <= MAX_PACK_ITEMS, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pack_from_list)) }
                    if (current.size > MAX_PACK_ITEMS) Text(stringResource(R.string.pack_list_too_long, MAX_PACK_ITEMS), style = MaterialTheme.typography.bodyMedium)
                    if (preferences.portable.packs.isEmpty()) Text(stringResource(R.string.pack_empty))
                    preferences.portable.packs.forEach { pack ->
                        val useLabel = stringResource(R.string.pack_use_named, pack.name)
                        val editLabel = stringResource(R.string.pack_edit_named, pack.name)
                        val deleteLabel = stringResource(R.string.pack_delete_named, pack.name)
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(pack.name, style = MaterialTheme.typography.titleMedium)
                                Button(onClick = { open(pack, true) }, enabled = pack.items.isNotEmpty(), modifier = Modifier.fillMaxWidth().semantics { contentDescription = useLabel }) { Text(stringResource(R.string.pack_use)) }
                                TextButton(onClick = { open(pack, false) }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = editLabel }) { Text(stringResource(R.string.pack_edit)) }
                                TextButton(onClick = { deleting = pack.id }, enabled = !busy, modifier = Modifier.fillMaxWidth().semantics { contentDescription = deleteLabel }) { Text(stringResource(R.string.pack_delete)) }
                            }
                        }
                    }
                } else {
                    if (review) {
                        Text(value.name, style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.pack_review_help))
                    } else OutlinedTextField(value.name, { if (it.length <= 100) { draft = value.copy(name = it); dirty = true } },
                        label = { Text(stringResource(R.string.pack_name)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    value.items.forEach { item ->
                        val present = review && onList(item)
                        val editLabel = stringResource(R.string.pack_edit_named, item.name)
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Row {
                                    Checkbox(item.id in selected && !present, { checked -> selected = if (checked) selected + item.id else selected - item.id; dirty = true }, enabled = !present && !busy, modifier = Modifier.semantics { contentDescription = item.name })
                                    Column(Modifier.weight(1f)) {
                                        Text(item.name, style = MaterialTheme.typography.bodyLarge)
                                        item.quantity?.let { Text(io.theficos.usuals.ui.list.quantityText(it)) }
                                        item.note?.let { Text(it) }; item.store?.let { Text(it) }
                                        item.category?.let { name -> Category.entries.find { it.name == name }?.let { Text(categoryLabel(it)) } }
                                        if (present) Text(stringResource(R.string.memory_on_list))
                                    }
                                }
                                TextButton(onClick = { edit = item }, enabled = !present && !busy, modifier = Modifier.fillMaxWidth().semantics { contentDescription = editLabel }) { Text(stringResource(if (review) R.string.pack_quantity else R.string.pack_edit_item)) }
                                if (!review) TextButton(onClick = { dirty = true; draft = value.copy(items = value.items.filterNot { it.id == item.id }); selected = selected - item.id }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pack_remove_item)) }
                            }
                        }
                    }
                    if (!review) OutlinedButton(onClick = { edit = SavedShoppingItem(UUID.randomUUID().toString(), "") }, enabled = value.items.size < MAX_PACK_ITEMS, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pack_add_item)) }
                }
                if (error) Text(stringResource(if (review) R.string.pack_add_failed else R.string.pack_failed), Modifier.announced(), color = MaterialTheme.colorScheme.error)
                full?.let { Text(stringResource(when (it) {
                    PackLimit.PACKS -> R.string.pack_limit_packs
                    PackLimit.ITEMS -> R.string.pack_limit_items
                }, it.most), Modifier.announced(), color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
            }
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                draft?.let { value ->
                    Button(onClick = {
                        val rows = value.items.filter { it.id in selected && (!review || !onList(it)) }
                        if (review) { busy = true; error = false; coroutine.launch { val ok = add(rows); busy = false; if (ok) onDismiss() else error = true } }
                        else save(value.copy(name = value.name.trim(), items = rows))
                    }, enabled = !busy && if (review) value.items.any { it.id in selected && !onList(it) } else value.name.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(if (review) R.string.pack_add_selected else R.string.pack_save))
                    }
                }
                TextButton(onClick = { leave { if (draft != null) back() else onDismiss() } }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(if (draft != null) R.string.pack_cancel else R.string.shopping_close)) }
            }
        }
    }
    preferences.portable.packs.firstOrNull { it.id == deleting }?.let { pack ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.pack_delete_confirm, pack.name)) },
            text = { Text(stringResource(R.string.pack_delete_help)) },
            confirmButton = { TextButton(onClick = { deleting = null; coroutine.launch { busy = true; error = !update { it.deletePack(pack.id) }; busy = false } }) { Text(stringResource(R.string.pack_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.pack_cancel)) } })
    }
    discard?.let { action -> DiscardDialog({ discard = null }) { discard = null; action() } }
    edit?.let { item -> PackItemEditor(item, quantityOnly = review, onDismiss = { edit = null }) { saved ->
        val known = draft?.items.orEmpty().any { it.id == saved.id }
        draft = draft?.let { it.copy(items = if (known) it.items.map { old -> if (old.id == saved.id) saved else old } else it.items + saved) }
        // An item left out stays left out when only its details change.
        if (!known) selected = selected + saved.id
        dirty = true; edit = null
    } }
}

@Composable
private fun PackItemEditor(item: SavedShoppingItem, quantityOnly: Boolean, onDismiss: () -> Unit, save: (SavedShoppingItem) -> Unit) {
    var name by rememberSaveable(item.id) { mutableStateOf(item.name) }
    val initialAmount = editableAmount(item.quantity, LocalConfiguration.current.locales[0])
    var amount by rememberSaveable(item.id) { mutableStateOf(initialAmount) }
    var unit by rememberSaveable(item.id) { mutableStateOf(item.unit ?: MeasureUnit.PIECE.name) }
    var note by rememberSaveable(item.id) { mutableStateOf(item.note.orEmpty()) }
    var store by rememberSaveable(item.id) { mutableStateOf(item.store.orEmpty()) }
    var category by rememberSaveable(item.id) { mutableStateOf(item.category) }
    var discarding by remember { mutableStateOf(false) }
    val changed = name != item.name || amount != initialAmount || unit != (item.unit ?: MeasureUnit.PIECE.name) ||
        note != item.note.orEmpty() || store != item.store.orEmpty() || category != item.category
    fun leave() { if (changed) discarding = true else onDismiss() }
    val number = parseEditableAmount(amount)
    val validName = name.any { it.isLetterOrDigit() }
    val validAmount = amount.isBlank() || number?.let { it.isFinite() && it >= 0 } == true
    // A new item starts without a name, which is not yet a mistake.
    val nameWrong = !validName && name != item.name
    AlertDialog(onDismissRequest = ::leave, title = { Text(if (quantityOnly) item.name else stringResource(R.string.pack_edit_item)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!quantityOnly) OutlinedTextField(name, { if (it.length <= 500) name = it }, label = { Text(stringResource(R.string.pack_item_name)) }, isError = nameWrong,
                supportingText = { if (nameWrong) Text(stringResource(R.string.edit_name_invalid)) })
            OutlinedTextField(amount, { amount = it }, label = { Text(stringResource(R.string.pack_quantity)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = !validAmount,
                supportingText = { if (!validAmount) Text(stringResource(R.string.edit_quantity_invalid)) })
            var unitsOpen by remember { mutableStateOf(false) }
            TextButton(onClick = { unitsOpen = !unitsOpen }) { Text(stringResource(R.string.pack_unit, unitLabel(MeasureUnit.valueOf(unit)))) }
            if (unitsOpen) MeasureUnit.entries.forEach { value -> TextButton(onClick = { unit = value.name; unitsOpen = false }) { Text(unitLabel(value)) } }
            if (!quantityOnly) {
                OutlinedTextField(note, { if (it.length <= 1000) note = it }, label = { Text(stringResource(R.string.pack_note)) })
                OutlinedTextField(store, { if (it.length <= 80) store = it }, label = { Text(stringResource(R.string.pack_store)) })
                var categoriesOpen by remember { mutableStateOf(false) }
                TextButton(onClick = { categoriesOpen = !categoriesOpen }) { Text(category?.let { categoryLabel(Category.valueOf(it)) } ?: stringResource(R.string.pack_category_auto)) }
                if (categoriesOpen) {
                    TextButton(onClick = { category = null; categoriesOpen = false }) { Text(stringResource(R.string.pack_category_auto)) }
                    Category.entries.forEach { value -> TextButton(onClick = { category = value.name; categoriesOpen = false }) { Text(categoryLabel(value)) } }
                }
            }
        } },
        confirmButton = { TextButton(onClick = { save(item.copy(name = name.trim(), gtin = item.gtin.takeIf { name.trim() == item.name }, amount = number, unit = if (amount.isBlank()) null else unit, note = note.ifBlank { null }, store = store.ifBlank { null }, category = category)) }, enabled = validName && validAmount) { Text(stringResource(R.string.pack_save)) } },
        dismissButton = { TextButton(onClick = ::leave) { Text(stringResource(R.string.pack_cancel)) } })
    if (discarding) DiscardDialog({ discarding = false }, onDismiss)
}
