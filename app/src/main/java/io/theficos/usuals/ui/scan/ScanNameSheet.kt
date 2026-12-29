@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package io.theficos.usuals.ui.scan

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.theficos.usuals.R
import io.theficos.usuals.enrich.ProductType
import io.theficos.usuals.ui.QualityAttribution
import io.theficos.usuals.ui.ScoreStrip
import io.theficos.usuals.ui.list.categoryLabel
import io.theficos.usuals.ui.components.DisclosureSection
import io.theficos.usuals.ui.components.rememberLinkOpener
import kotlinx.coroutines.launch
import io.theficos.usuals.ui.components.announced

@Composable
fun ScanNameSheet(offer: ScanNameOffer, remaining: Int, busy: Boolean, onConfirm: (String, io.theficos.usuals.model.Quantity?) -> Unit, onSkip: () -> Unit, onSkipAll: () -> Unit,
    onEnableLookup: ((ScanNameDraft) -> Unit)? = null, onRetry: ((ScanNameDraft) -> Unit)? = null) {
    var name by rememberSaveable(offer.gtin.value) { mutableStateOf(offer.draft?.editedName ?: offer.name.orEmpty()) }
    var dirty by rememberSaveable(offer.gtin.value) { mutableStateOf(offer.draft?.editedName != null) }
    var amount by rememberSaveable(offer.gtin.value) { mutableStateOf(offer.draft?.amount.orEmpty()) }
    var unit by rememberSaveable(offer.gtin.value) { mutableStateOf(offer.draft?.unit ?: io.theficos.usuals.model.MeasureUnit.PIECE) }
    fun draft() = ScanNameDraft(name.takeIf { dirty }, amount, unit)
    var unitsOpen by remember { mutableStateOf(false) }
    val number = amount.replace(',', '.').toDoubleOrNull()
    val validAmount = amount.isBlank() || number?.let { it.isFinite() && it >= 0 } == true
    LaunchedEffect(offer.gtin, offer.name) { if (!dirty) name = offer.name.orEmpty() }
    val scroll = key(offer.gtin, offer.name, offer.problem) { rememberScrollState() }
    val openLink = rememberLinkOpener()
    var lookupExpanded by rememberSaveable(offer.gtin.value) { mutableStateOf(false) }
    var detailsExpanded by rememberSaveable(offer.gtin.value) { mutableStateOf(false) }
    val coroutines = rememberCoroutineScope()
    val saving by rememberUpdatedState(busy)
    // A new sheet for every offer: after a swipe the old one stays hidden, and the next offer with it.
    val sheet = key(offer.gtin) { rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !saving || it != SheetValue.Hidden }) }
    // The back key moves the sheet away without asking the state, so a sheet that stays is brought back.
    key(offer.gtin) { ModalBottomSheet(onDismissRequest = { if (busy) coroutines.launch { sheet.show() } else onSkip() }, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().imePadding()) {
          Column(Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(if (offer.name == null) R.string.scan_name_manual else R.string.scan_name_offer), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            OutlinedTextField(name, { name = it.take(160); dirty = true }, label = { Text(stringResource(R.string.edit_name)) },
                singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(amount, { amount = it }, singleLine = true, enabled = !busy,
                    label = { Text(stringResource(R.string.edit_quantity)) }, isError = !validAmount,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                    modifier = Modifier.weight(1f))
                Box { OutlinedButton(onClick = { unitsOpen = true }, enabled = !busy) { Text(stringResource(quantityUnitLabel(unit))) }
                    DropdownMenu(unitsOpen, { unitsOpen = false }) { io.theficos.usuals.model.MeasureUnit.entries.forEach { choice ->
                        DropdownMenuItem(text = { Text(stringResource(quantityUnitLabel(choice))) }, onClick = { unit = choice; unitsOpen = false })
                    } }
                }
            }
            offer.category?.let { Text(stringResource(R.string.scan_name_category, categoryLabel(it)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(stringResource(R.string.scan_name_barcode, offer.gtin.value), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            offer.problem?.let { problem ->
              if (problem == ScanNameProblem.LOOKUP_DISABLED) {
                DisclosureSection(stringResource(R.string.quiet_scan_lookup), lookupExpanded, { lookupExpanded = it }) {
                    Text(stringResource(R.string.scan_name_disabled), style = MaterialTheme.typography.bodyMedium)
                    if (onEnableLookup != null) OutlinedButton(onClick = { onEnableLookup(draft()) }, enabled = !busy) {
                        Text(stringResource(R.string.scan_name_enable))
                    }
                }
              } else {
                Text(stringResource(when (problem) {
                    ScanNameProblem.LOOKUP_DISABLED -> R.string.scan_name_disabled
                    ScanNameProblem.NOT_FOUND -> R.string.scan_name_not_found
                    ScanNameProblem.NOT_FOOD -> R.string.product_not_food
                    ScanNameProblem.UNAVAILABLE -> R.string.scan_name_unavailable
                    ScanNameProblem.RATE_LIMITED -> R.string.scan_name_rate_limited
                    ScanNameProblem.RESTRICTED -> R.string.scan_name_restricted
                }, stringResource(R.string.app_name)), style = MaterialTheme.typography.bodyMedium)
                if (problem in setOf(ScanNameProblem.UNAVAILABLE, ScanNameProblem.RATE_LIMITED) && onRetry != null) {
                    TextButton(onClick = { onRetry(draft()) }, enabled = !busy) { Text(stringResource(R.string.scan_name_retry)) }
                }
              }
            }
            offer.quality?.let { quality ->
                DisclosureSection(stringResource(R.string.product_details), detailsExpanded, { detailsExpanded = it }) {
                    quality.brands?.let { Text(stringResource(R.string.product_brand, it)) }
                    quality.packageSize?.let { Text(stringResource(R.string.product_pack, it)) }
                    if (quality.productType == ProductType.FOOD) ScoreStrip(quality)
                }
            }
            if (offer.fromOff) TextButton(onClick = { openLink("https://world.openfoodfacts.org/product/${offer.gtin.value}") }) { QualityAttribution() }
            Spacer(Modifier.height(4.dp))
          }
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          if (offer.addFailed) Text(stringResource(R.string.history_failed), color = MaterialTheme.colorScheme.error,
              modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp).announced())
          FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
              horizontalArrangement = Arrangement.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (remaining > 1) TextButton(onClick = onSkipAll, enabled = !busy) { Text(stringResource(R.string.scan_name_skip_all)) }
                TextButton(onClick = onSkip, enabled = !busy) { Text(stringResource(R.string.scan_name_skip)) }
                Button(onClick = { onConfirm(name.trim(), number?.let { io.theficos.usuals.model.Quantity(it, unit) }) }, enabled = name.any(Char::isLetter) && validAmount && !busy) { Text(stringResource(R.string.scan_name_confirm)) }
          }
        }
    } }
}

private fun quantityUnitLabel(unit: io.theficos.usuals.model.MeasureUnit): Int = when (unit) {
    io.theficos.usuals.model.MeasureUnit.PIECE -> R.string.unit_pieces
    io.theficos.usuals.model.MeasureUnit.GRAM -> R.string.unit_gram
    io.theficos.usuals.model.MeasureUnit.KILOGRAM -> R.string.unit_kilogram
    io.theficos.usuals.model.MeasureUnit.MILLILITRE -> R.string.unit_millilitre
    io.theficos.usuals.model.MeasureUnit.LITRE -> R.string.unit_litre
    io.theficos.usuals.model.MeasureUnit.PACK -> R.string.unit_pack
}
