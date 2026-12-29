package io.theficos.usuals.ui.settings

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.theficos.usuals.auth.ProviderKind
import io.theficos.usuals.auth.ProviderSettings
import io.theficos.usuals.auth.SecretStore
import io.theficos.usuals.auth.UnusableModelKeyException
import io.theficos.usuals.di.KeystoreSecretStorePort
import io.theficos.usuals.llm.ModelCapabilities
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * What the settings screen does when the keystore will not answer.
 *
 * This is a regression test for a crash, not for a feature. `KeystoreSecretStore`
 * opens `AndroidKeyStore` and decrypts a master key, and on a device where that
 * is locked or restricted it throws. The throw happened inside a coroutine this
 * view model launched, with nothing above it to catch it, so it reached the
 * thread's handler and took the process down from a settings screen. It first
 * showed up as a test in a different class failing, because an uncaught
 * exception from one coroutine lands wherever the runtime is standing.
 *
 * The rule the tests below encode is that a keystore refusing to answer is
 * never rendered as an answer: not as "no key", and after a failed delete, not
 * as "key removed".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsKeyStateTest {

    private val dispatcher = StandardTestDispatcher()

    @Test fun `cached account stays visible while an offline identity refresh waits`() = runTest(dispatcher) {
        val pending = CompletableDeferred<Unit>()
        val summary = AccountSummary("usuals.example.org", "Vito")
        val subject = SettingsViewModel(scope = this, worker = dispatcher, accountSummary = { summary }, refreshAccount = { pending.await() })
        subject.refresh(); advanceUntilIdle()
        assertThat(subject.state.value.account).isEqualTo(summary)
        assertThat(subject.state.value.loaded).isTrue()
        pending.complete(Unit); advanceUntilIdle()
        assertThat(subject.state.value.account).isEqualTo(summary)
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** A store whose every method throws the way a locked keystore does. */
    private object LockedKeyStore : SecretStorePort {
        override suspend fun putModelKey(key: String): Unit = throw keyStoreFailure()

        override suspend fun clearModelKey(): Unit = throw keyStoreFailure()

        override suspend fun hasModelKey(): Boolean = throw keyStoreFailure()

        private fun keyStoreFailure() =
            java.security.KeyStoreException("AndroidKeyStore not found")
    }

    private class RecordingKeyStore(private var stored: String? = null) : SecretStorePort {
        var cleared: Boolean = false
            private set

        override suspend fun putModelKey(key: String) {
            stored = key
        }

        override suspend fun clearModelKey() {
            stored = null
            cleared = true
        }

        override suspend fun hasModelKey(): Boolean = stored != null
    }

    private fun viewModel(secrets: SecretStorePort, scope: TestScope) = SettingsViewModel(
        secrets = secrets,
        scope = scope,
        worker = dispatcher,
    )

    @Test
    fun `a keystore that will not answer is not reported as an empty one`() = runTest(dispatcher) {
        val subject = viewModel(LockedKeyStore, this)

        subject.refresh()
        advanceUntilIdle()

        assertThat(subject.state.value.apiKey).isEqualTo(KeyState.UNAVAILABLE)
        // The rest of the screen still loads. A keystore is not the settings.
        assertThat(subject.state.value.loaded).isTrue()
    }

    @Test
    fun `a key that could not be stored is not reported as stored`() = runTest(dispatcher) {
        val subject = viewModel(LockedKeyStore, this)

        subject.setApiKeyDraft("sk-whatever")
        subject.saveApiKey()
        advanceUntilIdle()

        assertThat(subject.state.value.apiKey).isEqualTo(KeyState.UNAVAILABLE)
    }

    @Test
    fun `a failed save still drops the draft rather than holding a secret`() = runTest(dispatcher) {
        val subject = viewModel(LockedKeyStore, this)

        subject.setApiKeyDraft("sk-whatever")
        subject.saveApiKey()
        advanceUntilIdle()

        assertThat(subject.state.value.apiKeyDraft).isEmpty()
    }

    @Test
    fun `a delete that threw does not claim the key is gone`() = runTest(dispatcher) {
        val subject = viewModel(LockedKeyStore, this)

        subject.clearApiKey()
        advanceUntilIdle()

        // Not ABSENT. The delete may have removed nothing, and saying otherwise
        // would tell someone their key is gone while it is still on the device.
        assertThat(subject.state.value.apiKey).isEqualTo(KeyState.UNAVAILABLE)
    }

    @Test
    fun `a working keystore still reports presence and absence`() = runTest(dispatcher) {
        val store = RecordingKeyStore(stored = "sk-existing")
        val subject = viewModel(store, this)

        subject.refresh()
        advanceUntilIdle()
        assertThat(subject.state.value.apiKey).isEqualTo(KeyState.PRESENT)

        subject.clearApiKey()
        advanceUntilIdle()
        assertThat(subject.state.value.apiKey).isEqualTo(KeyState.ABSENT)
        assertThat(store.cleared).isTrue()

        subject.setApiKeyDraft("sk-new")
        subject.saveApiKey()
        advanceUntilIdle()
        assertThat(subject.state.value.apiKey).isEqualTo(KeyState.PRESENT)
        assertThat(subject.state.value.apiKeyDraft).isEmpty()
    }
    @Test fun `returning to settings refreshes the account summary without discarding preferences`() = runTest(dispatcher) {
        var summary: AccountSummary? = null
        val subject = SettingsViewModel(scope = this, worker = dispatcher, accountSummary = { summary })
        subject.refresh(); advanceUntilIdle()
        subject.setScanLookup(true); advanceUntilIdle()
        summary = AccountSummary("usuals.example.org", "Vito")
        subject.refresh(); advanceUntilIdle()
        assertThat(subject.state.value.account).isEqualTo(summary)
        assertThat(subject.state.value.settings.scanLookupEnabled).isTrue()
        summary = null
        subject.refresh(); advanceUntilIdle()
        assertThat(subject.state.value.account).isNull()
    }

    @Test
    fun `testing the model saves the typed key first and stops when it cannot be stored`() = runTest(dispatcher) {
        for ((secrets, probes) in listOf(RecordingKeyStore() to 1, LockedKeyStore to 0)) {
            var probed = 0
            val subject = SettingsViewModel(secrets = secrets, scope = this, worker = dispatcher, modelProbe = {
                probed++
                assertThat(secrets.hasModelKey()).isTrue()
                error("no server in this test")
            })
            subject.setApiKeyDraft("sk-whatever")
            subject.probeModel()
            advanceUntilIdle()
            assertThat(probed).isEqualTo(probes)
            assertThat(subject.state.value.apiKeyDraft).isEmpty()
            assertThat(subject.state.value.apiKey).isEqualTo(if (probes == 1) KeyState.PRESENT else KeyState.UNAVAILABLE)
            assertThat(subject.state.value.modelProbe).isEqualTo(if (probes == 1) ProbeState.Broken else ProbeState.Idle)
        }
    }

    private val works = ModelCapabilities(reachable = true, supportsStructuredOutput = true, model = "fake")

    @Test
    fun `a test result goes away when the key it was made with changes`() = runTest(dispatcher) {
        for (change in listOf<SettingsViewModel.() -> Unit>({ setApiKeyDraft("sk-new"); saveApiKey() }, { clearApiKey() })) {
            val subject = SettingsViewModel(secrets = RecordingKeyStore("sk-old"), scope = this, worker = dispatcher, modelProbe = { works })
            subject.probeModel(); advanceUntilIdle()
            assertThat(subject.state.value.modelProbe).isEqualTo(ProbeState.Done(works))
            subject.change(); advanceUntilIdle()
            assertThat(subject.state.value.modelProbe).isEqualTo(ProbeState.Idle)
        }
    }

    @Test
    fun `a running test is not started twice and never reports on settings it did not see`() = runTest(dispatcher) {
        val answer = CompletableDeferred<ModelCapabilities>()
        var probes = 0
        val subject = SettingsViewModel(scope = this, worker = dispatcher, modelProbe = { probes++; answer.await() })
        subject.probeModel(); subject.probeModel(); advanceUntilIdle()
        assertThat(probes).isEqualTo(1)
        assertThat(subject.state.value.modelProbe).isEqualTo(ProbeState.Running)

        subject.setModelName("another-model")
        answer.complete(works); advanceUntilIdle()
        assertThat(subject.state.value.modelProbe).isEqualTo(ProbeState.Idle)

        subject.probeModel(); advanceUntilIdle()
        assertThat(subject.state.value.modelProbe).isEqualTo(ProbeState.Done(works))
    }

    @Test
    fun `a switch on one settings screen keeps what the other one changed`() = runTest(dispatcher) {
        val store = InMemorySettingsStore()
        val main = SettingsViewModel(store = store, scope = this, worker = dispatcher)
        val advanced = SettingsViewModel(store = store, scope = this, worker = dispatcher)
        main.refresh(); advanced.refresh(); advanceUntilIdle()

        advanced.setProviderKind(ProviderKind.OPENAI_COMPATIBLE)
        advanced.setBaseUrl("https://models.example.com/v1")
        advanced.setDailyCallCeiling(7)
        advanceUntilIdle()
        main.setAutomaticMatching(true); main.setScanLookup(true); main.setBasketOverview(true)
        advanceUntilIdle()

        val stored = store.load()
        assertThat(stored.provider.baseUrl).isEqualTo("https://models.example.com/v1")
        assertThat(stored.dailyCallCeiling).isEqualTo(7)
        assertThat(stored.automaticMatchingEnabled && stored.scanLookupEnabled && stored.basketOverviewEnabled).isTrue()

        main.refresh(); advanced.refresh(); advanceUntilIdle()
        assertThat(main.state.value.settings).isEqualTo(stored)
        assertThat(advanced.state.value.settings).isEqualTo(stored)
    }

    @Test
    fun `an edit made while the settings are read again is kept`() = runTest(dispatcher) {
        val store = InMemorySettingsStore()
        val subject = SettingsViewModel(store = store, scope = this, worker = dispatcher)
        subject.refresh(); advanceUntilIdle()
        subject.refresh(); subject.setModelName("typed-meanwhile"); subject.setDailyCallCeiling(3); advanceUntilIdle()
        assertThat(subject.state.value.settings.provider.model).isEqualTo("typed-meanwhile")
        assertThat(store.load()).isEqualTo(subject.state.value.settings)
    }

    @Test
    fun `a change that did not reach the disk is reported until one does`() = runTest(dispatcher) {
        var full = true
        val memory = InMemorySettingsStore()
        val subject = SettingsViewModel(scope = this, worker = dispatcher, store = object : SettingsStore by memory {
            override suspend fun saveProvider(provider: ProviderSettings) = if (full) throw IOException("full") else memory.saveProvider(provider)
        })
        subject.setModelName("first"); advanceUntilIdle()
        assertThat(subject.state.value.saveFailed).isTrue()
        full = false
        subject.setModelName("second"); advanceUntilIdle()
        assertThat(subject.state.value.saveFailed).isFalse()
        assertThat(memory.load().provider.model).isEqualTo("second")
    }

    @Test
    fun `the local label follows the address until the person decides otherwise`() = runTest(dispatcher) {
        val subject = SettingsViewModel(scope = this, worker = dispatcher)
        subject.setProviderKind(ProviderKind.OLLAMA)
        assertThat(subject.state.value.settings.provider.isLocal).isTrue()
        for ((address, local) in listOf("https://ollama.example.com" to false, "http://192.168.1.5:11434" to true, "https://10.example.com" to false)) {
            subject.setBaseUrl(address)
            assertWithMessage(address).that(subject.state.value.settings.provider.isLocal).isEqualTo(local)
        }
        subject.setIsLocal(true); subject.setModelName("other"); subject.setBaseUrl("https://10.example.com ")
        assertThat(subject.state.value.settings.provider.isLocal).isTrue()
        advanceUntilIdle()
    }

    @Test
    fun `a key the store refuses is reported at the field and the stored one stays`() = runTest(dispatcher) {
        val store = object : SecretStore {
            override fun putModelKey(key: String) = throw UnusableModelKeyException()
            override fun modelKey() = "sk-existing"
            override fun clear() = Unit
        }
        val subject = viewModel(KeystoreSecretStorePort { store }, this)
        subject.refresh(); advanceUntilIdle()
        subject.setApiKeyDraft("sk-kéy"); subject.saveApiKey(); advanceUntilIdle()
        assertThat(subject.state.value.apiKeyRefused).isTrue()
        assertThat(subject.state.value.apiKeyDraft).isEmpty()
        assertThat(subject.state.value.apiKey).isEqualTo(KeyState.PRESENT)
        subject.setApiKeyDraft("s")
        assertThat(subject.state.value.apiKeyRefused).isFalse()
    }
}
