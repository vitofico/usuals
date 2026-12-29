package io.theficos.usuals.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.theficos.usuals.R

/** Tells apart buttons that repeat on every card. The visible label comes first, so voice control still finds it. */
@Composable
internal fun Modifier.actionFor(label: String, subject: String): Modifier {
    val description = stringResource(R.string.action_for, label, subject)
    return semantics { contentDescription = description }
}
