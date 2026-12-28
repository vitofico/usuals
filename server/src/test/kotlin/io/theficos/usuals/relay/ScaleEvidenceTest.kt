package io.theficos.usuals.relay

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.sync.*
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.lang.management.ManagementFactory
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import javax.sql.DataSource

/** Synthetic disposable-schema evidence only; timings are reports, never machine-dependent assertions. */
class ScaleEvidenceTest {
    @Test fun activityQueryCountIsConstantAcrossFeedSizesAndPreservesActorFiltering() = TestDatabase().use { database ->
        val queries = ConcurrentLinkedQueue<String>()
        val source = object : DataSource by database.pool {
            override fun getConnection(): Connection {
                val delegate = database.pool.connection
                return Proxy.newProxyInstance(Connection::class.java.classLoader, arrayOf(Connection::class.java)) { _, method, args ->
                    if (method.name == "prepareStatement") queries.add(args!![0] as String)
                    try { method.invoke(delegate, *(args ?: emptyArray())) } catch (error: InvocationTargetException) { throw error.targetException }
                } as Connection
            }
        }
        val db = Database(source); db.migrate()
        val identity = Identity.generate(); db.fence(identity.serverId, "scale")
        val f = RelayFixture(db, identity) { 1_800_000_000_000L }
        val alice = f.account("Synthetic owner"); val bob = f.account("Synthetic member")
        val lists = Lists(f.relay, f.web.config)
        val owner = AccountAccess(alice.id) {}; val member = AccountAccess(bob.id) {}
        val counts = mutableListOf<Int>()
        repeat(50) { index ->
            val list = uuid(); lists.create(owner, list, CreateList(Projection(name = "Synthetic $index")))
            lists.add(owner, list, AddMember(bob.id))
            lists.apply(owner, list, IntentBatch(listOf(capture(list))))
            if (index + 1 in listOf(1, 10, 50)) {
                queries.clear()
                val page = lists.changes(member, null, 100, includeActivity = true)
                counts += queries.size
                assertThat(page.lists).hasSize(index + 1)
                assertThat(page.lists.map { it.seq }).isInOrder()
                assertThat(page.lists.all { it.activity.single().kind == "items_added" && it.activity.single().count == 1 }).isTrue()
                val activityQueries = queries.count { it.startsWith("SELECT id,activity FROM list WHERE id=ANY") }
                assertThat(activityQueries).isEqualTo(1)
                assertThat(lists.changes(owner, null, 100, true).lists.all { it.activity.isEmpty() }).isTrue()
                queries.clear()
                assertThat(lists.changes(member, null, 100).lists.all { it.activity.isEmpty() }).isTrue()
                assertThat(queries.none { it.startsWith("SELECT id,activity") }).isTrue()
                queries.clear()
                val metrics = RelayMetrics(db)
                val scrapeStarted = System.nanoTime()
                repeat(10) { metrics.render() }
                assertThat(queries.count { it.startsWith("SELECT pg_database_size") }).isEqualTo(1)
                println("SCALE_STORAGE_SCRAPES lists=${index + 1} scrapes=10 probes=1 elapsedNanos=${System.nanoTime() - scrapeStarted}")
            }
        }
        assertThat(counts.distinct()).hasSize(1)
        println("SCALE_ACTIVITY_QUERY_COUNTS sizes=1,10,50 counts=${counts.joinToString(",")}")
    }

