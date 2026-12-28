package io.theficos.usuals.di

import io.theficos.usuals.llm.LlmClient
import io.theficos.usuals.llm.ModelCapabilities
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Only successful image probes are reused, for the same configured client. */
internal class ImageCapabilityCache(private val clock: () -> Long = android.os.SystemClock::elapsedRealtime) {
    private var client: LlmClient? = null
    private var verifiedAt = 0L
    private var capability: ModelCapabilities? = null
    private val lock = Mutex()
    private fun cached(candidate: LlmClient): Boolean = client === candidate && capability != null && clock() - verifiedAt in 0L..300_000L
    fun requiredCalls(candidate: LlmClient): Int = if (cached(candidate)) 1 else 2
    suspend fun check(candidate: LlmClient, beforeCall: () -> Boolean): ModelCapabilities? = lock.withLock {
        if (cached(candidate)) return@withLock capability
        if (!beforeCall()) return@withLock null
        val result = candidate.probeImages()
        if (result.reachable && result.supportsImages && result.supportsStructuredOutput) {
            client = candidate; capability = result; verifiedAt = clock()
        }
        result
    }
}
