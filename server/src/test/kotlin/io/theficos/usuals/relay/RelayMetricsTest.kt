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
            StorageSample(100, 40, 3)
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

    @Test fun theBuildIsNamedAndCannotBreakTheMetricsText() {
        fun render(build: String?) = RelayMetrics(unavailable, storageProbe = { StorageSample(0, 0, 0) }, build = build).render()
        assertThat(render("v2026.12.29.1")).contains("usuals_build_info{version=\"v2026.12.29.1\"} 1\n")
        for (unusable in listOf(null, "", "a\"} 1\nother 2")) assertThat(render(unusable)).contains("usuals_build_info{version=\"unknown\"} 1\n")
    }

    @Test fun slowWriteAndQueueAreSeparateFromFastFeedWithFixedLabels() {
        val metrics = RelayMetrics(unavailable, storageProbe = { StorageSample(0, 0, 0) })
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

    @Test fun anUnexpectedFailureWritesItsTypeAndPlaceButNeverItsMessage() {
        var now = 0L; val lines = mutableListOf<String>()
        val log = FailureLog({ now }) { lines += it }
        fun fail() = log.record(IllegalStateException("private marker", java.sql.SQLException("private SQL", "08006")))
        fail()
        assertThat(lines.single()).matches("usuals_failure java\\.lang\\.IllegalStateException sqlstate=08006 at RelayMetricsTest\\.kt:\\d+")
        repeat(5) { fail() }
        assertThat(lines).hasSize(3)
        now = 60_000_000_000L; fail()
        assertThat(lines).hasSize(4)
        // A refused request or a client that hung up is not a fault.
        for (expected in listOf(RelayError("unavailable", 503), IllegalArgumentException("private input"), java.io.IOException("private address"))) log.record(expected)
        assertThat(lines).hasSize(4)
        assertThat(lines.joinToString()).doesNotContain("private")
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
        }
        val cancelled = kotlinx.coroutines.CancellationException("cancelled")
        assertThat(assertThrows(kotlinx.coroutines.CancellationException::class.java) { classifyFailure(cancelled) }).isSameInstanceAs(cancelled)
    }
}
