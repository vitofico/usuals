package io.theficos.usuals

import android.os.Debug
import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import io.theficos.usuals.data.local.HistoryRepository
import io.theficos.usuals.data.local.ItemRepository
import io.theficos.usuals.data.local.ListSelectionEntity
import io.theficos.usuals.data.local.LocalReplica
import io.theficos.usuals.data.local.UsualsDatabase
import io.theficos.usuals.model.NORMALIZER_VERSION
import io.theficos.usuals.model.ShoppingSnapshot
import io.theficos.usuals.sync.Intent
import io.theficos.usuals.sync.Member
import io.theficos.usuals.sync.Outcome
import io.theficos.usuals.sync.Person
import io.theficos.usuals.sync.Projection
import io.theficos.usuals.sync.Reducer
import io.theficos.usuals.sync.SharedList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong

/** Opt-in measurements, not timing assertions. Never opens the application's database or ServiceLocator. */
class ShoppingProfileDeviceTest {
    @Test fun syntheticEditsWithAnActiveShoppingObserver() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("profileQa") == "synthetic")
        runBlocking {
            for (purchases in listOf(100, 1000, 5000)) profile(purchases)
        }
    }

    private suspend fun profile(purchaseCount: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "shopping-profile-${UUID.randomUUID()}")
        check(directory.mkdir())
        val file = File(directory, "synthetic.db")
        val queries = AtomicLong()
        val purchaseReads = AtomicLong()
        val db = Room.databaseBuilder(context, UsualsDatabase::class.java, file.absolutePath)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            // Count callbacks only. Retaining SQL/bind arguments would distort heap and expose data in other fixtures.
            .setQueryCallback({ sql, _ ->
                queries.incrementAndGet()
                if (sql.startsWith("SELECT * FROM purchase WHERE")) purchaseReads.incrementAndGet()
            }, Executor { it.run() })
            .build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val updates = Channel<ShoppingSnapshot>(Channel.CONFLATED)
        var observer: kotlinx.coroutines.Job? = null
        try {
            var now = 1_800_000_000_000L
            val list = UUID.randomUUID().toString()
            val owner = Person(UUID.randomUUID().toString(), "Synthetic profile")
            val phases = mutableMapOf<String, MutableList<Long>>()
            val replica = LocalReplica(db, measure = { phase, duration -> phases.getOrPut(phase) { mutableListOf() }.add(duration) })
            val items = ItemRepository(db, clock = { now }, replica = replica)
            val history = HistoryRepository(db, items, clock = { now }, replica = replica)
            replica.accept(SharedList(list, 1, "owner", owner, listOf(Member(owner.id, owner.name, "owner")), fixture(purchaseCount, now)))
            db.listDao().select(ListSelectionEntity(listId = list))
            val sqlite = db.openHelper.writableDatabase
            sqlite.query("PRAGMA journal_mode").use { assertTrue(it.moveToFirst()); assertEquals("wal", it.getString(0)) }
            // Set the writer connection, so auto-checkpointing cannot hide the short window's WAL growth.
            db.withTransaction {
                sqlite.query("PRAGMA wal_autocheckpoint=0").use { while (it.moveToNext()) Unit }
            }
            sqlite.query("PRAGMA wal_checkpoint(TRUNCATE)").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            observer = scope.launch {
                try { history.observeShopping().collect { updates.send(it) } }
                catch (error: Throwable) { updates.close(error); throw error }
            }
            var current = withTimeout(30_000) { updates.receive() }
            assertEquals(list, current.listId)
            assertEquals(purchaseCount, current.history.purchases.size)
            assertEquals(30, current.items.size)
            val expectedHistory = current.history
            val target = current.items.first().id
            val commitNanos = mutableListOf<Long>()
            val observedNanos = mutableListOf<Long>()
            val wal = File(file.path + "-wal")
            var walBefore = 0L; var queryBefore = 0L; var purchaseReadsBefore = 0L
            var walPeak = 0L; var heapPeak = 0L; var nativePeak = 0L
            repeat(24) { iteration ->
                if (iteration == 4) {
                    phases.clear()
                    walBefore = wal.length(); queryBefore = queries.get(); purchaseReadsBefore = purchaseReads.get()
                }
                val row = current.items.first { it.id == target }
                val checked = !row.checked
                now++
                val started = System.nanoTime()
                items.setChecked(target, checked, row.version)
                val committed = System.nanoTime()
                current = withTimeout(30_000) {
                    var next = updates.receive()
                    while (next.listId != list || next.items.firstOrNull { it.id == target }?.checked != checked) next = updates.receive()
                    next
                }
                val observed = System.nanoTime()
                assertEquals(expectedHistory, current.history)
                if (iteration >= 4) {
                    commitNanos += committed - started; observedNanos += observed - started
                    phases.getOrPut("afterCommit") { mutableListOf() }.add(observed - committed)
                    walPeak = maxOf(walPeak, wal.length())
                    heapPeak = maxOf(heapPeak, Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory())
                    nativePeak = maxOf(nativePeak, Debug.getNativeHeapAllocatedSize())
                }
            }
            val queryDelta = queries.get() - queryBefore
            val purchaseReadDelta = purchaseReads.get() - purchaseReadsBefore
            val walAfter = wal.length()
            observer?.cancelAndJoin(); observer = null
            assertEquals(expectedHistory, history.snapshot())
            val optimistic = replica.projection(list)
            assertEquals(purchaseCount, optimistic.purchases.size)
            assertEquals(30, optimistic.rows.size)
            assertEquals(current.items.first { it.id == target }.checked,
                optimistic.rows.getValue(target.value).facts.getValue("checked").toString().toBooleanStrict())
            val timing = phases.entries.joinToString(" ") { (phase, samples) -> "${phase}P95Ms=${millis(samples, .95)}" }
            // Verify persisted edits with a fresh Room connection outside the measured interval.
            val pending = replica.pendingIntents(list, 100)
            assertTrue(pending.isNotEmpty())
            db.close()
            val reopened = Room.databaseBuilder(context, UsualsDatabase::class.java, file.absolutePath).build()
            try {
                val fresh = LocalReplica(reopened)
                val restored = ItemRepository(reopened, clock = { now }, replica = fresh)
                assertEquals(optimistic, fresh.projection(list))
                assertEquals(pending, fresh.pendingIntents(list, 100))
                assertEquals(expectedHistory, HistoryRepository(reopened, restored, clock = { now }, replica = fresh).snapshot())
            } finally { reopened.close() }
            Log.i("ShoppingProfileQA", "synthetic=true purchases=$purchaseCount activeRows=30 warmupEdits=4 measuredEdits=20 " +
                "commitP50Ms=${millis(commitNanos, .50)} commitP95Ms=${millis(commitNanos, .95)} " +
                "observerP50Ms=${millis(observedNanos, .50)} observerP95Ms=${millis(observedNanos, .95)} " +
                "roomQueries=$queryDelta purchaseQueries=$purchaseReadDelta walBeforeBytes=$walBefore walAfterBytes=$walAfter walPeakBytes=$walPeak " +
                "sampledJavaHeapPeakBytes=$heapPeak sampledNativeHeapPeakBytes=$nativePeak snapshotVerified=true $timing")
        } finally {
            observer?.cancelAndJoin()
            scope.cancel(); updates.cancel()
            if (db.isOpen) db.close()
            check(directory.deleteRecursively())
        }
    }

    private fun millis(values: List<Long>, percentile: Double): Double {
        val sorted = values.sorted()
        return sorted[(kotlin.math.ceil(sorted.size * percentile).toInt() - 1).coerceIn(sorted.indices)] / 1_000_000.0
    }

    private fun fixture(count: Int, now: Long): Projection {
        val trips = (0 until (count + 9) / 10).associate { trip ->
            "trip-$trip" to buildJsonObject { put("closedAt", now - (trip + 1L) * 86_400_000L) }
        }
        val purchases = (0 until count).associate { index ->
            val id = "purchase-$index"
            id to buildJsonObject {
                put("id", id); put("tripId", "trip-${index / 10}")
                put("key", "pantry item ${index % 80}"); put("name", "Pantry item ${index % 80}")
                put("quantity", "2.0"); put("unit", "PIECE"); put("boughtAt", now - (index / 10 + 1L) * 86_400_000L)
            }
        }
        val reducer = Reducer(NORMALIZER_VERSION)
        var projection = Projection(name = "Synthetic profile", trips = trips, purchases = purchases)
        repeat(30) { index ->
            val result = reducer.apply(projection, Intent("capture-$index", "synthetic-list", "capture", buildJsonObject {
                put("proposedId", "row-$index"); put("key", "grocery item $index"); put("name", "Grocery item $index")
                put("position", index.toDouble()); put("createdAt", now); put("updatedAt", now)
            }, normalizer = NORMALIZER_VERSION))
            assertEquals(Outcome.APPLIED, result.outcome)
            projection = result.projection
        }
        return projection
    }
}
