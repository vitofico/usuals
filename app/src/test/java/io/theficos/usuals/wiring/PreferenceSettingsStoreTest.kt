package io.theficos.usuals.wiring

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.auth.ProviderKind
import io.theficos.usuals.auth.ProviderSettings
import io.theficos.usuals.di.PreferenceSettingsStore
import io.theficos.usuals.ui.settings.AppSettings
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Each setting persists on its own, so no screen can write back what another one changed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PreferenceSettingsStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun a_phone_nobody_has_configured_reads_the_code_defaults() = runTest {
        assertThat(PreferenceSettingsStore(context).load()).isEqualTo(AppSettings())
    }

    @Test
    fun what_the_screen_changes_is_still_there_after_a_restart() = runTest {
        with(PreferenceSettingsStore(context)) {
            saveProvider(ProviderSettings.ollama(
                baseUrl = "http://10.0.2.2:11434/v1",
                model = "qwen3.8:27b-mlx",
                isLocal = true,
            ).copy(consentedHttpUrl = "http://10.0.2.2:11434/v1"))
            saveDailyCallCeiling(12)
            setAutomaticMatchingEnabled(true)
        }

        // A second instance, which is what the next launch builds.
        val reopened = PreferenceSettingsStore(context).load()

        assertThat(reopened.provider.consentedHttpUrl).isEqualTo(reopened.provider.baseUrl)
        assertThat(reopened.provider.kind).isEqualTo(ProviderKind.OLLAMA)
        assertThat(reopened.provider.model).isEqualTo("qwen3.8:27b-mlx")
        assertThat(reopened.dailyCallCeiling).isEqualTo(12)
        assertThat(reopened.automaticMatchingEnabled).isTrue()
    }

    @Test
    fun every_switch_is_off_by_default_answers_at_once_and_survives_a_restart() = runTest {
        val store = PreferenceSettingsStore(context)
        assertThat(store.load()).isEqualTo(AppSettings())
        for (enabled in listOf(true, false)) {
            store.setScanLookupEnabled(enabled)
            store.setBasketOverviewEnabled(enabled)
            store.setAutomaticMatchingEnabled(enabled)
            assertThat(store.scanLookup.value).isEqualTo(enabled)
            for (reader in listOf(store, PreferenceSettingsStore(context))) {
                assertThat(reader.scanLookupEnabled()).isEqualTo(enabled)
                assertThat(reader.basketOverviewEnabled()).isEqualTo(enabled)
                assertThat(reader.automaticMatchingEnabled()).isEqualTo(enabled)
            }
        }
    }

    @Test fun declined_capture_matches_survive_restart_and_stay_scoped_to_the_list() {
        val first = io.theficos.usuals.di.PreferenceCaptureMatchMemory(context)
        first.decline("groceries", "bananna", "banana")
        val reopened = io.theficos.usuals.di.PreferenceCaptureMatchMemory(context)
        assertThat(reopened.declined("groceries", "bananna", "banana")).isTrue()
        assertThat(reopened.declined("another-list", "bananna", "banana")).isFalse()
        assertThat(reopened.declined("groceries", "bananna", "bandana")).isFalse()
    }

    @Test
    fun release_notes_read_state_and_feature_discovery_persist_independently() = runTest {
        val store = PreferenceSettingsStore(context)
        assertThat(store.whatsNewSeen.value).isNull()
        store.markWhatsNewSeen("list-density-and-finish")
        assertThat(store.listDensityDiscovered.value).isFalse()
        store.markListDensityDiscovered()

        val reopened = PreferenceSettingsStore(context)
        assertThat(reopened.whatsNewSeen.value).isEqualTo("list-density-and-finish")
        assertThat(reopened.listDensityDiscovered.value).isTrue()
    }
}
