package io.theficos.usuals.di

import android.content.Context
import android.speech.RecognizerIntent
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.ui.list.SpeechRoute
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class SpeechPreferencesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    @Before fun clear() { check(context.getSharedPreferences("speech_preferences", Context.MODE_PRIVATE).edit().clear().commit()) }
    @Test fun `device-only mode never selects a system recognizer on an unsupported Android release`() {
        val preferences = SpeechPreferences(context)
        preferences.configure(localOnly = true)
        val source = AndroidSpeechSource(context, preferences)
        assertThat(source.route()).isEqualTo(SpeechRoute.UNAVAILABLE)
        assertThat(source.isAvailable()).isFalse()
        assertThat(SpeechPreferences(context).state.value.localOnly).isTrue()
    }
    @Test fun `shopping language is independent and can return to device default`() {
        val preferences = SpeechPreferences(context)
        val source = AndroidSpeechSource(context, preferences)
        preferences.configure(language = "it")
        assertThat(source.recognitionIntent().getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)).isEqualTo("it")
        assertThat(SpeechPreferences(context).state.value.language).isEqualTo("it")
        preferences.configure(language = "")
        assertThat(source.recognitionIntent().hasExtra(RecognizerIntent.EXTRA_LANGUAGE)).isFalse()
    }
}
