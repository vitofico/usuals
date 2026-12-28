package io.theficos.usuals.di

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SpeechSettings(val localOnly: Boolean = false, val language: String = "")

/** Device preferences stay independent of display language and shared shopping data. */
class SpeechPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("speech_preferences", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(SpeechSettings(preferences.getBoolean("local_only", false),
        preferences.getString("language", "").orEmpty().takeIf { it in LANGUAGES }.orEmpty()))
    val state = mutable.asStateFlow()
    fun configure(localOnly: Boolean = state.value.localOnly, language: String = state.value.language) {
        require(language in LANGUAGES)
        check(preferences.edit().putBoolean("local_only", localOnly).putString("language", language).commit())
        mutable.value = SpeechSettings(localOnly, language)
    }
    companion object { val LANGUAGES = listOf("", "en", "es", "it", "fr", "de") }
}
