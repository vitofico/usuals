package io.theficos.usuals.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** One option of a menu that holds a single choice. The current one is ticked, and a screen reader says so. */
@Composable
internal fun ChoiceMenuItem(label: String, current: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, onClick = onClick, modifier = Modifier.semantics { selected = current },
        trailingIcon = if (current) {{ Icon(Icons.Outlined.Check, null, Modifier.size(20.dp)) }} else null)
}