    @Test fun independentReadersCatchUpAfterNotifierLossAndRollbackDoesNotAdvanceCursor() = TestDatabase().use { database ->
        val db = database.db; db.migrate()
        val identity = Identity.generate(); db.fence(identity.serverId, "notifier-recovery")
        val f = RelayFixture(db, identity)
        val account = AccountAccess(f.account("Synthetic notifier").id) {}
        val first = Lists(f.relay, f.web.config); val second = Lists(f.relay, f.web.config)
        val list = uuid(); first.create(account, list, CreateList(Projection(name = "Durable feed")))
        val cursor = second.changes(account, null, 10).cursor
        database.pool.connection.use { c ->
            c.autoCommit = false
            c.execute("UPDATE list_counter SET seq=seq+1")
            c.rollback()
        }
        val rolledBack = second.changes(account, cursor, 10)
        assertThat(rolledBack.cursor).isEqualTo(cursor)
        assertThat(rolledBack.lists).isEmpty()
        first.apply(account, list, IntentBatch(listOf(capture(list))))
        // A notifier is only a wakeup hint: a new reader always resumes from durable state.
        val reconnected = Lists(f.relay, f.web.config).changes(account, cursor, 10)
        assertThat(reconnected.lists).hasSize(1)
        val repeated = second.changes(account, reconnected.cursor, 10)
        assertThat(repeated.lists).isEmpty()
        assertThat(repeated.reset).isFalse()
    }

    @Test fun profileCheckboxPayloadCpuAndIndependentListContention() {
        assumeTrue("Enable with -PscaleProfile=true against disposable PostgreSQL", java.lang.Boolean.getBoolean("usuals.scaleProfile"))
        TestDatabase().use { database ->
            val db = database.db; db.migrate()
            val identity = Identity.generate(); db.fence(identity.serverId, "scale")
            val f = RelayFixture(db, identity)
            val lists = Lists(f.relay, f.web.config)
            val account = AccountAccess(f.account("Synthetic profile").id) {}
            val bean = ManagementFactory.getThreadMXBean()
            for (size in listOf(1024, 100_000, 6 * 1024 * 1024)) {
                val list = uuid()
                lists.create(account, list, CreateList(syntheticProjection(size)))
                val inserted = lists.apply(account, list, IntentBatch(List(10) { capture(list) }))
                // ListView embeds already-encoded JSON. Read its content without rendering another copy.
                var projection = Wire.json.decodeFromString<Projection>(inserted.list.projection.jsonPrimitive.content)
                repeat(4) { iteration ->
                    val row = projection.rows.values.first()
                    val check = Intent(uuid(), list, "check", buildJsonObject {
                        put("target", row.id); put("expected", buildJsonObject { put("check", row.revisions["check"]?.let(::JsonPrimitive) ?: JsonNull) })
                        put("checked", iteration % 2 == 0); put("checkedAt", if (iteration % 2 == 0) JsonPrimitive(1000L + iteration) else JsonNull); put("updatedAt", 1000L + iteration)
                    })
                    val cpu = if (bean.isCurrentThreadCpuTimeSupported) bean.currentThreadCpuTime else 0L
                    val started = System.nanoTime()
                    val reply = lists.apply(account, list, IntentBatch(listOf(check)))
                    assertThat(reply.results.single().outcome).isEqualTo("applied")
                    val bytes = Wire.json.encodeToString(BatchView.serializer(), reply).toByteArray()
                    assertThat(bytes.size).isAtLeast(size)
                    val output = ByteArrayOutputStream(); GZIPOutputStream(output).use { it.write(bytes) }
                    println("SCALE_CHECKBOX targetBytes=$size iteration=$iteration rawBytes=${bytes.size} gzipBytes=${output.size()} wallNanos=${System.nanoTime() - started} cpuNanos=${if (bean.isCurrentThreadCpuTimeSupported) bean.currentThreadCpuTime - cpu else -1}")
                    projection = Wire.json.decodeFromString<Projection>(reply.list.projection.jsonPrimitive.content)
                }
                val batch = projection.rows.values.map { row -> Intent(uuid(), list, "check", buildJsonObject {
                    put("target", row.id); put("expected", buildJsonObject { put("check", row.revisions["check"]?.let(::JsonPrimitive) ?: JsonNull) })
                    put("checked", true); put("checkedAt", 2000L); put("updatedAt", 2000L)
                }) }
                val started = System.nanoTime()
                val reply = lists.apply(account, list, IntentBatch(batch))
                assertThat(reply.results.all { it.outcome == "applied" }).isTrue()
                val bytes = Wire.json.encodeToString(BatchView.serializer(), reply).toByteArray()
                val output = ByteArrayOutputStream(); GZIPOutputStream(output).use { it.write(bytes) }
                println("SCALE_CHECKBOX_BATCH targetBytes=$size intents=${batch.size} rawBytes=${bytes.size} gzipBytes=${output.size()} wallNanos=${System.nanoTime() - started}")
            }
            val pool = Executors.newFixedThreadPool(4)
            try {
                for (shared in listOf(false, true)) {
                    val ids = List(if (shared) 1 else 4) { uuid().also { lists.create(account, it, CreateList(Projection(name = "Contention"))) } }
                    val durations = ConcurrentLinkedQueue<Long>()
                    val sampling = java.util.concurrent.atomic.AtomicBoolean(true)
                    val lockSamples = ConcurrentLinkedQueue<Int>()
                    val sampleFailure = java.util.concurrent.atomic.AtomicReference<Throwable?>()
                    val sampler = Thread {
                        try {
                            while (sampling.get()) {
                                lockSamples.add(db.transaction { c -> c.query("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock' AND datname=current_database() AND query LIKE '%list_counter%'") { it.getInt(1) }.single() })
                                Thread.sleep(10)
                            }
                        } catch (error: Throwable) { sampleFailure.set(error) }
                    }.apply { isDaemon = true; start() }
                    val started = System.nanoTime()
                    val jobs = (0 until 4).map { worker -> pool.submit {
                        repeat(20) {
                            val before = System.nanoTime(); lists.apply(account, ids[worker % ids.size], IntentBatch(listOf(capture(ids[worker % ids.size]))))
                            durations.add(System.nanoTime() - before)
                        }
                    } }
                    try { jobs.forEach { it.get(60, TimeUnit.SECONDS) } }
                    finally { sampling.set(false); sampler.join(3000) }
                    assertThat(sampler.isAlive).isFalse()
                    sampleFailure.get()?.let { throw it }
                    val ordered = durations.sorted()
                    println("SCALE_CONTENTION shared=$shared writes=${ordered.size} wallNanos=${System.nanoTime() - started} p95Nanos=${ordered[(ordered.size * .95).toInt()]} sampledCounterWaitersMax=${lockSamples.maxOrNull() ?: 0} lockSamples=${lockSamples.size} heapBytes=${ManagementFactory.getMemoryMXBean().heapMemoryUsage.used}")
                }
            } finally { pool.shutdownNow() }
        }
    }

