package io.theficos.usuals.data.local

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.parse.ParsedItem
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ShoppingReadCostTest {
    @Test fun activeEditsReuseHistoryUntilPurchaseMutationOrScopeChange() = runTest {
        for (size in listOf(100, 5000)) {
            val reads = AtomicInteger()
            val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), UsualsDatabase::class.java)
                .allowMainThreadQueries()
                .setQueryCallback({ sql, _ ->
                    if (sql.startsWith("SELECT * FROM purchase WHERE")) reads.incrementAndGet()
                }, { it.run() }).build()
            try {
                val dao = db.historyDao()
                dao.insertTrip(TripEntity("shop", 100))
                dao.insertPurchases(List(size) { PurchaseEntity("row$it", "shop", "bread", "Bread", boughtAt = 100) })
                val reader = PurchaseHistoryReader(db)
                suspend fun read(scope: String = LOCAL_LIST_ID) = db.withTransaction { reader.read(scope) }
                val first = read()
                assertThat(first.purchases).hasSize(size)
                val items = ItemRepository(db, clock = { 101L })
                val id = items.add(ParsedItem("Milk"))
                val baseline = reads.get()
                assertThat(baseline).isAtLeast(1)
                repeat(20) {
                    items.setChecked(id, it % 2 == 0)
                    assertThat(read().purchases).isSameInstanceAs(first.purchases)
                }
                assertThat(reads.get()).isEqualTo(baseline)
                assertThat(read("other").purchases).isEmpty()
                assertThat(read().purchases).hasSize(size)
                dao.removePurchase("row0")
                assertThat(read().purchases).hasSize(size - 1)
                dao.removeTrip("shop")
                assertThat(read().purchases).isEmpty()
            } finally {
                db.close()
            }
        }
    }

    @Test fun variableLengthChecksDoNotShiftAllHistoryChunks() {
        val history = "x".repeat(3 * PROJECTION_PART)
        fun parts(value: Boolean) = """{"rows":{"checked":$value},"purchases":{"p":"$history"}}""".projectionParts()
        val before = parts(false)
        val after = parts(true)
        assertThat(before.first()).isNotEqualTo(after.first())
        assertThat(after.drop(1)).isEqualTo(before.drop(1))
        assertThat(after.joinToString("")).isEqualTo(before.joinToString("").replace("false", "true"))
    }

    @Test fun unchangedPartsStayPutAndShorterReplacementTrimsBothCopiesIndependently() = runTest {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), UsualsDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao = db.syncDao()
            db.withTransaction {
                val sql = db.openHelper.writableDatabase
                sql.execSQL("CREATE TEMP TABLE writes (bytes INTEGER)")
                sql.execSQL("""CREATE TEMP TRIGGER count_parts AFTER INSERT ON sync_projection
                    BEGIN INSERT INTO writes VALUES(length(CAST(NEW.text AS BLOB))); END""")
                val large = "x".repeat(PROJECTION_PART)
                for (optimistic in listOf(false, true)) {
                    dao.savePart("a", optimistic, 0, large)
                    dao.savePart("a", optimistic, 1, "old")
                }
                sql.execSQL("DELETE FROM writes")
                dao.savePart("a", true, 0, large)
                dao.savePart("a", true, 1, "new")
                sql.query("SELECT sum(bytes) FROM writes").use {
                    check(it.moveToFirst())
                    assertThat(it.getInt(0)).isEqualTo(3)
                }
                dao.trimProjection("a", true, 1)
                assertThat(dao.projection("a", true)).containsExactly(large)
                assertThat(dao.projection("a", false)).containsExactly(large, "old").inOrder()
            }
        } finally {
            db.close()
        }
    }
}
