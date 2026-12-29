package io.theficos.usuals.ui.list

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.theficos.usuals.R
import io.theficos.usuals.ui.components.CheckRow

/** The browser's two choices before a list leaves as text: what is left here or everything, and whether stores and notes go with it. */
@Composable
internal fun ShareTextDialog(state: ListUiState, onShare: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val removed = state.swipeRemoval?.rows.orEmpty().map { it.id }.toSet()
    val all = state.packRows.filterNot { it.id in removed }.sortedBy { it.checked }
    val remaining = state.pending + state.deferred
    var entire by rememberSaveable { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_list)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (remaining.isNotEmpty() && remaining.size != all.size) {
                    ScopeRow(stringResource(R.string.share_scope_remaining, remaining.size), !entire) { entire = false }
                    ScopeRow(stringResource(R.string.share_scope_entire, all.size), entire) { entire = true }
                }
                CheckRow(stringResource(R.string.share_include_details), details, { details = it })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val rows = if (entire || remaining.isEmpty()) all else remaining
                onShare(rows.joinToString("\n") { shareLine(context, it, details) })
            }) { Text(stringResource(R.string.list_share)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.edit_cancel)) } })
}

@Composable
private fun ScopeRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioButton(selected, onClick = null)
        Text(label, Modifier.weight(1f))
    }
}
