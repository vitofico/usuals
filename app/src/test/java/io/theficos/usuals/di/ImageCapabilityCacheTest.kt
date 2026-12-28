package io.theficos.usuals.di

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.llm.*
import io.theficos.usuals.parse.ParsedItem
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ImageCapabilityCacheTest {
    @Test fun successful_probe_reuses_only_same_client_before_expiry() = runTest {
        var now = 0L; var calls = 0
        fun client() = object : LlmClient {
            override suspend fun probe() = ModelCapabilities(true, true, "fake", supportsImages = true).also { calls++ }
            override suspend fun probeImages() = probe()
            override suspend fun parseUtterance(utterance: String) = emptyList<ParsedItem>()
        }
        val first = client(); val other = client(); val cache = ImageCapabilityCache { now }
        assertThat(cache.requiredCalls(first)).isEqualTo(2)
        assertThat(cache.check(first) { false }).isNull()
        assertThat(calls).isEqualTo(0)
        cache.check(first) { true }
        assertThat(cache.requiredCalls(first)).isEqualTo(1)
        cache.check(first) { error("Cached probes spend no attempt") }
        assertThat(calls).isEqualTo(1)
        cache.check(other) { true }
        assertThat(calls).isEqualTo(2)
        now = 300001
        assertThat(cache.requiredCalls(other)).isEqualTo(2)
    }
}
