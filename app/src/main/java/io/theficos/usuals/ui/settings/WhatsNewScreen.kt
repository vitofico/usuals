package io.theficos.usuals.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.theficos.usuals.R

internal const val LATEST_UPDATE = "natural-amounts"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WhatsNewScreen(onBack: () -> Unit, onFindListDensity: () -> Unit) {
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.whats_new_title), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.settings_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                UpdateEntry(R.string.whats_new_latest, R.string.whats_new_measures_title, R.string.whats_new_measures_body)
                UpdateEntry(null, R.string.whats_new_unsaved_title, R.string.whats_new_unsaved_body)
                HorizontalDivider()
                UpdateEntry(R.string.whats_new_earlier, R.string.whats_new_shortcut_title, R.string.whats_new_shortcut_body)
                UpdateEntry(null, R.string.whats_new_resume_title, R.string.whats_new_resume_body)
                UpdateEntry(null, R.string.whats_new_amount_title, R.string.whats_new_amount_body)
                UpdateEntry(null, R.string.whats_new_aegean_title, R.string.whats_new_aegean_body)
                UpdateEntry(null, R.string.whats_new_artwork_title, R.string.whats_new_artwork_body)
                UpdateEntry(null, R.string.whats_new_aubergine_title, R.string.whats_new_aubergine_body)
                UpdateEntry(null, R.string.whats_new_density_title, R.string.whats_new_density_body) {
                    TextButton(onClick = onFindListDensity) { Text(stringResource(R.string.whats_new_density_action)) }
                }
                UpdateEntry(null, R.string.whats_new_notifications_title, R.string.whats_new_notifications_body)
            }
        }
    }
}

@Composable
private fun UpdateEntry(section: Int?, title: Int, body: Int, action: @Composable () -> Unit = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (section != null) {
            Text(stringResource(section), Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
        action()
    }
}
