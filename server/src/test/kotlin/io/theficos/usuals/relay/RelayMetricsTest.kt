package io.theficos.usuals.relay

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.lang.reflect.Proxy
import javax.sql.DataSource

class RelayMetricsTest {
    private val unavailable = Database(Proxy.newProxyInstance(DataSource::class.java.classLoader, arrayOf(DataSource::class.java)) { _, _, _ ->
        error("unexpected_database_access")
    } as DataSource)

    @Test fun scrapesReuseStorageSampleAndExposeStalenessAfterFailure() {
        var now = 0L; var probes = 0; var fails = false
        val metrics = RelayMetrics(unavailable, { now }) {
            probes++
            if (fails) error("private diagnostic")
            100L to 40L
        }
        assertThat(metrics.render()).contains("usuals_list_bytes 40")
        now = 30_000_000_000L
        assertThat(metrics.render()).contains("usuals_storage_sample_age_seconds 30.0")
        assertThat(probes).isEqualTo(1)
        fails = true; now = 60_000_000_000L
        val failed = metrics.render()
        assertThat(failed).contains("usuals_storage_probe_ok 0")
        assertThat(failed).contains("usuals_storage_probe_failures_total 1")
        assertThat(failed).contains("usuals_storage_sample_age_seconds 60.0")
        assertThat(failed).contains("usuals_list_bytes 40")
        assertThat(failed).doesNotContain("private diagnostic")
        metrics.render(); assertThat(probes).isEqualTo(2)
        fails = false; now = 120_000_000_000L
        assertThat(metrics.render()).contains("usuals_storage_sample_age_seconds 0.0")
    }

    @Test fun slowWriteAndQueueAreSeparateFromFastFeedWithFixedLabels() {
        val metrics = RelayMetrics(unavailable, storageProbe = { 0L to 0L })
        metrics.finished(200, 2_000_000_000, OperationFamily.LIST_WRITE)
        metrics.finished(200, 1_000_000, OperationFamily.FEED)
        metrics.queueWait(500_000_000); metrics.payload(2048)
        val output = metrics.render()
        assertThat(output).contains("usuals_operation_duration_seconds_sum{family=\"list_write\"} 2.0")
        assertThat(output).contains("usuals_operation_duration_seconds_sum{family=\"feed\"} 0.001")
        assertThat(output).contains("usuals_list_queue_wait_seconds_sum 0.5")
        assertThat(output).contains("usuals_list_response_bytes_bucket{le=\"16384\"} 1")
        assertThat(output).contains("usuals_list_response_bytes_sum 2048")
    }

    @Test fun wireAndMetricsUseOneRedactedFailureClassifier() {
        for ((error, expected) in listOf(
            RelayError("rate_limited", 429) to (429 to "rate_limited"),
            io.theficos.usuals.sync.WireTooLarge() to (413 to "too_large"),
            IllegalArgumentException("private input") to (400 to "invalid"),
            java.nio.BufferUnderflowException() to (400 to "invalid"),
            java.sql.SQLException("private SQL", "23505") to (400 to "invalid"),
            java.sql.SQLException("private SQL", "08006") to (503 to "unavailable"),
            IllegalStateException("private state") to (503 to "unavailable"),
        )) {
            val classified = classifyFailure(error)
            assertThat(classified.status to classified.code).isEqualTo(expected)
            assertThat(classified.response().retryAfterSeconds).isEqualTo(if (expected.first == 429) 60 else null)
        }
        val cancelled = kotlinx.coroutines.CancellationException("cancelled")
        assertThat(assertThrows(kotlinx.coroutines.CancellationException::class.java) { classifyFailure(cancelled) }).isSameInstanceAs(cancelled)
    }
}
