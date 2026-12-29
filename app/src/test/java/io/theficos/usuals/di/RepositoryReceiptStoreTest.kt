package io.theficos.usuals.di

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.data.local.*
import io.theficos.usuals.llm.*
import io.theficos.usuals.parse.*
import io.theficos.usuals.smart.*
import io.theficos.usuals.ui.history.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RepositoryReceiptStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun image(): ModelImage {
        val bitmap = Bitmap.createBitmap(32, 64, Bitmap.Config.ARGB_8888)
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output); bitmap.recycle()
        return ModelImage("image/jpeg", output.toByteArray())
    }
    private inner class Fixture(access: () -> RecipeModelAccess? = { null }, budget: ModelBudget = ModelBudget(10)) : AutoCloseable {
        val db = Room.inMemoryDatabaseBuilder(context, UsualsDatabase::class.java).build()
        val items = ItemRepository(db)
        val history = HistoryRepository(db, items)
        val root = File(context.cacheDir, "receipts-${UUID.randomUUID()}")
        val files = ReceiptFiles(root)
        val imports = AndroidRecipeImportFiles(context, 4096)
        val store = RepositoryReceiptStore(db, history, files, imports, IngredientLineParser(), budget, access)
        val smart = RepositorySmartStore(items, history, CategoryClassifier(InputLanguages.available), HistoryRanker(), RepeatPlanner())
        val archive = ReceiptHistoryStore(RepositoryHistoryStore(history, LocalUtteranceParser(), smart, io.theficos.usuals.ui.shopping.ShoppingToolsStore()), store, db, imports)
        suspend fun list(id: String) { db.listDao().insert(ListEntity(id, id)); ListRepository(db).select(id) }
        override fun close() { db.close(); root.deleteRecursively() }
    }
    @Test fun pieceQuantitySurvivesProductNameBeginningWithPackUnit() = runTest {
        val quantity = io.theficos.usuals.model.Quantity.pieces(2)
        val client = object : LlmClient {
            override suspend fun probe() = ModelCapabilities(true, true, "qa", supportsImages = true)
            override suspend fun probeImages() = probe()
            override suspend fun parseUtterance(utterance: String) = emptyList<ParsedItem>()
            override suspend fun parseImage(image: ModelImage) = listOf(ParsedItem("can opener", quantity))
        }
        Fixture(access = { RecipeModelAccess(client) }).use { f ->
            val item = f.store.preview(f.store.read(image())).single().item!!
            assertThat(item.name).isEqualTo("can opener")
            assertThat(item.quantity).isEqualTo(quantity)
        }
    }

    @Test fun five_hundred_and_one_tiny_receipts_round_trip() = runTest {
        Fixture().use { source -> Fixture().use { destination ->
            source.list("receipts")
            val photo = image()
            val trips = List(501) { index -> TripEntity("trip-$index", index.toLong(), "receipts") }
            source.db.withTransaction {
                trips.forEach { source.db.historyDao().insertTrip(it) }
            }
            trips.forEach { source.files.save("receipts", it.id, photo) }
            val archive = source.archive.exportJson()
            destination.list("empty")
            val preview = destination.archive.previewJson(archive)
            assertThat(preview.receipts).isEqualTo(501)
            assertThat(destination.db.historyDao().trips("receipts")).isEmpty()
            destination.archive.importJson(archive)
            assertThat(destination.store.ids("receipts")).hasSize(501)
        } }
    }

    @Test fun remapping_copies_photos_before_dropping_the_original_scope() = runTest {
        Fixture().use { f ->
            f.list("old")
            val trip = f.store.save("old", null, image(), "milk", 10)
            f.files.remap("old", "new")
            assertThat(f.files.load("old", trip)!!.bytes()).isEqualTo(f.files.load("new", trip)!!.bytes())
            f.files.prune(mapOf("old" to setOf(trip)))
            assertThat(f.files.load("old", trip)).isNotNull()
            assertThat(f.files.load("new", trip)).isNull()
        }
    }

    @Test fun shopping_only_export_survives_an_unreadable_receipt() = runTest {
        Fixture().use { f ->
            f.list("home")
            val trip = f.store.save("home", null, image(), "milk", 10)
            val photo = f.root.walkTopDown().first { it.extension == "jpg" }
            photo.writeBytes(byteArrayOf())
            var failed = false
            try { f.archive.exportJson() } catch (_: IllegalArgumentException) { failed = true }
            assertThat(failed).isTrue()
            val data = f.archive.exportJson(false)
            assertThat(Json.parseToJsonElement(data).jsonObject.getValue("receipts").jsonArray).isEmpty()
            assertThat(Json.parseToJsonElement(data).jsonObject.getValue("purchases").jsonArray).hasSize(1)
            assertThat(f.db.historyDao().trips("home").single().id).isEqualTo(trip)
        }
    }

    @Test fun legacy_recovery_requires_its_original_destination_and_rejects_unbound_journals() = runTest {
        Fixture().use { f ->
            f.list("a")
            val journal = ArchiveRestoreJournal(File(f.root, "journal"))
            val delegate = RepositoryHistoryStore(f.history, LocalUtteranceParser(), f.smart)
            val restored = ReceiptHistoryStore(delegate, f.store, f.db, f.imports, journal)
            val text = """{"formatVersion":1,"trips":[{"id":"shop","closedAt":42}]}"""
            journal.stage(text, "local", "a")
            f.list("b")
            assertThat(runCatching { restored.recover() }.isFailure).isTrue()
            assertThat(f.db.historyDao().trips("b")).isEmpty()
            ListRepository(f.db).select("a")
            restored.recover()
            assertThat(f.db.historyDao().trips("a").single().id).isEqualTo("shop")
            journal.stage(text, "local")
            assertThat(runCatching { restored.recover() }.isFailure).isTrue()
            restored.discardRecovery()
            journal.stage(text, "local", "a")
            LocalReplica(f.db).drop("a")
            assertThat(runCatching { restored.recover() }.isFailure).isTrue()
            assertThat(f.db.historyDao().trips("b")).isEmpty()
        }
    }

    @Test fun an_uploaded_local_restore_cannot_be_its_own_account_backup_copy() = runTest {
        Fixture().use { source -> Fixture().use { destination ->
            source.list("account")
            source.items.add(io.theficos.usuals.parse.ParsedItem("Bread"))
            destination.list("other")
            destination.archive.importJson(source.archive.exportJson())
            assertThat(destination.db.listDao().find("account")?.archiveSource).isEqualTo("account")
            LocalReplica(destination.db).adoptLocalLists()
            val before = destination.db.syncDao().pending("account")
            val trip = source.store.save("account", null, image(), "milk", 1_700_000_000_000)
            LocalReplica(source.db).adoptLocalLists()
            val archive = source.archive.exportJson()
            assertThat(destination.archive.previewJson(archive).lists.single().existing).isFalse()
            destination.archive.importJson(archive)
            destination.archive.importJson(archive)
            val copy = destination.db.listDao().all().single { it.archiveSource == "account" && it.id != "account" }
            assertThat(destination.files.load(copy.id, trip)).isNotNull()
            assertThat(destination.files.load("account", trip)).isNull()
            assertThat(destination.db.historyDao().purchases("account")).isEmpty()
            assertThat(destination.db.syncDao().pending("account")).isEqualTo(before)
        } }
    }

    @Test fun interrupted_restore_replays_after_restart_and_keeps_existing_photos() = runTest {
        Fixture().use { source -> Fixture().use { destination ->
            source.list("home")
            val trip = source.store.save("home", null, image(), "milk", 10)
            val archive = source.archive.exportJson()
            destination.list("empty")
            val journalFolder = File(context.cacheDir, "restore-${UUID.randomUUID()}")
            val journal = ArchiveRestoreJournal(journalFolder)
            try {
                // A durable staged source is what remains after a process dies before the next write.
                journal.stage(archive, "local")
                val restarted = ReceiptHistoryStore(RepositoryHistoryStore(destination.history, LocalUtteranceParser(), destination.smart,
                    io.theficos.usuals.ui.shopping.ShoppingToolsStore()), destination.store, destination.db, destination.imports, journal)
                restarted.recover()
                assertThat(destination.files.load("home", trip)).isNotNull()
                assertThat(destination.db.historyDao().purchases("home")).hasSize(1)
                assertThat(journal.read("local")).isNull()
                restarted.importJson(archive)
                assertThat(destination.db.historyDao().purchases("home")).hasSize(1)
            } finally { journalFolder.deleteRecursively() }
        } }
    }

    @Test fun invalid_receipt_line_is_identified_and_corrected_preview_matches_saved_rows() = runTest {
        Fixture().use { f ->
            f.list("home")
            val bad = f.store.preview("milk\n2 bread\n*")
            assertThat(bad.last().number).isEqualTo(3)
            assertThat(bad.last().item).isNull()
            var failed = false
            try { f.store.save("home", null, image(), "milk\n2 bread\n*", 10) } catch (_: ReceiptFailure) { failed = true }
            assertThat(failed).isTrue()
            assertThat(f.history.snapshot().trips).isEmpty()
            val text = "milk\n2 bread\napples"
            val preview = f.store.preview(text).map { requireNotNull(it.item).name }
            f.store.save("home", null, image(), text, 10)
            assertThat(f.history.snapshot().purchases.map { it.name }).containsExactlyElementsIn(preview)
        }
    }

    @Test fun streaming_export_does_not_hold_Room_and_keeps_its_original_snapshot() = runTest {
        Fixture().use { f ->
            f.list("home")
            f.items.add(ParsedItem("before"))
            var changed = false
            val output = object : ByteArrayOutputStream() {
                override fun write(value: Int) {
                    if (!changed) {
                        changed = true
                        kotlinx.coroutines.runBlocking { f.items.add(ParsedItem("after")) }
                    }
                    super.write(value)
                }
            }
            f.archive.writeArchive(output, includeReceipts = false)
            val document = Json.parseToJsonElement(output.toString(Charsets.UTF_8.name())).jsonObject
            assertThat(document.getValue("items").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }).containsExactly("before")
            assertThat(f.items.items().map { it.name }).containsExactly("before", "after")
            assertThat(document.getValue("receipts").jsonArray).isEmpty()
        }
    }

    @Test fun reviewed_receipt_creates_history_and_photo_without_changing_the_list() = runTest {
        Fixture().use { f ->
            f.list("groceries")
            f.items.add(ParsedItem("still needed"))
            val trip = f.store.save("groceries", null, image(), "2 milk\n500 g apples", 1_700_000_000_000)
            val snapshot = f.history.snapshot()
            assertThat(snapshot.trips.single().id).isEqualTo(trip)
            assertThat(snapshot.purchases.map { it.name }).containsExactly("milk", "apples")
            assertThat(snapshot.purchases.first { it.name == "apples" }.quantity!!.amount).isEqualTo(500.0)
            assertThat(f.items.items().single().name).isEqualTo("still needed")
            assertThat(f.store.ids("groceries")).containsExactly(trip)
            assertThat(f.store.load("groceries", trip)).isNotNull()
            f.store.save("groceries", trip, image(), null, 0)
            assertThat(f.history.snapshot().purchases).hasSize(2)
            f.store.remove("groceries", trip)
            assertThat(f.store.load("groceries", trip)).isNull()
            assertThat(f.history.snapshot().purchases).hasSize(2)
        }
    }
    @Test fun stale_scope_and_photo_write_failure_do_not_create_a_trip() = runTest {
        Fixture().use { f ->
            f.list("old"); f.list("new")
            var failure: Exception? = null
            try { f.store.save("old", null, image(), "milk", 0) } catch (e: Exception) { failure = e }
            assertThat((failure as ReceiptFailure).problem).isEqualTo(ReceiptProblem.SCOPE)
            assertThat(f.history.snapshot().trips).isEmpty()
            f.root.writeText("blocks the receipt directory")
            try { f.store.save("new", null, image(), "milk", 0) } catch (_: Exception) { }
            assertThat(f.history.snapshot().trips).isEmpty()
        }
    }
    @Test fun deleting_a_shop_prunes_its_local_receipt_and_excludes_it_from_exports() = runTest {
        Fixture().use { f ->
            f.list("groceries")
            val trip = f.store.save("groceries", null, image(), "milk", 1_700_000_000_000)
            assertThat(f.files.has("groceries", trip)).isTrue()
            assertThat(f.archive.deleteTrip(trip, "groceries")).isTrue()
            assertThat(f.store.ids("groceries")).isEmpty()
            assertThat(f.files.has("groceries", trip)).isFalse()
            assertThat(Json.parseToJsonElement(f.archive.exportJson()).jsonObject.getValue("receipts").jsonArray).isEmpty()
        }
    }
    @Test fun archive_round_trip_keeps_photos_and_invalid_receipt_is_rejected_before_import() = runTest {
        Fixture().use { source -> Fixture().use { destination ->
            source.list("groceries")
            val trip = source.store.save("groceries", null, image(), "milk", 1_700_000_000_000)
            val archive = source.archive.exportJson()
            destination.list("empty")
            destination.archive.importJson(archive)
            assertThat(destination.files.load("groceries", trip)).isNotNull()
            assertThat(destination.db.historyDao().purchases("groceries")).hasSize(1)
            val root = Json.parseToJsonElement(archive).jsonObject
            val photo = root.getValue("receipts").jsonArray.single().jsonObject
            val broken = JsonObject(root + ("receipts" to JsonArray(listOf(JsonObject(photo + ("tripId" to JsonPrimitive("missing"))))))).toString()
            var rejected = false
            try { destination.archive.importJson(broken) } catch (_: IllegalArgumentException) { rejected = true }
            assertThat(rejected).isTrue()
            assertThat(destination.db.historyDao().purchases("groceries")).hasSize(1)
        } }
    }
    @Test fun account_archive_photos_follow_the_imported_copy_and_never_the_live_account_list() = runTest {
        Fixture().use { source -> Fixture().use { destination ->
            source.list("account")
            val trip = source.store.save("account", null, image(), "milk", 1_700_000_000_000)
            source.db.listDao().update(source.db.listDao().find("account")!!.copy(synced = true))
            destination.list("account")
            destination.db.listDao().update(destination.db.listDao().find("account")!!.copy(synced = true))
            destination.archive.importJson(source.archive.exportJson())
            val copy = destination.db.listDao().all().single { it.archiveSource == "account" }
            assertThat(copy.id).isNotEqualTo("account")
            assertThat(destination.files.load(copy.id, trip)).isNotNull()
            assertThat(destination.files.load("account", trip)).isNull()
            assertThat(destination.db.historyDao().purchases("account")).isEmpty()
        } }
    }

    @Test fun changed_model_connection_after_probe_does_not_receive_the_receipt() = runTest {
        var current = true
        var calls = 0
        val client = object : LlmClient {
            override suspend fun probe() = ModelCapabilities(true, true, "qa")
            override suspend fun probeImages(): ModelCapabilities { current = false; return ModelCapabilities(true, true, "qa", supportsImages = true) }
            override suspend fun parseUtterance(utterance: String) = emptyList<ParsedItem>()
            override suspend fun parseImage(image: ModelImage): List<ParsedItem> { calls++; return listOf(ParsedItem("milk")) }
        }
        Fixture(access = { RecipeModelAccess(client, isCurrent = { current }) }).use { f ->
            var problem: ReceiptProblem? = null
            try { f.store.read(image()) } catch (failure: ReceiptFailure) { problem = failure.problem }
            assertThat(problem).isEqualTo(ReceiptProblem.SCOPE)
            assertThat(calls).isEqualTo(0)
        }
    }

    @Test fun capability_failures_have_distinct_recovery_and_never_send_the_photo() = runTest {
        var uploads = 0
        for ((response, expected) in listOf(
            ModelCapabilities(false, false, "qa") to ReceiptProblem.UNREACHABLE,
            ModelCapabilities(true, true, "qa") to ReceiptProblem.NO_IMAGES,
            ModelCapabilities(true, false, "qa", supportsImages = true) to ReceiptProblem.NO_STRUCTURE,
        )) {
            val client = object : LlmClient {
                override suspend fun probe() = response
                override suspend fun probeImages() = response
                override suspend fun parseUtterance(utterance: String) = emptyList<ParsedItem>()
                override suspend fun parseImage(image: ModelImage): List<ParsedItem> { uploads++; return emptyList() }
            }
            Fixture(access = { RecipeModelAccess(client) }).use { f ->
                val failed = runCatching { f.store.read(image()) }.exceptionOrNull()
                assertThat((failed as ReceiptFailure).problem).isEqualTo(expected)
            }
        }
        val spent = ModelProblem(ModelProblem.Kind.MONTHLY_BUDGET_EXHAUSTED, 429)
        val refusing = object : LlmClient {
            override suspend fun probe() = error("unused")
            override suspend fun probeImages() = ModelCapabilities(false, false, null, spent)
            override suspend fun parseUtterance(utterance: String) = error("unused")
            override suspend fun parseImage(image: ModelImage): List<ParsedItem> { uploads++; return emptyList() }
        }
        Fixture(access = { RecipeModelAccess(refusing) }).use { f ->
            assertThat((runCatching { f.store.read(image()) }.exceptionOrNull() as ReceiptFailure).call).isEqualTo(spent)
        }
        assertThat(uploads).isEqualTo(0)
    }

    @Test fun stale_counts_are_read_only_and_first_display_does_not_wait_for_cleanup() = runTest {
        Fixture().use { f ->
            f.list("home")
            val stale = f.db.historyDao().trips("home").map { it.id }.toSet()
            val trip = f.store.save("home", null, image(), "milk", 42)
            val orphan = "abandoned"
            f.files.save("home", orphan, image())
            assertThat(f.files.ids("home", stale)).isEmpty()
            assertThat(f.archive.exportSummary()).isEqualTo(ArchiveSummary(1, 1))
            assertThat(f.archive.observeShopping().first().history.trips.single().id).isEqualTo(trip)
            assertThat(f.files.has("home", orphan)).isTrue()
            f.store.maintain()
            assertThat(f.files.has("home", orphan)).isFalse()
            assertThat(f.files.load("home", trip)).isNotNull()
        }
    }

    @Test fun receipt_overflow_is_bounded_and_never_silently_truncated() = runTest {
        Fixture().use { f ->
            f.list("home")
            val lines = List(500) { "milk" }.joinToString("\n")
            assertThat(f.store.preview(lines).all { it.item != null }).isTrue()
            val excess = lines + "\n\nbread" + "\ncoffee".repeat(300)
            val preview = f.store.preview(excess)
            assertThat(preview).hasSize(501)
            assertThat(preview.last().number).isEqualTo(502)
            assertThat(preview.last().item).isNull()
            assertThat(runCatching { f.store.save("home", null, image(), excess, 10) }.exceptionOrNull())
                .isInstanceOf(ReceiptFailure::class.java)
            assertThat(f.history.snapshot().trips).isEmpty()
        }
    }

    @Test fun unsupported_images_and_exhausted_budget_never_send_the_receipt() = runTest {
        var images = false
        var calls = 0
        val client = object : LlmClient {
            override suspend fun probe() = ModelCapabilities(true, true, "qa")
            override suspend fun probeImages() = ModelCapabilities(true, true, "qa", supportsImages = images)
            override suspend fun parseUtterance(utterance: String) = emptyList<ParsedItem>()
            override suspend fun parseImage(image: ModelImage): List<ParsedItem> { calls++; return listOf(ParsedItem("milk")) }
        }
        Fixture(access = { RecipeModelAccess(client) }, budget = ModelBudget(2)).use { f ->
            var problem: ReceiptProblem? = null
            try { f.store.read(image()) } catch (failure: ReceiptFailure) { problem = failure.problem }
            assertThat(problem).isEqualTo(ReceiptProblem.NO_IMAGES)
            images = true
            try { f.store.read(image()) } catch (failure: ReceiptFailure) { problem = failure.problem }
            assertThat(problem).isEqualTo(ReceiptProblem.BUDGET)
            assertThat(calls).isEqualTo(0)
        }
    }

    @Test fun one_remaining_attempt_does_not_spend_a_probe() = runTest {
        var probes = 0
        val budget = ModelBudget(1)
        val client = object : LlmClient {
            override suspend fun probe() = ModelCapabilities(true, true, "qa")
            override suspend fun probeImages(): ModelCapabilities { probes++; return ModelCapabilities(true, true, "qa", supportsImages = true) }
            override suspend fun parseUtterance(utterance: String) = emptyList<ParsedItem>()
        }
        Fixture(access = { RecipeModelAccess(client) }, budget = budget).use { f ->
            try { f.store.read(image()) } catch (_: ReceiptFailure) { }
            assertThat(probes).isEqualTo(0)
            assertThat(budget.remaining()).isEqualTo(1)
        }
    }

    @Test fun mismatched_recovery_still_observes_local_lists_and_can_be_explicitly_discarded() = runTest {
        Fixture().use { f ->
            f.list("local")
            f.items.add(ParsedItem("Bread"))
            val folder = File(context.cacheDir, "mismatch-${UUID.randomUUID()}")
            val journal = ArchiveRestoreJournal(folder)
            try {
                journal.stage(f.archive.exportJson(false), "other-account")
                val reopened = ReceiptHistoryStore(RepositoryHistoryStore(f.history, LocalUtteranceParser(), f.smart,
                    io.theficos.usuals.ui.shopping.ShoppingToolsStore()), f.store, f.db, f.imports, journal)
                val shopping = reopened.observeShopping().first()
                assertThat(shopping.items.single().name).isEqualTo("Bread")
                assertThat(reopened.recovery.value.accountMismatch).isTrue()
                assertThat(journal.read("other-account")).isNotNull()
                reopened.discardRecovery()
                assertThat(journal.read("local")).isNull()
                assertThat(f.items.items().single().name).isEqualTo("Bread")
            } finally { folder.deleteRecursively() }
        }
    }

    @Test fun changing_account_during_preview_cannot_commit_or_stage_the_old_restore() = runTest {
        Fixture().use { f ->
            f.list("local")
            val text = f.archive.exportJson(false)
            var account = "before"
            val folder = File(context.cacheDir, "switch-${UUID.randomUUID()}")
            val journal = ArchiveRestoreJournal(folder)
            val base = RepositoryHistoryStore(f.history, LocalUtteranceParser(), f.smart, io.theficos.usuals.ui.shopping.ShoppingToolsStore())
            val delegate = object : ScopedHistoryStore by base {
                override suspend fun previewJson(text: String): ShoppingArchivePreview { val preview = base.previewJson(text); account = "after"; return preview }
            }
            val restored = ReceiptHistoryStore(delegate, f.store, f.db, f.imports, journal, { account })
            try {
                var rejected = false
                try { restored.importJson(text) } catch (failure: ShoppingArchiveFailure) { rejected = failure.problem == ArchiveProblem.RECOVERY }
                assertThat(rejected).isTrue()
                assertThat(journal.read("before")).isNull()
                assertThat(f.db.listDao().all().map { it.id }).containsExactly("local")
            } finally { folder.deleteRecursively() }
        }
    }

    @Test fun interrupted_second_photo_write_keeps_a_replayable_journal() = runTest {
        Fixture().use { source -> Fixture().use { destination ->
            source.list("home")
            val first = source.store.save("home", null, image(), "milk", 10)
            val second = source.store.save("home", null, image(), "bread", 11)
            val archive = source.archive.exportJson()
            destination.list("empty")
            val journalFolder = File(context.cacheDir, "journal-${UUID.randomUUID()}")
            val journal = ArchiveRestoreJournal(journalFolder)
            fun key(value: String) = java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
            val obstruction = File(File(destination.root, key("home")), key(first) + ".jpg.new")
            assertThat(obstruction.mkdirs()).isTrue()
            val restored = ReceiptHistoryStore(RepositoryHistoryStore(destination.history, LocalUtteranceParser(), destination.smart,
                io.theficos.usuals.ui.shopping.ShoppingToolsStore()), destination.store, destination.db, destination.imports, journal)
            try {
                var failed = false
                try { restored.importJson(archive) } catch (_: Exception) { failed = true }
                assertThat(failed).isTrue()
                assertThat(journal.read("local")).isNotNull()
                assertThat(destination.files.load("home", second)).isNotNull()
                assertThat(destination.db.historyDao().purchases("home")).isEmpty()
                obstruction.deleteRecursively()
                restored.recover()
                assertThat(journal.read("local")).isNull()
                assertThat(destination.files.load("home", first)).isNotNull()
                assertThat(destination.files.load("home", second)).isNotNull()
                assertThat(destination.db.historyDao().purchases("home")).hasSize(2)
            } finally { journalFolder.deleteRecursively() }
        } }
    }

    @Test fun atomic_backup_survives_pruning_and_recovers_after_an_interrupted_replace() {
        val root = File(context.cacheDir, UUID.randomUUID().toString())
        val files = ReceiptFiles(root)
        val original = image()
        try {
            files.save("list", "trip", original)
            val target = root.walkTopDown().single { it.isFile }
            val backup = File(target.path + ".bak")
            assertThat(target.renameTo(backup)).isTrue()
            assertThat(files.ids("list", setOf("trip"))).containsExactly("trip")
            files.prune(mapOf("list" to setOf("trip")))
            assertThat(files.has("list", "trip")).isTrue()
            assertThat(files.load("list", "trip")!!.bytes()).isEqualTo(original.bytes())
        } finally { files.clear() }
    }

    @Test fun scoped_files_cannot_leak_between_lists_and_clear_removes_all_copies() {
        val root = File(context.cacheDir, UUID.randomUUID().toString())
        val files = ReceiptFiles(root)
        files.save("list A/../../", "trip", image())
        assertThat(files.load("list B", "trip")).isNull()
        assertThat(root.listFiles()!!.single().canonicalFile.parentFile).isEqualTo(root.canonicalFile)
        files.clear()
        assertThat(root.exists()).isFalse()
    }
}
