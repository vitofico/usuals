package io.theficos.usuals.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.model.Quantity
import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.sync.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FailedIntentsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun rejectedChangesSurviveClosingTheDatabaseAndRemainEditableAndDiscardable() = runTest {
        val name = "failed-changes.db"
        context.deleteDatabase(name)
        var db = UsualsDatabase.build(context, name)
        val list = ListRepository(db).create("Home")
        var replica = LocalReplica(db)
        replica.adoptLocalLists()
        db.listDao().update(requireNotNull(db.listDao().find(list)).copy(created = true))
        ItemRepository(db, replica = replica).add(ParsedItem("Bread"))
        val command = replica.pendingIntents(list, 10).single()
        replica.fail(list, command, "too_large")
        assertThat(replica.pendingIntents(list, 10)).isEmpty()
        db.close()

        db = UsualsDatabase.build(context, name)
        replica = LocalReplica(db)
        assertThat(db.historyDao().allItems(list).filter { it.deletedAt == null }.map { it.name }).containsExactly("Bread")
        assertThat(replica.failures().single().intentId).isEqualTo(command.id)
        assertThat(replica.unsent()).isEqualTo(1)
        replica.retryFailure(list, command.id, "Wholegrain bread")
        assertThat(replica.failures()).isEmpty()
        val retry = replica.pendingIntents(list, 10).single()
        assertThat(retry.id).isEqualTo(command.id)
        assertThat(retry.payload["name"]?.jsonPrimitive?.content).isEqualTo("Wholegrain bread")
        replica.fail(list, retry, "invalid_request")
        replica.discardFailure(list, retry.id)
        assertThat(replica.unsent()).isEqualTo(0)
        assertThat(db.historyDao().allItems(list).filter { it.deletedAt == null }).isEmpty()
        db.close()
        context.deleteDatabase(name)
    }

    @Test fun failedCommandsReplayBySubmissionOrderEvenWhenTheirIdsSortTheOtherWay() = runTest {
        val name = "failed-order.db"
        context.deleteDatabase(name)
        val db = UsualsDatabase.build(context, name)
        try {
            val list = ListRepository(db).create("Home")
            val ids = ArrayDeque(listOf("z-capture", "a-edit", "b-check"))
            val replica = LocalReplica(db, newId = { ids.removeFirst() })
            replica.adoptLocalLists()
            db.listDao().update(requireNotNull(db.listDao().find(list)).copy(created = true))
            val items = ItemRepository(db, replica = replica)
            val row = items.add(ParsedItem("Bread"))
            items.setQuantity(row, Quantity(3.0, MeasureUnit.PIECE))
            items.setChecked(row, true)
            val commands = replica.pendingIntents(list, 10)
            commands.forEach { replica.fail(list, it, "too_large") }
            replica.accept(SharedList(list, 2, "owner", Person("me", "Me"), listOf(Member("me", "Me", "owner")), Projection(name = "Home")))
            assertThat(items.find(row)?.quantity?.amount).isEqualTo(3.0)
            assertThat(items.find(row)?.checked).isTrue()
            assertThat(replica.failures().map { it.intentId }).containsExactly("z-capture", "a-edit", "b-check").inOrder()
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun migrationKeepsExistingPendingChangesAndAddsAnEmptyRecoveryStore() = runTest {
        val name = "failed-migration.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name).also { it.parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            val schema = Json.parseToJsonElement(javaClass.classLoader!!.getResourceAsStream("io.theficos.usuals.data.local.UsualsDatabase/10.json")!!.bufferedReader().readText()).jsonObject.getValue("database").jsonObject
            for (entity in schema.getValue("entities").jsonArray.map { it.jsonObject }) {
                val table = entity.getValue("tableName").jsonPrimitive.content
                old.execSQL(entity.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                for (index in entity.getValue("indices").jsonArray.map { it.jsonObject }) old.execSQL(index.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
            old.execSQL("INSERT INTO list_scope (id,name,synced,created,seq,stale) VALUES ('home','Home',1,1,1,0)")
            old.execSQL("INSERT INTO list_selection VALUES (1,'home')")
            old.execSQL("INSERT INTO sync_outbox VALUES ('home','intent',1,'preserved-command',0)")
            old.version = 10
        }
        val db = UsualsDatabase.build(context, name)
        try {
            assertThat(db.openHelper.writableDatabase.version).isEqualTo(11)
            assertThat(db.syncDao().pending("home").single().command).isEqualTo("preserved-command")
            assertThat(db.syncDao().failures()).isEmpty()
            assertThat(db.listDao().find("home")?.name).isEqualTo("Home")
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
