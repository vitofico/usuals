package io.theficos.usuals.relay

import com.sun.net.httpserver.HttpServer
import com.zaxxer.hikari.HikariDataSource
import java.lang.management.ManagementFactory
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicLong

/** Aggregate operator counters only. This listener must never be routed through public ingress. */
enum class OperationFamily { OTHER, IDENTITY, FEED, LIST_WRITE, AI }
enum class MailResult { SENT, RETRY, FAILED }
data class StorageSample(val databaseBytes: Long, val listBytes: Long, val queuedMail: Long)

class RelayMetrics(private val db: Database,
    private val clock: () -> Long = System::nanoTime,
    build: String? = null,
    private val storageProbe: () -> StorageSample = { db.transaction { c ->
        c.query("SELECT pg_database_size(current_database()),coalesce((SELECT sum(octet_length(projection)) FROM list),0),(SELECT count(*) FROM email_invitation WHERE delivery='queued')") {
            StorageSample(it.getLong(1), it.getLong(2), it.getLong(3))
        }.single()
    } },
) {
    private val build = build?.takeIf { Regex("[A-Za-z0-9._+-]{1,100}").matches(it) } ?: "unknown"
    val active = AtomicLong()
    /** Idle feed waits only, after the initial read releases its request slot. */
    val waiting = AtomicLong()
    private val requests = Duration()
    private val clientErrors = AtomicLong()
    private val serverErrors = AtomicLong()
    private val families = OperationFamily.entries.associateWith { Duration() }
    private val queue = Duration()
    private val payloadBounds = listOf(1024, 16384, 262144, 1048576, 8388608)
    private val payloadBuckets = payloadBounds.map { AtomicLong() }
    private val payloadCount = AtomicLong()
    private val payloadBytes = AtomicLong()
    private val providerErrors = AtomicLong()
    private val mail = MailResult.entries.associateWith { AtomicLong() }
    private var storage: StorageSample? = null
    private var lastProbe: Long? = null
    private var lastSuccess: Long? = null
    private var probeOk = false
    private var probeFailures = 0L
    private var probeNanos = 0L
    /** The AI provider failed although the request itself was answered. */
    fun providerFailed() { providerErrors.incrementAndGet() }
    fun mail(result: MailResult) { mail.getValue(result).incrementAndGet() }
    fun queueWait(nanos: Long) = queue.record(nanos)
    fun payload(bytes: Int) {
        require(bytes >= 0)
        payloadCount.incrementAndGet(); payloadBytes.addAndGet(bytes.toLong())
        payloadBounds.forEachIndexed { index, bound -> if (bytes <= bound) payloadBuckets[index].incrementAndGet() }
    }
    fun finished(status: Int, nanos: Long, family: OperationFamily = OperationFamily.OTHER) {
        families.getValue(family).record(nanos)
        requests.record(nanos)
        if (status in 400..499) clientErrors.incrementAndGet()
        if (status >= 500) serverErrors.incrementAndGet()
    }
    fun render(): String = buildString {
        appendLine("usuals_build_info{version=\"$build\"} 1")
        appendLine("usuals_requests_total ${requests.count.get()}")
        appendLine("usuals_request_client_errors_total ${clientErrors.get()}")
        appendLine("usuals_request_server_errors_total ${serverErrors.get()}")
        appendLine("usuals_requests_active ${active.get()}")
        appendLine("usuals_requests_waiting ${waiting.get()}")
        requests.render(this, "usuals_request_duration_seconds")
        families.forEach { (family, duration) -> duration.render(this, "usuals_operation_duration_seconds", "family=\"${family.name.lowercase(java.util.Locale.ROOT)}\"") }
        queue.render(this, "usuals_list_queue_wait_seconds")
        payloadBounds.forEachIndexed { index, bound -> appendLine("usuals_list_response_bytes_bucket{le=\"$bound\"} ${payloadBuckets[index].get()}") }
        appendLine("usuals_list_response_bytes_bucket{le=\"+Inf\"} ${payloadCount.get()}")
        appendLine("usuals_list_response_bytes_count ${payloadCount.get()}")
        appendLine("usuals_list_response_bytes_sum ${payloadBytes.get()}")
        appendLine("usuals_ai_provider_errors_total ${providerErrors.get()}")
        mail.forEach { (result, count) -> appendLine("usuals_invitation_mail_total{result=\"${result.name.lowercase(java.util.Locale.ROOT)}\"} ${count.get()}") }
        (db.source as? HikariDataSource)?.hikariPoolMXBean?.let {
            appendLine("usuals_jdbc_connections{state=\"active\"} ${it.activeConnections}")
            appendLine("usuals_jdbc_connections{state=\"idle\"} ${it.idleConnections}")
            appendLine("usuals_jdbc_waiting ${it.threadsAwaitingConnection}")
        }
        ManagementFactory.getMemoryMXBean().heapMemoryUsage.let {
            appendLine("usuals_heap_used_bytes ${it.used}")
            appendLine("usuals_heap_max_bytes ${it.max}")
        }
        append(storageMetrics())
    }
    /** Expensive totals are sampled at most once a minute, including after failed probes. */
    @Synchronized private fun storageMetrics(): String {
        val now = clock()
        if (lastProbe == null || now - requireNotNull(lastProbe) >= 60_000_000_000L) {
            lastProbe = now
            val started = clock()
            val result = runCatching(storageProbe)
            probeNanos = (clock() - started).coerceAtLeast(0)
            probeOk = result.isSuccess
            result.fold({ storage = it; lastSuccess = now }, { probeFailures++ })
        }
        return buildString {
            appendLine("usuals_storage_probe_ok ${if (probeOk) 1 else 0}")
            appendLine("usuals_storage_probe_failures_total $probeFailures")
            appendLine("usuals_storage_probe_duration_seconds ${probeNanos / 1_000_000_000.0}")
            appendLine("usuals_storage_sample_available ${if (storage == null) 0 else 1}")
            lastSuccess?.let { appendLine("usuals_storage_sample_age_seconds ${(now - it).coerceAtLeast(0) / 1_000_000_000.0}") }
            storage?.let { appendLine("usuals_database_bytes ${it.databaseBytes}"); appendLine("usuals_list_bytes ${it.listBytes}"); appendLine("usuals_invitation_mail_queued ${it.queuedMail}") }
        }
    }
    private class Duration {
        val count = AtomicLong()
        private val sum = AtomicLong()
        private val bounds = listOf(10L, 50L, 100L, 500L, 1000L, 2000L, 15000L)
        private val buckets = bounds.map { AtomicLong() }
        fun record(nanos: Long) {
            val value = nanos.coerceAtLeast(0)
            count.incrementAndGet(); sum.addAndGet(value)
            bounds.forEachIndexed { index, ms -> if (value <= ms * 1_000_000) buckets[index].incrementAndGet() }
        }
        fun render(out: StringBuilder, name: String, labels: String = "") {
            val prefix = if (labels.isEmpty()) "" else "$labels,"
            bounds.forEachIndexed { index, ms -> out.appendLine("${name}_bucket{${prefix}le=\"${ms / 1000.0}\"} ${buckets[index].get()}") }
            out.appendLine("${name}_bucket{${prefix}le=\"+Inf\"} ${count.get()}")
            val suffix = if (labels.isEmpty()) "" else "{$labels}"
            out.appendLine("${name}_count$suffix ${count.get()}")
            out.appendLine("${name}_sum$suffix ${sum.get() / 1_000_000_000.0}")
        }
    }

    fun listen(host: String, port: Int): HttpServer = HttpServer.create(InetSocketAddress(host, port), 4).also { server ->
        // HttpServer's default single dispatcher bounds scrapes without another worker pool.
        server.createContext("/") { exchange ->
            exchange.use {
                val ok = it.requestMethod == "GET" && it.requestURI.toString() == "/metrics"
                val bytes = (if (ok) render() else "unavailable\n").toByteArray()
                it.responseHeaders.set("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
                it.sendResponseHeaders(if (ok) 200 else 404, bytes.size.toLong())
                it.responseBody.use { output -> output.write(bytes) }
            }
        }
        server.start()
    }
}
