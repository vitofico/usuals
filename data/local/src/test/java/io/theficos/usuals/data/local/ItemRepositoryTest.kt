package io.theficos.usuals.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.Gtin
import io.theficos.usuals.model.Item
import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.model.MemberId
import io.theficos.usuals.model.Quantity
import app.cash.turbine.test
import io.theficos.usuals.parse.ParsedItem
import kotlinx.coroutines.test.runTest
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The list, exercised through the boundary the UI actually uses.
 *
 * Time and ids are injected, so nothing here depends on the wall clock, on how
 * fast the machine is, or on the order a hash map felt like today.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ItemRepositoryTest {

    private lateinit var db: UsualsDatabase
    private lateinit var repo: ItemRepository
    private lateinit var queries: ExecutorService

    /** Fixed instant, moved by hand in the tests that care. */
    private var now = 1_700_000_000_000L
    private var ids = 0

    private val marta = MemberId("marta")

    @Before
    fun setUp() {
        queries = Executors.newSingleThreadExecutor()
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            UsualsDatabase::class.java,
        )
            .allowMainThreadQueries()
            // A Flow query must not run on the thread-local context of a
            // suspending write transaction. Drain this executor before closing.
            .setQueryExecutor(queries)
            .setTransactionExecutor { it.run() }
            .build()
        repo = ItemRepository(db, clock = { now }, newId = { "item-${++ids}" })
    }

    @After
    fun tearDown() {
        queries.submit {}.get(5, TimeUnit.SECONDS)
        db.close()
        queries.shutdown()
        check(queries.awaitTermination(5, TimeUnit.SECONDS))
    }

    /**
     * A direct read, not a one-shot collection of the observable query.
     *
     * These tests assert what the list contains, and the flow is a different
     * question with a different failure mode. `observeItems` has its own test
     * below, where the subscription is opened and closed deliberately.
     */
    private suspend fun visible(): List<Item> = repo.items()

    private suspend fun names(): List<String> = visible().map { it.name }

    @Test
    fun `items come back in list order, newest at the end`() = runTest {
        repo.add(ParsedItem("Leche entera"), marta)
        repo.add(ParsedItem("Tomates"), marta)
        repo.add(ParsedItem("Pan de payés"), marta)

        assertThat(names()).containsExactly("Leche entera", "Tomates", "Pan de payés").inOrder()
        assertThat(visible().map { it.position }).isInOrder()
        assertThat(visible().first().addedBy).isEqualTo(marta)
    }

    @Test
    fun `a batch lands as one change, after the list, keeping ticked rows ticked`() = runTest {
        db.listDao().insert(ListEntity(LOCAL_LIST_ID, ""))
        repo.add(ParsedItem("Pan"))
        val ids = repo.addBatch(listOf(ParsedItem("Alici", Quantity.pieces(2), note = "sott'olio") to true, ParsedItem("Latte") to false), repo.currentListId())

        assertThat(ids).hasSize(2)
        assertThat(names()).containsExactly("Pan", "Alici", "Latte").inOrder()
        assertThat(visible().map { it.checked }).containsExactly(false, true, false).inOrder()
        assertThat(visible()[1].checkedAt).isEqualTo(now)
        assertThat(visible()[1].quantity).isEqualTo(Quantity.pieces(2))
        assertThat(visible()[1].note).isEqualTo("sott'olio")
        assertThat(repo.addBatch(emptyList(), repo.currentListId())).isEmpty()
    }

    @Test
    fun `later batches cannot resurrect a list deleted after the first batch`() = runTest {
        val lists = ListRepository(db)
        val origin = lists.create("Groceries")
        val other = lists.create("Other shopping")
        repo.addBatch((1..100).map { ParsedItem("Item $it") to false }, origin)
        LocalReplica(db).drop(origin)

        assertThat(runCatching { repo.addBatch(listOf(ParsedItem("milk") to false), origin) }.exceptionOrNull())
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(lists.find(origin)).isNull()
        assertThat(db.historyDao().allItems(origin)).isEmpty()
        assertThat(db.syncDao().hasProjection(origin)).isFalse()
        assertThat(lists.selected()).isEqualTo(other)
        assertThat(repo.items(other)).isEmpty()
    }

    @Test
    fun `case and accents fold onto one row`() = runTest {
        repo.add(ParsedItem("Leche entera"))
        repo.add(ParsedItem("leche ENTERA"))
        repo.add(ParsedItem("Plátanos"))
        repo.add(ParsedItem("platano"))

        // The display name stays as it was first written. A merge is not a rename.
        assertThat(names()).containsExactly("Leche entera", "Plátanos").inOrder()
    }

    @Test
    fun `a plural merges into the singular already on the list`() = runTest {
        val first = repo.add(ParsedItem("Tomates"))
        val second = repo.add(ParsedItem("tomate"))

        assertThat(second).isEqualTo(first)
        assertThat(names()).containsExactly("Tomates")
        assertThat(visible().single().normalizedName).isEqualTo("tomate")
    }

    @Test
    fun `matching items combine only compatible quantities in the stored unit`() = runTest {
        val cases = listOf(
            Triple(ParsedItem("Leche", Quantity(1.0, MeasureUnit.LITRE)),
                ParsedItem("leche", Quantity(2.0, MeasureUnit.LITRE)), Quantity(3.0, MeasureUnit.LITRE)),
            Triple(ParsedItem("Tomates", Quantity(0.5, MeasureUnit.KILOGRAM)),
                ParsedItem("tomate", Quantity(500.0, MeasureUnit.GRAM)), Quantity(1.0, MeasureUnit.KILOGRAM)),
            Triple(ParsedItem("Aceite", Quantity(2.0, MeasureUnit.LITRE)),
                ParsedItem("aceite", Quantity(500.0, MeasureUnit.GRAM)), Quantity(2.0, MeasureUnit.LITRE)),
            Triple(ParsedItem("Cervezas", Quantity(3.0, MeasureUnit.PACK)),
                ParsedItem("cerveza", Quantity(2.0, MeasureUnit.PIECE)), Quantity(3.0, MeasureUnit.PACK)),
        )
        for ((index, case) in cases.withIndex()) {
            val (original, incoming, expected) = case
            val id = repo.add(original)
            repo.add(incoming)
            assertThat(visible()).hasSize(index + 1)
            assertThat(repo.find(id)?.quantity).isEqualTo(expected)
        }
    }

    @Test
    fun `matching metadata fills gaps without replacing existing details`() = runTest {
        data class Case(
            val original: ParsedItem,
            val incoming: ParsedItem,
            val originalGtin: Gtin?,
            val incomingGtin: Gtin?,
            val quantity: Quantity,
            val note: String,
            val gtin: Gtin?,
            val changed: Boolean,
        )
        val litre = Quantity(1.0, MeasureUnit.LITRE)
        val known = Gtin.parse("8410123456783")
        val cases = listOf(
            Case(ParsedItem("Leche"), ParsedItem("leche", litre, note = "para el café"),
                null, known, litre, "para el café", known, true),
            Case(ParsedItem("Aceite", litre, note = "entera"), ParsedItem("aceite", note = "desnatada"),
                known, Gtin.parse("8410987654325"), litre, "entera", known, false),
        )
        for ((index, case) in cases.withIndex()) {
            val id = repo.add(case.original, gtin = case.originalGtin)
            now += 1_000
            repo.add(case.incoming, gtin = case.incomingGtin)

            assertThat(visible()).hasSize(index + 1)
            val result = requireNotNull(repo.find(id))
            assertThat(result.id).isEqualTo(id)
            assertThat(result.quantity).isEqualTo(case.quantity)
            assertThat(result.note).isEqualTo(case.note)
            assertThat(result.gtin).isEqualTo(case.gtin)
            if (case.changed) assertThat(result.updatedAt).isEqualTo(now)
        }
    }

    @Test
    fun `a duplicate that says nothing new does not touch the row`() = runTest {
        val id = repo.add(ParsedItem("Leche", Quantity(1.0, MeasureUnit.LITRE)))
        val before = db.itemDao().find(id.value)

        now += 60_000
        repo.add(ParsedItem("LECHE"))

        // updatedAt is a last-write-wins register. Bumping it for a write that
        // changes nothing hands a concurrent edit on another phone a fight it
        // should not have to have.
        assertThat(db.itemDao().find(id.value)).isEqualTo(before)
    }

    @Test
    fun `a checked row does not absorb a new request`() = runTest {
        val first = repo.add(ParsedItem("Leche"))
        repo.setChecked(first, true)

        val second = repo.add(ParsedItem("leche"))

        assertThat(second).isNotEqualTo(first)
        assertThat(visible()).hasSize(2)
        assertThat(visible().map { it.checked }).containsExactly(true, false).inOrder()
    }

    @Test
    fun `delete hides the row and keeps the tombstone`() = runTest {
        val id = repo.add(ParsedItem("Tomates"))
        repo.add(ParsedItem("Leche"))

        now += 5_000
        repo.delete(id)

        assertThat(names()).containsExactly("Leche")
        val tombstone = db.itemDao().find(id.value)
        assertThat(tombstone).isNotNull()
        assertThat(tombstone!!.deletedAt).isEqualTo(now)
    }

    @Test
    fun `emptying the list tombstones every row in one write and skips rows already gone`() = runTest {
        val ids = (1..150).map { repo.add(ParsedItem("Item $it")) }
        repo.delete(ids.first())
        now += 5_000

        repo.deleteAll(ids.map { it to null })

        assertThat(names()).isEmpty()
        assertThat(db.itemDao().find(ids.last().value)!!.deletedAt).isEqualTo(now)
        assertThat(db.itemDao().find(ids.first().value)!!.deletedAt).isLessThan(now)
        assertThat(repo.add(ParsedItem("Item 2"))).isNotEqualTo(ids[1])
    }

    @Test
    fun `a tombstoned name does not swallow a new row`() = runTest {
        val first = repo.add(ParsedItem("Leche"))
        repo.delete(first)

        val second = repo.add(ParsedItem("leche"))

        assertThat(second).isNotEqualTo(first)
        assertThat(names()).containsExactly("leche")
    }

    @Test
    fun `reap drops tombstones past the fortnight and keeps everything else`() = runTest {
        val day = 24L * 60 * 60 * 1000
        val old = repo.add(ParsedItem("Tomates"))
        repo.delete(old)

        now += 13 * day
        val recent = repo.add(ParsedItem("Pan"))
        repo.delete(recent)

        now += 2 * day
        repo.add(ParsedItem("Leche"))

        val reaped = repo.reap()

        assertThat(reaped).isEqualTo(1)
        assertThat(db.itemDao().find(old.value)).isNull()
        assertThat(db.itemDao().find(recent.value)).isNotNull()
        assertThat(names()).containsExactly("Leche")
    }

    @Test
    fun `reap takes a window, and a shorter one takes more`() = runTest {
        val id = repo.add(ParsedItem("Tomates"))
        repo.delete(id)
        now += 60_000

        assertThat(repo.reap(olderThanMillis = 120_000)).isEqualTo(0)
        assertThat(repo.reap(olderThanMillis = 30_000)).isEqualTo(1)
    }

    @Test
    fun `setChecked, setQuantity and rename edit the row and stamp the clock`() = runTest {
        val id = repo.add(ParsedItem("Leche"))

        now += 1_000
        repo.setChecked(id, true)
        assertThat(visible().single().checked).isTrue()
        assertThat(visible().single().updatedAt).isEqualTo(now)

        now += 1_000
        repo.setQuantity(id, Quantity(2.0, MeasureUnit.LITRE))
        assertThat(visible().single().quantity).isEqualTo(Quantity(2.0, MeasureUnit.LITRE))

        now += 1_000
        repo.setQuantity(id, null)
        assertThat(visible().single().quantity).isNull()

        now += 1_000
        repo.edit(id, "  Leche entera  ", null, emptyList())
        assertThat(visible().single().name).isEqualTo("Leche entera")
        assertThat(visible().single().updatedAt).isEqualTo(now)
    }

    @Test
    fun `rename re-stamps the dedup key`() = runTest {
        val id = repo.add(ParsedItem("Leche"))
        repo.edit(id, "Tomates", null, emptyList())

        val merged = repo.add(ParsedItem("tomate"))

        assertThat(merged).isEqualTo(id)
        assertThat(visible()).hasSize(1)
    }

    @Test
    fun `edits do not touch a deleted row`() = runTest {
        val id = repo.add(ParsedItem("Leche"))
        repo.delete(id)
        val tombstoned = db.itemDao().find(id.value)

        repo.setChecked(id, true)
        repo.edit(id, "Pan", null, emptyList())

        assertThat(db.itemDao().find(id.value)).isEqualTo(tombstoned)
    }

    @Test
    fun `positions are never reused, tombstones included`() = runTest {
        val first = repo.add(ParsedItem("Leche"))
        val firstPosition = db.itemDao().find(first.value)!!.position
        repo.delete(first)

        val next = repo.nextPosition()
        repo.add(ParsedItem("Tomates"))

        assertThat(next).isGreaterThan(firstPosition)
        assertThat(visible().single().position).isEqualTo(next)
    }

    @Test
    fun `rows sharing a position and an instant still have one order`() = runTest {
        // Straight through the DAO: two rows that arrived from two phones in
        // the same millisecond, before any of them had a position of its own.
        db.itemDao().insert(row(id = "b-row", name = "Tomates"))
        db.itemDao().insert(row(id = "a-row", name = "Leche"))

        assertThat(names()).containsExactly("Leche", "Tomates").inOrder()
    }

    private fun row(id: String, name: String) = ItemEntity(
        id = id,
        rawText = name,
        name = name,
        normalizedName = name.lowercase(),
        position = 1.0,
        createdAt = now,
        updatedAt = now,
    )
    /**
     * The observable query the list screen actually collects.
     *
     * Worth its own test because it is a different code path from the direct
     * read the rest of this class uses: the UI never polls, it subscribes, and
     * a write that does not invalidate the query would leave the list looking
     * correct in every other test here and stale on the phone.
     */
    @Test
    fun `observing the list emits again after a write`() = runTest {
        repo.add(ParsedItem("Leche"))

        repo.observeItems().test {
            assertThat(awaitItem().map { it.name }).containsExactly("Leche")

            repo.add(ParsedItem("Tomates"))
            assertThat(awaitItem().map { it.name }).containsExactly("Leche", "Tomates").inOrder()

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `addAll captures each row as add does, merging with open rows, in one rewrite`() = runTest {
        val leche = repo.add(ParsedItem("Leche", Quantity(1.0, MeasureUnit.LITRE)))
        val rewrites = db.projectionRewrites()
        val ids = repo.addAll(listOf(NewItem(ParsedItem("Tomates")), NewItem(ParsedItem("leche", Quantity(2.0, MeasureUnit.LITRE))),
            NewItem(ParsedItem("Pan"), marta, store = "Forn"), NewItem(ParsedItem("tomate"))))
        assertThat(rewrites()).isEqualTo(1)
        assertThat(ids[1]).isEqualTo(leche)
        assertThat(ids[3]).isEqualTo(ids[0])
        assertThat(names()).containsExactly("Leche", "Tomates", "Pan").inOrder()
        assertThat(repo.find(leche)!!.quantity).isEqualTo(Quantity(3.0, MeasureUnit.LITRE))
        assertThat(repo.find(ids[2])!!.store).isEqualTo("Forn")
        assertThat(repo.find(ids[2])!!.addedBy).isEqualTo(marta)
        assertThat(repo.addAll(emptyList())).isEmpty()
        assertThat(rewrites()).isEqualTo(1)
    }
    @Test fun recipe_insert_checks_confirmed_aliases_at_each_write_without_touching_existing_details() = runTest {
        db.listDao().insert(ListEntity(LOCAL_LIST_ID, ""))
        val history = HistoryRepository(db, repo, { now })
        repo.addBatch(listOf(ParsedItem("bread") to false), repo.currentListId(), ifAbsent = true)
        history.saveAlias(io.theficos.usuals.model.ItemAlias("whole milk", "milk"))
        val milk = repo.add(ParsedItem("milk", Quantity.pieces(7), "existing"))
        repo.setChecked(milk, true)
        val added = repo.addBatch(listOf(ParsedItem("whole milk", Quantity.pieces(2)) to true, ParsedItem("eggs") to true), repo.currentListId(), ifAbsent = true)
        assertThat(added).hasSize(1)
        assertThat(repo.items().single { it.id == milk }.quantity).isEqualTo(Quantity.pieces(7))
        assertThat(repo.items().single { it.id == milk }.note).isEqualTo("existing")
        assertThat(repo.items().single { it.name == "eggs" }.checked).isTrue()
        assertThat(repo.items()).hasSize(3)
    }
}
