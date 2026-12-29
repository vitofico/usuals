package io.theficos.usuals.ui.components

import android.content.ActivityNotFoundException
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import io.theficos.usuals.R

/** False when no other app takes the request, as on a phone whose browser is disabled or a managed profile. */
internal fun opens(launch: () -> Unit): Boolean = try { launch(); true }
    catch (_: ActivityNotFoundException) { false }
    catch (_: SecurityException) { false }
    catch (_: IllegalArgumentException) { false } // How Compose's own link handler reports a missing app.

/** Opens links in the browser, or shows the address when this phone has nothing to open it with. */
@Composable
internal fun rememberLinkOpener(): (String) -> Unit {
    val handler = LocalUriHandler.current
    var unopened by remember { mutableStateOf<String?>(null) }
    unopened?.let { link ->
        AlertDialog(onDismissRequest = { unopened = null },
            text = { SelectionContainer { Text(stringResource(R.string.link_unavailable, link)) } },
            confirmButton = { TextButton(onClick = { unopened = null }) { Text(stringResource(android.R.string.ok)) } })
    }
    return { link -> if (!opens { handler.openUri(link) }) unopened = link }
}
