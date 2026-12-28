package io.theficos.usuals.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.theficos.usuals.R
import io.theficos.usuals.di.SpeechPreferences
import io.theficos.usuals.ui.components.SectionCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun SpeechSettingsSection(preferences: SpeechPreferences) {
    val state by preferences.state.collectAsState()
    val scope = rememberCoroutineScope()
    var languages by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun save(localOnly: Boolean = state.localOnly, language: String = state.language) {
        scope.launch {
            try { withContext(Dispatchers.IO) { preferences.configure(localOnly, language) }; failed = false }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
        }
    }
    SectionCard {
        Text(stringResource(R.string.speech_settings_title), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(state.localOnly, role = Role.Switch,
            onValueChange = { save(localOnly = it) }), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.speech_local_only), Modifier.weight(1f))
            Switch(state.localOnly, null)
        }
        Text(stringResource(R.string.speech_local_help), style = MaterialTheme.typography.bodyMedium)
        Box {
            OutlinedButton(onClick = { languages = true }) {
                Text(stringResource(R.string.speech_language, if (state.language.isBlank()) stringResource(R.string.speech_device_language)
                    else Locale.forLanguageTag(state.language).getDisplayLanguage(Locale.forLanguageTag(state.language))))
            }
            DropdownMenu(languages, { languages = false }) {
                SpeechPreferences.LANGUAGES.forEach { language -> DropdownMenuItem(text = {
                    Text(if (language.isBlank()) stringResource(R.string.speech_device_language) else
                        Locale.forLanguageTag(language).getDisplayLanguage(Locale.forLanguageTag(language)))
                }, onClick = { languages = false; save(language = language) }) }
            }
        }
        if (failed) Text(stringResource(R.string.shopping_preferences_unavailable), color = MaterialTheme.colorScheme.error)
    }
}
