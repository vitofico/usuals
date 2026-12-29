package io.theficos.usuals.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import io.theficos.usuals.R
import kotlinx.coroutines.launch

/**
 * A sheet that stays while it holds [unsaved] work: a swipe, the back key or a tap outside calls [onAsk] and only
 * without such work [onDismiss].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnsavedSheet(unsaved: Boolean, onAsk: () -> Unit, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val losing by rememberUpdatedState(unsaved)
    val ask by rememberUpdatedState(onAsk)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { next ->
        (next != SheetValue.Hidden || !losing).also { allowed -> if (!allowed) ask() }
    })
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = {
        // The back key moves the sheet away before it asks anyone, so it has to come back.
        if (losing) { ask(); scope.launch { sheet.show() } } else onDismiss()
    }, sheetState = sheet, content = content)
}

@Composable
internal fun DiscardDialog(onKeep: () -> Unit, onDiscard: () -> Unit) = AlertDialog(onDismissRequest = onKeep,
    title = { Text(stringResource(R.string.draft_discard_title)) },
    text = { Text(stringResource(R.string.draft_discard_help)) },
    confirmButton = { TextButton(onClick = onDiscard) { Text(stringResource(R.string.draft_discard)) } },
    dismissButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.draft_keep_editing)) } })