    private fun syntheticProjection(targetBytes: Int): Projection {
        // The reducer trims older purchases on the first edit. Keep the fixture within
        // retention so the measured response actually represents the requested size.
        val count = minOf(5_000, targetBytes / 300)
        val trips = (0 until (count + 9) / 10).associate { index ->
            "synthetic-trip-$index" to buildJsonObject { put("closedAt", 1000L + index) }
        }
        val purchases = (0 until count).associate { index ->
            val id = "synthetic-purchase-$index"
            id to buildJsonObject {
                put("id", id); put("tripId", "synthetic-trip-${index / 10}")
                put("key", "synthetic-${index % 500}"); put("name", "Synthetic pantry item ${index % 500}")
                put("boughtAt", 1000L + index); put("quantity", "2.0"); put("unit", "PIECE")
            }
        }
        val projection = Projection(name = "Synthetic", trips = trips, purchases = purchases)
        val encoded = Wire.json.encodeToString(Projection.serializer(), projection).toByteArray().size
        return projection.copy(preferences = mapOf("filler" to buildJsonObject { put("text", syntheticText((targetBytes - encoded).coerceAtLeast(0))) }))
    }

    private fun syntheticText(size: Int): String {
        val random = java.util.Random(42)
        return buildString(size + 100) {
            while (length < size) append("Synthetic grocery ${random.nextInt(100_000)} pantry ${random.nextInt(1000)} ")
        }.take(size)
    }

    private fun capture(list: String) = Intent(uuid(), list, "capture", buildJsonObject {
        put("proposedId", uuid()); put("key", uuid()); put("name", "Synthetic item"); put("position", 1.0)
    })
}
