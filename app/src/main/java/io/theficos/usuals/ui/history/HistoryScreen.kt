@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.theficos.usuals.ui.history

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.theficos.usuals.R
import io.theficos.usuals.ui.components.actionFor
import io.theficos.usuals.ui.list.quantityText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun HistoryScreen(vm: HistoryViewModel, initialTrip: String? = null, onBack: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val recovery by vm.recovery.collectAsStateWithLifecycle()
    val pastWarning by vm.pastWarning.collectAsStateWithLifecycle()
    var discardRecovery by remember { mutableStateOf(false) }
    pastWarning?.let { warning -> AlertDialog(onDismissRequest = vm::cancelPastWarning,
        title = { Text(stringResource(R.string.history_past_title)) },
        text = { Text(pluralStringResource(R.plurals.archive_retention_warning, warning.agedOut, warning.agedOut)) },
        confirmButton = { TextButton(onClick = vm::confirmPastWarning) { Text(stringResource(R.string.history_import_past)) } },
        dismissButton = { TextButton(onClick = vm::cancelPastWarning) { Text(stringResource(R.string.edit_cancel)) } }) }
    if (discardRecovery) AlertDialog(onDismissRequest = { discardRecovery = false },
        title = { Text(stringResource(R.string.archive_discard_recovery)) },
        text = { Text(stringResource(R.string.archive_discard_help)) },
        confirmButton = { TextButton(onClick = { discardRecovery = false; vm.discardRecovery() }) { Text(stringResource(R.string.archive_discard_recovery)) } },
        dismissButton = { TextButton(onClick = { discardRecovery = false }) { Text(stringResource(R.string.edit_cancel)) } })
    ReceiptSheet(vm.receipt)
    var pastOpen by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var statsOpen by rememberSaveable(state.scope) { mutableStateOf(false) }
    var infoOpen by rememberSaveable { mutableStateOf(false) }
    var deletingTrip by remember(state.scope) { mutableStateOf<String?>(null) }
    var pasted by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(vm.today()) }
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).withZone(ZoneId.systemDefault())
    }
    val purchases = state.visiblePurchases
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var requestedTrip by rememberSaveable { mutableStateOf(initialTrip) }
    val retainedSince = state.retainedSince?.takeIf { state.history.purchases.size >= io.theficos.usuals.sync.Reducer.PURCHASE_HISTORY }
    LaunchedEffect(requestedTrip, state.history.trips, purchases) {
        val id = requestedTrip ?: return@LaunchedEffect
        val index = state.history.trips.indexOfFirst { it.id == id }
        if (index < 0 || state.query.isNotBlank()) return@LaunchedEffect
        // Search and the statistics toggle precede the trip cards, which are sliced per purchase.
        val headerItems = 2 + (if (recovery.pending) 1 else 0) + (if (retainedSince != null) 1 else 0) +
            (if (statsOpen) 1 + state.stats.usuals.size else 0)
        val before = state.history.trips.take(index).sumOf { 1 + purchases[it.id].orEmpty().size }
        listState.scrollToItem(headerItems + before)
        requestedTrip = null
    }
    val transfers = rememberHistoryTransfers(vm)
    val snackbar = remember { SnackbarHostState() }
    val noticeText = state.notice?.let { historyNotice(it, state.added) }
    LaunchedEffect(state.noticeId) { if (noticeText != null && vm.claimNotice(state.noticeId)) snackbar.showSnackbar(noticeText) }
    state.history.trips.firstOrNull { it.id == deletingTrip }?.let { trip ->
        val all = state.history.purchases.filter { it.tripId == trip.id }
        val example = all.take(2).joinToString(", ") { it.name.take(36) }
        AlertDialog(onDismissRequest = { deletingTrip = null },
            title = { Text(stringResource(R.string.history_delete_title, formatter.format(Instant.ofEpochMilli(trip.closedAt)))) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.history_delete_scope, state.listName, formatter.format(Instant.ofEpochMilli(trip.closedAt))))
                    if (all.size == 1) Text(stringResource(R.string.history_one_purchase, example))
                    if (all.size > 1) Text(stringResource(R.string.history_trip_contents, all.size, example))
                    if (trip.id in state.partialTrips) Text(stringResource(R.string.history_partial_trip))
                    Text(stringResource(R.string.history_delete_help))
                }
            },
            confirmButton = { TextButton(onClick = { vm.deleteTrip(trip.id, state.scope); deletingTrip = null }, modifier = Modifier.testTag("history_delete_confirm")) {
                Text(stringResource(R.string.history_delete), color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = { deletingTrip = null }) { Text(stringResource(R.string.edit_cancel)) } })
    }
    LaunchedEffect(state.noticeId) { if (state.notice == HistoryNotice.IMPORTED) { pasted = ""; pastOpen = false } }
    if (pastOpen) ModalBottomSheet(onDismissRequest = { pastOpen = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.history_past_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            ShopDateField(date, { date = it }, vm.today())
            OutlinedTextField(value = pasted, onValueChange = { pasted = it }, minLines = 3, maxLines = 6,
                label = { Text(stringResource(R.string.history_paste_label)) }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { vm.importPast(pasted, date) }, enabled = pasted.isNotBlank() && !state.importing, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.history_import_past))
            }
            if (state.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.history.purchases.size >= io.theficos.usuals.sync.Reducer.PURCHASE_HISTORY) Text(stringResource(R.string.history_retention_import))
            TextButton(onClick = { pastOpen = false }, enabled = !state.importing) { Text(stringResource(R.string.history_dismiss)) }
            state.notice?.takeIf { it.isProblem }?.let { Text(historyNotice(it, state.added), color = MaterialTheme.colorScheme.error) }
        }
    }
    if (infoOpen) AlertDialog(onDismissRequest = { infoOpen = false },
        title = { Text(stringResource(R.string.history_transfer_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.history_intro))
            Text(stringResource(R.string.history_transfer_hint))
        } },
        confirmButton = { TextButton(onClick = { infoOpen = false }) { Text(stringResource(R.string.shopping_close)) } })
    Scaffold(contentWindowInsets = WindowInsets.safeDrawing, snackbarHost = { SnackbarHost(snackbar) }, topBar = {
      Column {
        TopAppBar(title = { Text(if (state.listName.isBlank()) stringResource(R.string.history_title) else stringResource(R.string.history_scoped_title, state.listName), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.history_back)) }
        }, actions = {
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.quiet_history_options)) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.receipt_import)) }, onClick = { menuOpen = false; vm.openReceipt() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.history_past_title)) }, onClick = { menuOpen = false; vm.dismissNotice(); pastOpen = true })
                    DropdownMenuItem(text = { Text(stringResource(R.string.history_export)) }, enabled = !transfers.busy, onClick = { menuOpen = false; transfers.export() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.history_import)) }, enabled = !transfers.busy, onClick = { menuOpen = false; transfers.importArchive() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.quiet_history_about)) }, onClick = { menuOpen = false; infoOpen = true })
                }
            }
        })
        if (transfers.busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("history_transfer"))
      }
    }, bottomBar = {
        if (state.selected.isNotEmpty()) Surface(modifier = Modifier.imePadding(), color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth(),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = vm::clearSelection, modifier = Modifier.weight(0.42f)) {
                    Text(stringResource(R.string.history_clear_selection))
                }
                Button(onClick = vm::rebuy, modifier = Modifier.weight(0.58f).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.history_add_selected, state.selected.size))
                }
            }
        }
    }) { padding ->
        // No spacedBy: a trip's purchases are items of their own, drawn as one card, so the gaps are explicit.
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("history_list").padding(padding).padding(horizontal = 20.dp),
        ) {
            if (recovery.pending) item {
                Text(stringResource(if (recovery.accountMismatch) R.string.archive_error_recovery else R.string.archive_resume_help))
                TextButton(onClick = vm::retryRecovery) { Text(stringResource(R.string.archive_retry_recovery)) }
                TextButton(onClick = { discardRecovery = true }) { Text(stringResource(R.string.archive_discard_recovery)) }
            }
            item {
                TextButton(onClick = { statsOpen = !statsOpen }, modifier = Modifier.testTag("shopping_stats_toggle")) {
                    Text(stringResource(if (statsOpen) R.string.stats_hide else R.string.stats_title))
                }
            }
            if (statsOpen) {
                item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.stats_scope), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.stats_shops, state.stats.shopCount), modifier = Modifier.testTag("stats_shops"))
                        Text(stringResource(R.string.stats_purchases, state.stats.purchaseCount), modifier = Modifier.testTag("stats_purchases"))
                        Text(stringResource(R.string.stats_different, state.stats.differentItems), modifier = Modifier.testTag("stats_different"))
                        if (state.stats.shopCount == 0) Text(stringResource(R.string.stats_empty))
                        if (state.stats.usuals.isNotEmpty()) {
                            Text(stringResource(R.string.stats_usuals), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.stats_window, state.stats.recentShopCount), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                itemsIndexed(state.stats.usuals, key = { _, item -> "stat:${item.key}" }) { _, item ->
                    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.name, style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.stats_frequency, item.shopCount, state.stats.recentShopCount),
                            style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.stats_last_bought, formatter.format(Instant.ofEpochMilli(item.lastBoughtAt))),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                OutlinedTextField(value = state.query, onValueChange = vm::search, singleLine = true,
                    label = { Text(stringResource(R.string.history_search)) }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.history_rebuy_review), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            }
            retainedSince?.let { since ->
                item { Text(stringResource(R.string.history_retained_since, formatter.format(Instant.ofEpochMilli(since))), Modifier.padding(vertical = 12.dp)) }
            }
            if (!state.loaded) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp).testTag("history_loading")) }
            else if (state.history.trips.isEmpty()) {
                item { Spacer(Modifier.height(12.dp)); Text(stringResource(R.string.history_empty)) }
            } else if (state.query.isNotBlank() && purchases.isEmpty()) item {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.history_no_results))
                TextButton(onClick = { vm.search("") }) { Text(stringResource(R.string.history_clear_search)) }
            }
            val zone = ZoneId.systemDefault()
            for (trip in state.history.trips) {
                val rows = purchases[trip.id] ?: if (state.query.isBlank()) emptyList() else continue
                val shopDate = formatter.format(Instant.ofEpochMilli(trip.closedAt))
                val day = Instant.ofEpochMilli(trip.closedAt).atZone(zone).toLocalDate()
                item(key = "trip:${trip.id}") {
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.fillMaxWidth().tripSlice(first = true, last = rows.isEmpty()).padding(start = 20.dp, end = 20.dp, top = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(shopDate, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                            var options by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { options = true }) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.action_for, stringResource(R.string.history_shop_options), shopDate)) }
                                DropdownMenu(expanded = options, onDismissRequest = { options = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.history_delete), color = MaterialTheme.colorScheme.error) },
                                        onClick = { options = false; deletingTrip = trip.id })
                                }
                            }
                        }
                        Text(pluralStringResource(R.plurals.history_item_count, rows.size, rows.size),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        if (trip.id in state.partialTrips) Text(stringResource(R.string.history_partial_trip))
                        state.baskets[trip.id]?.let { io.theficos.usuals.ui.basket.BasketTripSummary(it) }
                        val receipt = stringResource(if (trip.id in state.receiptIds) R.string.receipt_view else R.string.receipt_add)
                        TextButton(onClick = { vm.openReceipt(trip.id) }, modifier = Modifier.actionFor(receipt, shopDate)) { Text(receipt) }
                        if (rows.isNotEmpty()) {
                            val selected = rows.all { it.id.value in state.selected }
                            val label = stringResource(when {
                                state.query.isNotBlank() && selected -> R.string.history_unselect_matches
                                state.query.isNotBlank() -> R.string.history_select_matches
                                selected -> R.string.history_unselect_trip
                                else -> R.string.history_select_trip
                            })
                            TextButton(onClick = { vm.selectTrip(trip.id) }, modifier = Modifier.actionFor(label, shopDate)) { Text(label) }
                        }
                    }
                }
                itemsIndexed(rows, key = { _, purchase -> "purchase:${trip.id}:${purchase.id.value}" }) { index, purchase ->
                    val last = index == rows.lastIndex
                    Column(Modifier.fillMaxWidth().tripSlice(first = false, last = last).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = if (last) 20.dp else 0.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val quantity = purchase.quantity?.let { quantityText(it) }.orEmpty()
                        Row(Modifier.fillMaxWidth().toggleable(value = purchase.id.value in state.selected, role = Role.Checkbox, onValueChange = { vm.select(purchase.id.value) }).heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(checked = purchase.id.value in state.selected,
                                onCheckedChange = null)
                            Text(stringResource(R.string.history_purchase, purchase.name, quantity).trim())
                        }
                        val bought = Instant.ofEpochMilli(purchase.boughtAt)
                        if (bought.atZone(zone).toLocalDate() != day) {
                            Text(formatter.format(bought), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

/**
 * One slice of a trip's card. A trip is a header and one lazy item per
 * purchase, so the card is drawn in pieces: the whole card's outline, cut where
 * a slice meets its neighbours.
 */
@Composable
private fun Modifier.tripSlice(first: Boolean, last: Boolean): Modifier {
    val shape = MaterialTheme.shapes.large
    val fill = MaterialTheme.colorScheme.surface
    val line = MaterialTheme.colorScheme.outlineVariant
    return clipToBounds().drawBehind {
        val stroke = 1.dp.toPx()
        // Past the corner radius, so an open edge shows neither its corners nor its outline.
        val overhang = size.width
        val top = if (first) stroke / 2 else -overhang
        val bottom = if (last) size.height - stroke / 2 else size.height + overhang
        val outline = shape.createOutline(Size(size.width - stroke, bottom - top), layoutDirection, this)
        translate(left = stroke / 2, top = top) {
            drawOutline(outline, fill)
            drawOutline(outline, line, style = Stroke(stroke))
        }
    }
}

@Composable
internal fun historyNotice(notice: HistoryNotice, added: Int): String = when (notice) {
    HistoryNotice.REBOUGHT -> stringResource(R.string.history_rebuy_done, added)
    HistoryNotice.INVALID_FILE -> stringResource(R.string.history_invalid_file, stringResource(R.string.app_name))
    else -> stringResource(when (notice) {
        HistoryNotice.RECEIPT_SAVED -> R.string.receipt_saved
        HistoryNotice.IMPORTED -> R.string.history_imported
        HistoryNotice.EXPORTED -> R.string.history_exported
        HistoryNotice.INVALID_DATE -> R.string.history_invalid_date
        HistoryNotice.EMPTY_LIST -> R.string.history_empty_import
        HistoryNotice.FAILED -> R.string.history_failed
        HistoryNotice.DELETED -> R.string.history_deleted
        HistoryNotice.DELETE_UNSUPPORTED -> R.string.history_delete_unsupported
        HistoryNotice.FILE_SIZE -> R.string.archive_error_size
        HistoryNotice.FILE_VERSION -> R.string.archive_error_version
        HistoryNotice.FILE_READ -> R.string.archive_error_read
        HistoryNotice.FILE_WRITE -> R.string.archive_error_write
        HistoryNotice.RECOVERY -> R.string.archive_error_recovery
        HistoryNotice.PASSPHRASE -> R.string.archive_error_passphrase
        HistoryNotice.PROTECTION_LOST -> R.string.archive_protection_lost
        else -> R.string.history_failed
    })
}
