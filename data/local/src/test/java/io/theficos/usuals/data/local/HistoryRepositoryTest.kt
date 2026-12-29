package io.theficos.usuals.data.local

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.*
import io.theficos.usuals.parse.ParsedItem
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.yield
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HistoryRepositoryTest {
    private lateinit var database: UsualsDatabase
    private lateinit var items: ItemRepository
    private lateinit var history: HistoryRepository
    private var now = 1_700_000_000_000L
    private val ids = AtomicInteger()
    private fun id() = "id-${ids.incrementAndGet()}"
    private fun database() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(), UsualsDatabase::class.java,
    ).allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }
        .addCallback(object : androidx.room.RoomDatabase.Callback() {
            override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) { initializeLocalList(db, LOCAL_LIST_ID) }
        }).build()

    @Before fun setUp() {
        database = database()
        items = ItemRepository(database, { now }, ::id)
        history = HistoryRepository(database, items, { now }, ::id)
    }
    @After fun tearDown() = database.close()

    @Test fun `legacy aliases named schema and old blank purchase keys can be recovered`() = runTest {
        val legacy = """{"formatVersion":1,"aliases":[{"fromKey":"schema","toKey":"notebook"}],
            "trips":[{"id":"shop","closedAt":8}],
            "purchases":[{"id":"old","tripId":"shop","name":"🥛","key":"","boughtAt":7}]}"""
        history.previewJson(legacy)
        history.importJson(legacy)
        history.importJson(legacy)
        assertThat(history.snapshot().aliases.single().toKey).isEqualTo("notebook")
        assertThat(history.snapshot().purchases.single().key).isEqualTo("legacy-purchase:old")
    }

    @Test fun `long purchase keys survive an archive alongside other lists`() = runTest {
        val keys = listOf(500, 501, 1000).map { "x".repeat(it) }
        val original = database.listDao().selected()
        history.importPast(keys.map { ParsedItem(it) }, now)
        ListRepository(database).create("Second")
        items.add(ParsedItem("Bread"))
        val archive = history.exportJson()
        val second = database()
        try {
            val restored = HistoryRepository(second, ItemRepository(second))
            restored.previewJson(archive)
            restored.importJson(archive)
            assertThat(restored.snapshot(original).purchases.map { it.key }).containsExactlyElementsIn(keys)
            assertThat(second.listDao().all().any { it.name == "Second" }).isTrue()
        } finally { second.close() }
    }

    @Test fun `immediate undo restores old checked rows evicted at finish`() = runTest {
        val scope = database.listDao().selected()
        database.historyDao().insertTrip(TripEntity("newer", now + 100, scope))
        database.historyDao().insertPurchases((1..5000).map { PurchaseEntity("bought-$it", "newer", "milk",
            "Milk", boughtAt = now + it, listId = scope) })
        items.setChecked(items.add(ParsedItem("Tea")), true)
        val old = requireNotNull(history.finish())
        assertThat(old.count).isEqualTo(1)
        assertThat(old.agedOut).isEqualTo(1)
        assertThat(history.snapshot().purchases).hasSize(5000)
        assertThat(history.undo(old.trip.id)).isTrue()
        assertThat(items.items().single().name).isEqualTo("Tea")
        now += 10_000
        items.setChecked(items.add(ParsedItem("Bread")), true)
        val mixed = requireNotNull(history.finish())
        assertThat(mixed.count).isEqualTo(2)
        assertThat(mixed.agedOut).isEqualTo(1)
        assertThat(history.undo(mixed.trip.id)).isTrue()
        assertThat(items.items().map { it.name }).containsExactly("Tea", "Bread")
        assertThat(items.items().all { it.checked }).isTrue()
    }

    @Test fun `retained empty trips and a second list round trip after purchase compaction`() = runTest {
        val first = database.listDao().selected()
        database.historyDao().insertTrip(TripEntity("oldest", 0, first))
        database.historyDao().insertTrip(TripEntity("retained", 10, first))
        database.historyDao().insertPurchases((1..5000).map { PurchaseEntity("bought-$it", "retained", "milk", "Milk", boughtAt = it.toLong(), listId = first) })
        val other = ListRepository(database) { "second" }.create("Second")
        items.add(ParsedItem("Bread"))
        val archive = history.exportJson()
        val destination = database()
        try {
            val restored = HistoryRepository(destination, ItemRepository(destination))
            restored.importJson(archive)
            val snapshot = restored.snapshot(first)
            assertThat(snapshot.trips.map { it.id }).containsExactly("oldest", "retained")
            assertThat(snapshot.purchases).hasSize(5000)
            assertThat(destination.itemDao().active(listId = other).single().name).isEqualTo("Bread")
        } finally { destination.close() }
    }

    @Test fun `one hundred and one lists and archived state round trip`() = runTest {
        database.withTransaction {
            repeat(101) { index -> database.listDao().insert(ListEntity("list-$index", "List $index", archived = index == 0)) }
        }
        val archive = history.exportJson()
        val destination = database()
        try {
            HistoryRepository(destination, ItemRepository(destination)).importJson(archive)
            assertThat(destination.listDao().find("list-0")!!.archived).isTrue()
            assertThat(destination.listDao().all().map { it.id }).containsAtLeastElementsIn((0..100).map { "list-$it" })
        } finally { destination.close() }
    }

    @Test fun `an eleven MiB shopping payload uses the same export and import limit`() = runTest {
        val first = database.listDao().selected()
        val second = ListRepository(database) { "large-second" }.create("Second")
        val raw = "x".repeat(8000)
        database.withTransaction {
            for (scope in listOf(first, second)) repeat(700) { index ->
                database.itemDao().insert(ItemEntity("$scope-$index", raw, "Item $index", "item $index",
                    createdAt = 1, updatedAt = 1, listId = scope))
            }
        }
        val archive = history.exportJson()
        assertThat(archive.toByteArray().size).isGreaterThan(11 * 1024 * 1024)
        val destination = database()
        try {
            HistoryRepository(destination, ItemRepository(destination)).importJson(archive)
            assertThat(destination.itemDao().active(listId = first)).hasSize(700)
            assertThat(destination.itemDao().active(listId = second)).hasSize(700)
        } finally { destination.close() }
    }

    @Test fun `dated import operation is idempotent and preview does not write`() = runTest {
        history.importPast(listOf(ParsedItem("milk")), 10, "operation")
        history.importPast(listOf(ParsedItem("milk")), 10, "operation")
        assertThat(history.snapshot().purchases).hasSize(1)
        val archive = history.exportJson()
        val before = database.listDao().all()
        val preview = history.previewJson(archive)
        assertThat(preview.skipped).isEqualTo(1)
        assertThat(database.listDao().all()).isEqualTo(before)
        assertThat(history.exportJson()).isEqualTo(archive)
    }

    @Test fun `finish records final state once and preserves each check date`() = runTest {
        val milk = items.add(ParsedItem("milk", Quantity(1.0, MeasureUnit.LITRE)))
        val bread = items.add(ParsedItem("bread"))
        items.setChecked(milk, true)
        val checkedAt = now
        now += 86_400_000L
        items.setChecked(milk, true)
        items.edit(milk, "oat milk", Quantity(1.0, MeasureUnit.LITRE), emptyList())
        items.setQuantity(milk, Quantity(2.0, MeasureUnit.LITRE))
        items.setChecked(bread, true)
        val breadAt = now
        now += 1_000
        val finished = history.finish()!!
        assertThat(finished.count).isEqualTo(2)
        assertThat(history.finish()).isNull()
        val purchases = history.snapshot().purchases.associateBy { it.id }
        assertThat(purchases.keys).containsExactly(milk, bread)
        assertThat(purchases[milk]!!.name).isEqualTo("oat milk")
        assertThat(purchases[milk]!!.quantity).isEqualTo(Quantity(2.0, MeasureUnit.LITRE))
        assertThat(purchases[milk]!!.boughtAt).isEqualTo(checkedAt)
        assertThat(purchases[bread]!!.boughtAt).isEqualTo(breadAt)
        assertThat(history.snapshot().trips).hasSize(1)
        assertThat(items.items()).isEmpty()
    }

    @Test fun `undo restores the exact list and removes the trip and its purchases`() = runTest {
        val milk = items.add(ParsedItem("milk"))
        items.add(ParsedItem("bread"))
        items.setChecked(milk, true)
        val before = items.items()
        now += 1000
        val finished = history.finish()!!
        assertThat(items.items().map { it.name }).containsExactly("bread")
        assertThat(history.undo(finished.trip.id)).isTrue()
        assertThat(history.undo(finished.trip.id)).isFalse()
        assertThat(items.items()).containsExactlyElementsIn(before).inOrder()
        assertThat(history.snapshot().purchases).isEmpty()
        assertThat(history.snapshot().trips).isEmpty()
    }

    @Test fun `unchecking clears the timestamp and rechecking starts a new one`() = runTest {
        val milk = items.add(ParsedItem("milk"))
        items.setChecked(milk, true)
        now += 1000
        items.setChecked(milk, false)
        assertThat(items.find(milk)!!.checkedAt).isNull()
        now += 1000
        items.setChecked(milk, true)
        assertThat(items.find(milk)!!.checkedAt).isEqualTo(now)
    }

    @Test fun `delete removes finished and imported shops without changing the active list`() = runTest {
        database.listDao().update(ListEntity(LOCAL_LIST_ID, "Groceries"))
        val milk = items.add(ParsedItem("milk"))
        items.setChecked(milk, true)
        val finished = history.finish()!!
        val imported = history.importPast(listOf(ParsedItem("eggs")), now - 1000)!!
        items.add(ParsedItem("bread"))
        val current = items.items()
        val scope = database.listDao().selected()
        val archive = history.exportJson()
        assertThat(history.deleteTrip(finished.trip.id, scope)).isTrue()
        assertThat(history.undo(finished.trip.id)).isFalse()
        assertThat(history.snapshot().trips.map { it.id }).containsExactly(imported.trip.id)
        assertThat(history.snapshot().purchases.map { it.name }).containsExactly("eggs")
        assertThat(items.items()).isEqualTo(current)
        history.importJson(archive)
        assertThat(history.snapshot().trips.map { it.id }).containsExactly(imported.trip.id)
        assertThat(history.deleteTrip(imported.trip.id, scope)).isTrue()
        assertThat(history.snapshot().trips).isEmpty()
        assertThat(history.snapshot().purchases).isEmpty()
        assertThat(items.items()).isEqualTo(current)
        assertThat(history.exportJson()).doesNotContain("\"tripId\"")
    }

    @Test fun `delete pins the displayed list and cannot remove a shop after switching lists`() = runTest {
        val imported = history.importPast(listOf(ParsedItem("eggs")), now)!!
        val source = database.listDao().selected()
        database.listDao().insert(ListEntity("other", "Other"))
        ListRepository(database).select("other")
        assertThat(history.deleteTrip(imported.trip.id, source)).isFalse()
        assertThat(history.snapshot(source).trips).hasSize(1)
        assertThat(history.snapshot().trips).isEmpty()
    }

    @Test fun `removal records no purchase and finish reaps old tombstones`() = runTest {
        val deleted = items.add(ParsedItem("deleted"))
        items.delete(deleted)
        now += ItemRepository.FORTNIGHT_MILLIS + 1
        val milk = items.add(ParsedItem("milk"))
        items.setChecked(milk, true)
        history.finish()
        assertThat(database.itemDao().find(deleted.value)).isNull()
        assertThat(history.snapshot().purchases.map { it.name }).containsExactly("milk")
    }

    @Test fun `a dated pasted list is history and never adds living rows`() = runTest {
        val date = now - 30 * 86_400_000L
        history.importPast(listOf(ParsedItem("milk", Quantity.pieces(2)), ParsedItem("bread")), date)
        assertThat(items.items()).isEmpty()
        assertThat(history.snapshot().purchases.map { it.boughtAt }).containsExactly(date, date)
        assertThat(history.snapshot().trips.single().closedAt).isEqualTo(date)
    }

    @Test fun `all shopping data round trips to a separate database and reimport is idempotent`() = runTest {
        val milk = items.add(ParsedItem("milk"), gtin = Gtin.parse("4006381333931"))
        items.setChecked(milk, true)
        history.finish()
        items.add(ParsedItem("bread"))
        history.savePreference(ItemPreference("milk", "DAIRY", repeatEveryDays = 21))
        history.saveAlias(ItemAlias("whole milk", "milk"))
        val exported = history.exportJson()
        assertThat(Json.parseToJsonElement(exported).jsonObject.keys).containsExactly(
            "formatVersion", "lists", "selectedListId", "items", "trips", "purchases", "preferences", "aliases",
        )
        val second = database()
        try {
            val secondItems = ItemRepository(second, { now }, ::id)
            val secondHistory = HistoryRepository(second, secondItems, { now }, ::id)
            secondHistory.importJson(exported)
            secondHistory.importJson(exported)
            assertThat(secondHistory.snapshot()).isEqualTo(history.snapshot())
            assertThat(secondItems.items()).isEqualTo(items.items())
            assertThat(second.historyDao().allItems()).isEqualTo(database.historyDao().allItems())
            assertThat(second.qualityDao().size()).isEqualTo(0)
        } finally { second.close() }
    }

    @Test fun `importing into an archived list leaves the selection on a list that is not archived`() = runTest {
        val source = database()
        try {
            source.listDao().insert(ListEntity("kept", "Kept")); source.listDao().select(ListSelectionEntity(listId = "kept"))
            val sourceItems = ItemRepository(source, { now }, ::id)
            sourceItems.add(ParsedItem("milk"))
            val exported = HistoryRepository(source, sourceItems, { now }, ::id).exportJson()
            database.listDao().insert(ListEntity("current", "Current")); database.listDao().insert(ListEntity("kept", "Kept", archived = true))
            database.listDao().select(ListSelectionEntity(listId = "current"))
            history.importJson(exported)
            assertThat(database.listDao().selected()).isEqualTo("current")
            assertThat(database.listDao().find("kept")!!.archived).isTrue()
            assertThat(database.historyDao().allItems("kept")).hasSize(1)
        } finally { source.close() }
    }

    @Test fun `an old live-list export cannot resurrect a purchase after its tombstone was reaped`() = runTest {
        val milk = items.add(ParsedItem("milk"))
        val oldExport = history.exportJson()
        items.setChecked(milk, true)
        history.finish()
        now += ItemRepository.FORTNIGHT_MILLIS + 1
        items.reap()
        history.importJson(oldExport)
        assertThat(items.items()).isEmpty()
        assertThat(history.snapshot().purchases).hasSize(1)
    }

    @Test fun `invalid imported data makes no partial writes`() = runTest {
        val milk = items.add(ParsedItem("milk"), gtin = Gtin.parse("4006381333931"))
        items.setChecked(milk, true)
        history.finish()
        val exported = history.exportJson()
        val before = history.snapshot()
        val failed = runCatching { history.importJson(exported.replace("4006381333931", "bad-code")) }
        assertThat(failed.isFailure).isTrue()
        assertThat(history.snapshot()).isEqualTo(before)
        assertThat(database.historyDao().allItems()).hasSize(1)
    }

    @Test fun `closing only stale rows leaves recent checked rows on the list`() = runTest {
        val old = items.add(ParsedItem("old"))
        items.setChecked(old, true)
        now += 13 * 60 * 60 * 1000
        val recent = items.add(ParsedItem("recent"))
        items.setChecked(recent, true)
        history.finish(setOf(old))
        assertThat(items.items().map { it.id }).containsExactly(recent)
        assertThat(history.snapshot().purchases.map { it.id }).containsExactly(old)
    }
    @Test fun `concurrent capture and Finish preserve quantities without resurrecting purchased ids`() = runTest {
        items.add(ParsedItem("milk", Quantity.pieces(1)))
        val additions = (1..20).map {
            async(Dispatchers.Default) { items.add(ParsedItem("milk", Quantity.pieces(1))) }
        }
        val closing = async(Dispatchers.Default) {
            repeat(10) {
                for (item in items.items()) items.setChecked(item.id, true)
                history.finish()
                yield()
            }
        }
        additions.awaitAll()
        closing.await()
        val live = items.items()
        val purchases = history.snapshot().purchases
        assertThat(live.map { it.id }.intersect(purchases.map { it.id }.toSet())).isEmpty()
        assertThat(live.sumOf { it.quantity?.amount ?: 0.0 } + purchases.sumOf { it.quantity?.amount ?: 0.0 })
            .isEqualTo(21.0)
        val open = live.filterNot { it.checked }
        assertThat(open.map { it.normalizedName }.distinct()).hasSize(open.size)
    }

    @Test fun `restoring open items the list already has keeps one of each`() = runTest {
        val scope = database.listDao().selected()
        val listed = items.add(ParsedItem("milk"))
        fun row(id: String, name: String, checked: Boolean = false) =
            """{"id":"$id","listId":"$scope","rawText":"$name","name":"$name","normalizedName":"$name","checked":$checked,"position":1.0,"createdAt":1,"updatedAt":1}"""
        val archive = """{"formatVersion":1,"items":[${row("a", "milk")},${row("b", "leche")},${row("c", "bread")},${row("d", "bread")},${row("e", "milk", true)}],
            "aliases":[{"fromKey":"leche","toKey":"milk"}],"trips":[{"id":"shop","closedAt":8}],
            "purchases":[{"id":"old","tripId":"shop","name":"milk","key":"milk","boughtAt":7}]}"""

        history.importJson(archive)

        assertThat(items.items().filter { !it.checked }.map { it.id.value }).containsExactly(listed.value, "c")
        assertThat(items.items().single { it.checked }.id.value).isEqualTo("e")
        assertThat(history.snapshot().aliases).containsExactly(ItemAlias("leche", "milk"))
        assertThat(history.snapshot().purchases.single().id.value).isEqualTo("old")
    }

    @Test fun `a newer copy of a listed item wins over another row of the same thing`() = runTest {
        val scope = database.listDao().selected()
        val milk = items.add(ParsedItem("milk")).value
        val bread = items.add(ParsedItem("bread")).value
        items.add(ParsedItem("butter"))
        fun row(id: String, name: String) =
            """{"id":"$id","listId":"$scope","rawText":"$name","name":"$name","normalizedName":"$name","position":1.0,"createdAt":1,"updatedAt":${Long.MAX_VALUE}}"""
        val archive = """{"formatVersion":1,"items":[${row("a", "leche")},${row("b", "bread")},${row(milk, "milk")},${row(bread, "butter")}],
            "aliases":[{"fromKey":"leche","toKey":"milk"}]}"""

        history.importJson(archive)

        assertThat(items.items().map { it.name }).containsExactly("milk", "bread", "butter")
        assertThat(history.snapshot().aliases).containsExactly(ItemAlias("leche", "milk"))
    }

    @Test fun `an imported alias cannot create a cycle with existing answers`() = runTest {
        history.saveAlias(ItemAlias("a", "b"))
        val archive = """{"formatVersion":1,"aliases":[{"fromKey":"b","toKey":"a"}]}"""
        assertThat(runCatching { history.importJson(archive) }.isFailure).isTrue()
        assertThat(history.snapshot().aliases).containsExactly(ItemAlias("a", "b"))
    }

    @Test fun `a long backup restores in a few rewrites and reimport is still idempotent`() = runTest {
        items.addAll((1..250).map { NewItem(ParsedItem("item $it")) })
        items.items().take(120).forEach { items.setChecked(it.id, true) }
        history.finish()
        history.savePreference(ItemPreference("item 200", "PANTRY", repeatEveryDays = 7, muted = true))
        history.savePreference(ItemPreference("item 201", "DAIRY"))
        history.saveAlias(ItemAlias("article 200", "item 200"))
        history.saveAlias(ItemAlias("article 201", "item 201"))
        val exported = history.exportJson()
        val second = database()
        try {
            val secondItems = ItemRepository(second, { now }, ::id)
            val secondHistory = HistoryRepository(second, secondItems, { now }, ::id)
            val rewrites = second.projectionRewrites()
            secondHistory.importJson(exported)
            assertThat(secondHistory.snapshot()).isEqualTo(history.snapshot())
            assertThat(secondItems.items()).isEqualTo(items.items())
            // Bound write amplification while allowing unchanged projection chunks to stay in place.
            assertThat(rewrites()).isAtMost(3)
            secondHistory.importJson(exported)
            assertThat(secondHistory.snapshot()).isEqualTo(history.snapshot())
            assertThat(secondItems.items()).isEqualTo(items.items())
        } finally { second.close() }
    }

    @Test fun `due repeats are added together in one rewrite and only once`() = runTest {
        val names = listOf("milk", "bread", "eggs")
        for (name in names) {
            items.setChecked(items.add(ParsedItem(name)), true)
            history.savePreference(ItemPreference(name, repeatEveryDays = 7))
        }
        history.finish()
        now += 8 * 86_400_000L
        val rewrites = database.projectionRewrites()
        items.addRepeats(names.map { it to it } + ("unknown" to "unknown"), now)
        assertThat(rewrites()).isEqualTo(1)
        assertThat(items.items().map { it.name }).containsExactlyElementsIn(names).inOrder()
        assertThat(items.items().map { it.position }).isInStrictOrder()
        items.addRepeats(names.map { it to it }, now)
        assertThat(rewrites()).isEqualTo(1)
        assertThat(items.items()).hasSize(3)
    }
}
