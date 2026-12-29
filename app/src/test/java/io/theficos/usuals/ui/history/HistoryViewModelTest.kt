package io.theficos.usuals.ui.history

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.ui.list.MainDispatcherRule
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class HistoryViewModelTest {
    @Test fun pastImportUsesDeviceZoneAtImportTime() = runTest(main.dispatcher) {
        val original = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Rome"))
            val store = FakeHistoryStore()
            val vm = HistoryViewModel(store, clock = { Instant.parse("2026-10-15T12:00:00Z").toEpochMilli() },
                workDispatcher = main.dispatcher)
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York"))
            vm.importPast("milk", "2026-10-10")
            assertThat(store.pasted?.second).isEqualTo(Instant.parse("2026-10-10T04:00:00Z").toEpochMilli())
        } finally { java.util.TimeZone.setDefault(original) }
    }

    @Test fun historyRecoversAfterTemporaryNameLookupFailure() = runTest(main.dispatcher) {
        var attempts = 0
        val source = kotlinx.coroutines.flow.MutableStateFlow(io.theficos.usuals.model.ShoppingSnapshot("list"))
        val store = object : ScopedHistoryStore, HistoryStore by FakeHistoryStore() {
            override fun observeShopping() = source
            override suspend fun listName(scope: String): String {
                if (++attempts == 1) throw java.io.IOException()
                return scope
            }
        }
        val vm = HistoryViewModel(store, workDispatcher = main.dispatcher)
        testScheduler.advanceTimeBy(1_001)
        assertThat(vm.state.value.listName).isEqualTo("list")
        source.value = source.value.copy(listId = "next")
        assertThat(vm.state.value.listName).isEqualTo("next")
    }

    @Test fun boundaryTripCanBePartialEvenIfOnePurchaseSurvives() = runTest(main.dispatcher) {
        val store = FakeHistoryStore()
        store.data.value = io.theficos.usuals.model.HistorySnapshot(
            trips = listOf(io.theficos.usuals.model.Trip("old", 1), io.theficos.usuals.model.Trip("new", 2)),
            purchases = List(io.theficos.usuals.sync.Reducer.PURCHASE_HISTORY) { index ->
                io.theficos.usuals.model.Purchase(io.theficos.usuals.model.ItemId("id-$index"),
                    if (index == 0) "old" else "new", "milk", "Milk", boughtAt = index.toLong())
            })
        assertThat(vm(store).state.value.partialTrips).containsExactly("old")
    }

    @get:Rule val main = MainDispatcherRule()
    private fun vm(store: FakeHistoryStore) = HistoryViewModel(store,
        { Instant.parse("2026-10-15T12:00:00Z").toEpochMilli() }, ZoneId.of("UTC"), workDispatcher = main.dispatcher)

    @Test fun `double tapping past import shares one operation and retry reuses it`() = runTest(main.dispatcher) {
        val fake = FakeHistoryStore()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val operations = mutableListOf<String>()
        var fail = true
        val store = object : HistoryStore by fake {
            override suspend fun importPast(text: String, date: Long, operationId: String, scope: String): io.theficos.usuals.model.FinishedTrip {
                operations += operationId
                gate.await()
                if (fail) throw java.io.IOException()
                return io.theficos.usuals.model.FinishedTrip(io.theficos.usuals.model.Trip(operationId, date), 1)
            }
        }
        val vm = HistoryViewModel(store, workDispatcher = main.dispatcher)
        vm.importPast("milk", "2026-01-15"); vm.importPast("milk", "2026-01-15")
        assertThat(operations).hasSize(1)
        assertThat(vm.state.value.importing).isTrue()
        gate.complete(Unit)
        fail = false
        vm.importPast("milk", "2026-01-15")
        assertThat(operations).hasSize(2)
        assertThat(operations.distinct()).hasSize(1)
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.IMPORTED)
    }

    @Test fun `failed rebuy keeps surviving selection and never selects a different list`() = runTest(main.dispatcher) {
        val milk = io.theficos.usuals.model.Purchase(io.theficos.usuals.model.ItemId("milk"), "trip", "milk", "Milk", boughtAt = 1)
        val bread = milk.copy(id = io.theficos.usuals.model.ItemId("bread"), name = "Bread")
        val snapshots = kotlinx.coroutines.flow.MutableStateFlow(io.theficos.usuals.model.ShoppingSnapshot("home", history = io.theficos.usuals.model.HistorySnapshot(purchases = listOf(milk, bread))))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val store = object : ScopedHistoryStore, HistoryStore by FakeHistoryStore() {
            override fun observeShopping() = snapshots
            override suspend fun rebuy(rows: List<io.theficos.usuals.model.Purchase>, scope: String): Int { gate.await(); throw java.io.IOException() }
        }
        val vm = HistoryViewModel(store, workDispatcher = main.dispatcher)
        vm.select("milk"); vm.select("bread"); vm.rebuy()
        snapshots.value = snapshots.value.copy(history = snapshots.value.history.copy(purchases = listOf(milk)))
        gate.complete(Unit)
        assertThat(vm.state.value.selected).containsExactly("milk")
        snapshots.value = snapshots.value.copy(listId = "other")
        assertThat(vm.state.value.selected).isEmpty()
    }

    @Test fun `deletion clears selections and stats and prevents duplicate requests`() = runTest(main.dispatcher) {
        val store = FakeHistoryStore()
        store.data.value = io.theficos.usuals.model.HistorySnapshot(trips = listOf(io.theficos.usuals.model.Trip("trip", 1)),
            purchases = listOf(io.theficos.usuals.model.Purchase(io.theficos.usuals.model.ItemId("milk"), "trip", "milk", "Milk", boughtAt = 1)))
        val vm = vm(store)
        vm.select("milk")
        vm.deleteTrip("trip", "other")
        assertThat(store.deletions).isEqualTo(0)
        store.gate = kotlinx.coroutines.CompletableDeferred()
        vm.deleteTrip("trip", ""); vm.deleteTrip("trip", "")
        assertThat(store.deletions).isEqualTo(1)
        store.gate!!.complete(Unit)
        assertThat(vm.state.value.selected).isEmpty()
        assertThat(vm.state.value.stats.shopCount).isEqualTo(0)
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.DELETED)
    }

    @Test fun `failed deletion preserves the shop and selection for retry`() = runTest(main.dispatcher) {
        val store = FakeHistoryStore()
        store.data.value = io.theficos.usuals.model.HistorySnapshot(trips = listOf(io.theficos.usuals.model.Trip("trip", 1)),
            purchases = listOf(io.theficos.usuals.model.Purchase(io.theficos.usuals.model.ItemId("milk"), "trip", "milk", "Milk", boughtAt = 1)))
        val vm = vm(store); vm.select("milk"); store.fail = true
        vm.deleteTrip("trip", "")
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.FAILED)
        assertThat(vm.state.value.selected).containsExactly("milk")
        assertThat(vm.state.value.history.trips).hasSize(1)
        store.fail = false; vm.deleteTrip("trip", "")
        assertThat(vm.state.value.history.trips).isEmpty()
    }

    @Test fun `unsupported server leaves history intact and asks for an update`() = runTest(main.dispatcher) {
        val fake = FakeHistoryStore()
        fake.data.value = io.theficos.usuals.model.HistorySnapshot(trips = listOf(io.theficos.usuals.model.Trip("trip", 1)))
        val store = object : HistoryStore by fake {
            override suspend fun deleteTrip(tripId: String, scope: String): Boolean = throw HistoryDeletionUnsupported()
        }
        val vm = HistoryViewModel(store, workDispatcher = main.dispatcher)
        vm.deleteTrip("trip", "")
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.DELETE_UNSUPPORTED)
        assertThat(vm.state.value.history.trips).hasSize(1)
        assertThat(fake.deletions).isEqualTo(0)
    }

    @Test fun `statistics follow the selected history and do not change with search`() = runTest(main.dispatcher) {
        val history = io.theficos.usuals.model.HistorySnapshot(trips = listOf(io.theficos.usuals.model.Trip("trip", 1)),
            purchases = listOf(io.theficos.usuals.model.Purchase(io.theficos.usuals.model.ItemId("milk"), "trip", "milk", "Milk", boughtAt = 1)))
        val snapshots = kotlinx.coroutines.flow.MutableStateFlow(io.theficos.usuals.model.ShoppingSnapshot("home", history = history))
        val store = object : ScopedHistoryStore, HistoryStore by FakeHistoryStore() { override fun observeShopping() = snapshots }
        val vm = HistoryViewModel(store, clock = { 100 }, workDispatcher = main.dispatcher)
        assertThat(vm.state.value.stats.shopCount).isEqualTo(1)
        vm.search("no match")
        assertThat(vm.state.value.stats.purchaseCount).isEqualTo(1)
        snapshots.value = io.theficos.usuals.model.ShoppingSnapshot("other")
        assertThat(vm.state.value.stats).isEqualTo(io.theficos.usuals.smart.ShoppingStats())
        snapshots.value = io.theficos.usuals.model.ShoppingSnapshot("home", history = history.copy(trips = emptyList(), purchases = emptyList()))
        assertThat(vm.state.value.stats.usuals).isEmpty()
    }

    @Test fun `history selections are scoped and a rebuy retains the tapped destination`() = runTest(main.dispatcher) {
        val purchase = io.theficos.usuals.model.Purchase(io.theficos.usuals.model.ItemId("milk"), "trip", "milk", "Milk", boughtAt = 1)
        val snapshots = kotlinx.coroutines.flow.MutableStateFlow(io.theficos.usuals.model.ShoppingSnapshot(listId = "home",
            history = io.theficos.usuals.model.HistorySnapshot(purchases = listOf(purchase))))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var destination: String? = null
        var calls = 0
        val store = object : ScopedHistoryStore, HistoryStore by FakeHistoryStore() {
            override fun observeShopping() = snapshots
            override suspend fun rebuy(rows: List<io.theficos.usuals.model.Purchase>, scope: String): Int {
                destination = scope; calls++; gate.await(); return rows.size
            }
        }
        val vm = HistoryViewModel(store, workDispatcher = main.dispatcher)
        vm.select("milk")
        assertThat(vm.state.value.selected).containsExactly("milk")
        snapshots.value = snapshots.value.copy(listId = "other")
        assertThat(vm.state.value.selected).isEmpty()
        vm.rebuy(); assertThat(calls).isEqualTo(0)
        snapshots.value = snapshots.value.copy(listId = "home")
        vm.select("milk") // Deselect the retained home selection.
        vm.select("milk")
        vm.rebuy(); vm.rebuy()
        assertThat(calls).isEqualTo(1)
        snapshots.value = snapshots.value.copy(listId = "other")
        gate.complete(Unit)
        assertThat(destination).isEqualTo("home")
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.REBOUGHT)
        assertThat(vm.state.value.added).isEqualTo(1)
    }

    @Test fun `history search and trip selection match trimmed accents`() = runTest(main.dispatcher) {
        val cafe = historyMatcher("  cafe ")
        assertThat(cafe("Café au lait")).isTrue()
        assertThat(cafe("Milk")).isFalse()
        assertThat(historyMatcher("Ñ")("piña")).isTrue()
        assertThat(historyMatcher("  ")("anything")).isTrue()
        val store = FakeHistoryStore()
        store.data.value = io.theficos.usuals.model.HistorySnapshot(
            trips = listOf(io.theficos.usuals.model.Trip("past", 1)),
            purchases = listOf(io.theficos.usuals.model.Purchase(io.theficos.usuals.model.ItemId("coffee"), "past", "cafe", "café", boughtAt = 1)))
        val vm = vm(store)
        vm.search(" cafe ")
        vm.selectTrip("past")
        assertThat(vm.state.value.selected).containsExactly("coffee")
    }

    @Test fun `dated import rejects future or invalid dates before writing`() = runTest(main.dispatcher) {
        val store = FakeHistoryStore()
        val vm = vm(store)
        vm.importPast("milk", "2026-10-16")
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.INVALID_DATE)
        vm.importPast("milk", "not-a-date")
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.INVALID_DATE)
        assertThat(store.pasted).isNull()
        vm.importPast("milk", "2026-01-15")
        assertThat(store.pasted).isEqualTo("milk" to Instant.parse("2026-01-15T00:00:00Z").toEpochMilli())
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.IMPORTED)
    }

    @Test fun `invalid archive errors have a structured notice`() = runTest(main.dispatcher) {
        val vm = vm(FakeHistoryStore().apply { fail = true })
        vm.importJson("invalid")
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.INVALID_FILE)
    }

    @Test fun `a past trip shows its basket overview only while the overview is on`() = runTest(main.dispatcher) {
        val milk = io.theficos.usuals.model.Gtin.parse("4006381333931")!!
        var enabled = false
        val basket = io.theficos.usuals.ui.basket.BasketSource(
            io.theficos.usuals.smart.CategoryClassifier(io.theficos.usuals.parse.InputLanguages.available),
            { gtins -> gtins.associateWith { io.theficos.usuals.enrich.CachedQuality(it,
                io.theficos.usuals.enrich.ProductQuality(novaGroup = io.theficos.usuals.enrich.NovaGroup.UNPROCESSED), false, 0) } },
            enabled = { enabled })
        val store = FakeHistoryStore()
        fun purchase(id: String, name: String, gtin: io.theficos.usuals.model.Gtin? = null) = io.theficos.usuals.model.Purchase(
            io.theficos.usuals.model.ItemId(id), "trip", io.theficos.usuals.parse.Normalizer.normalize(name), name, gtin = gtin, boughtAt = 1)
        store.data.value = io.theficos.usuals.model.HistorySnapshot(trips = listOf(io.theficos.usuals.model.Trip("trip", 1)),
            purchases = listOf(purchase("a", "milk", milk), purchase("b", "bananas"), purchase("c", "soap")))

        assertThat(HistoryViewModel(store, basket = basket, workDispatcher = main.dispatcher).state.value.baskets).isEmpty()

        enabled = true
        val overview = HistoryViewModel(store, basket = basket, workDispatcher = main.dispatcher).state.value.baskets.getValue("trip")
        assertThat(overview.processing.eligible).isEqualTo(2)
        assertThat(overview.notFood).isEqualTo(1)
        assertThat(overview.processing.unprocessed).isEqualTo(2)
        assertThat(overview.processing.freshProduce).isEqualTo(1)
        // Two known items are too few to describe.
        assertThat(overview.processing.enough).isFalse()
    }

    @Test fun `selecting matching purchases keeps other shops and toggles only the matches`() = runTest(main.dispatcher) {
        val store = FakeHistoryStore()
        fun purchase(id: String, trip: String, name: String) = io.theficos.usuals.model.Purchase(
            io.theficos.usuals.model.ItemId(id), trip, id, name, boughtAt = 1)
        store.data.value = io.theficos.usuals.model.HistorySnapshot(
            trips = listOf(io.theficos.usuals.model.Trip("A", 1), io.theficos.usuals.model.Trip("B", 2)),
            purchases = listOf(purchase("1", "A", "Milk"), purchase("2", "B", "Apples"),
                purchase("3", "B", "Apple juice"), purchase("4", "B", "Lemon")))
        val vm = vm(store)
        vm.select("1")
        vm.search("apple")
        vm.selectTrip("B")
        assertThat(vm.state.value.selected).containsExactly("1", "2", "3")
        vm.selectTrip("B")
        assertThat(vm.state.value.selected).containsExactly("1")
        vm.clearSelection()
        assertThat(vm.state.value.selected).isEmpty()
    }

    @Test fun `the same notice twice is told twice and a recreated screen repeats none`() = runTest(main.dispatcher) {
        val vm = vm(FakeHistoryStore())
        vm.importPast("milk", "not-a-date")
        val first = vm.state.value.noticeId
        assertThat(vm.claimNotice(first)).isTrue()
        assertThat(vm.claimNotice(first)).isFalse()
        vm.importPast("milk", "not-a-date")
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.INVALID_DATE)
        assertThat(vm.claimNotice(vm.state.value.noticeId)).isTrue()
    }

    @Test fun `a history that keeps failing to load is reported once`() = runTest(main.dispatcher) {
        var reads = 0
        val store = object : HistoryStore by FakeHistoryStore() {
            override fun observe() = kotlinx.coroutines.flow.flow<io.theficos.usuals.model.HistorySnapshot> {
                // The fifth attempt, 15 seconds in, ends the retries and with them the virtual clock.
                if (++reads < 5) throw java.io.IOException()
                emit(io.theficos.usuals.model.HistorySnapshot())
            }
        }
        val vm = HistoryViewModel(store, workDispatcher = main.dispatcher)
        testScheduler.advanceTimeBy(10_001)
        assertThat(reads).isGreaterThan(2)
        assertThat(vm.state.value.loaded).isFalse()
        assertThat(vm.state.value.notice).isNotNull()
        assertThat(vm.state.value.noticeId).isEqualTo(1)
    }

    private open class MemoryFiles(val archive: ByteArray = ByteArray(0)) : HistoryFiles {
        val written = java.io.ByteArrayOutputStream()
        override val temporary = java.io.File(System.getProperty("java.io.tmpdir")!!)
        override fun read(uri: String) = archive.inputStream()
        override fun write(uri: String): java.io.OutputStream = written
        /** Each discarded document, and whether the export had opened it. */
        val discarded = mutableListOf<Pair<String, Boolean>>()
        override fun discard(uri: String, opened: Boolean) { discarded += uri to opened }
    }

    @Test fun `an export outlives the screen that started it`() = runTest(main.dispatcher) {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val store = object : HistoryStore by FakeHistoryStore() {
            override suspend fun writeArchive(output: java.io.OutputStream, includeReceipts: Boolean) { gate.await(); output.write("archive".toByteArray()) }
        }
        val files = MemoryFiles()
        val vm = HistoryViewModel(store, workDispatcher = main.dispatcher, files = files, fileDispatcher = main.dispatcher)
        vm.exportArchive("content://example/archive", true, null)
        assertThat(vm.transferring.value).isTrue()
        gate.complete(Unit)
        assertThat(files.written.toString()).isEqualTo("archive")
        assertThat(vm.transferring.value).isFalse()
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.EXPORTED)
    }

    @Test fun `a protected archive waits for the right passphrase and never keeps it`() = runTest(main.dispatcher) {
        val folder = java.nio.file.Files.createTempDirectory("history").toFile()
        val plain = java.io.File(folder, "plain").apply { writeText("{}") }
        val protectedFile = java.io.ByteArrayOutputStream().also { ArchiveFileCodec.writeFile(plain, it, "right one".toCharArray(), folder) }.toByteArray()
        val vm = HistoryViewModel(FakeHistoryStore(), workDispatcher = main.dispatcher, files = MemoryFiles(protectedFile), fileDispatcher = main.dispatcher)
        vm.readArchive("content://example/archive")
        assertThat(vm.lockedArchive.value).isEqualTo(LockedArchive("content://example/archive"))
        val wrong = "wrong one".toCharArray()
        vm.readArchive("content://example/archive", wrong)
        assertThat(vm.lockedArchive.value!!.rejected).isTrue()
        assertThat(wrong.all { it == '\u0000' }).isTrue()
        vm.readArchive("content://example/archive", "right one".toCharArray())
        assertThat(vm.lockedArchive.value).isNull()
        assertThat(vm.pendingImport.value!!.text).isEqualTo("{}")
        assertThat(vm.state.value.notice).isNull()
        folder.deleteRecursively()
    }

    @Test fun `a failed read stays told while other notices come and go and a new failure is told again`() = runTest(main.dispatcher) {
        val source = kotlinx.coroutines.flow.MutableStateFlow(0)
        val store = object : HistoryStore by FakeHistoryStore() {
            override fun observe() = source.map { if (it % 2 == 0) throw java.io.IOException() else io.theficos.usuals.model.HistorySnapshot() }
        }
        val vm = HistoryViewModel(store, workDispatcher = main.dispatcher)
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.FAILED)
        vm.fileFailed(java.io.IOException(), reading = true)
        val told = vm.state.value.noticeId
        testScheduler.advanceTimeBy(5_001)
        assertThat(vm.state.value.noticeId).isEqualTo(told)
        source.value = 1
        testScheduler.advanceTimeBy(20_001)
        assertThat(vm.state.value.loaded).isTrue()
        source.value = 2
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.FAILED)
        assertThat(vm.state.value.noticeId).isGreaterThan(told)
        source.value = 3
        testScheduler.advanceTimeBy(20_001)
    }

    @Test fun `a failed export removes the document it leaves behind`() = runTest(main.dispatcher) {
        val unread = object : HistoryStore by FakeHistoryStore() {
            override suspend fun writeArchive(output: java.io.OutputStream, includeReceipts: Boolean) = throw java.io.IOException()
        }
        val untouched = MemoryFiles()
        val vm = HistoryViewModel(unread, workDispatcher = main.dispatcher, files = untouched, fileDispatcher = main.dispatcher)
        vm.exportArchive("content://example/archive", true, null)
        assertThat(untouched.discarded).containsExactly("content://example/archive" to false)
        assertThat(vm.state.value.notice).isEqualTo(HistoryNotice.FILE_WRITE)

        val full = object : MemoryFiles() {
            override fun write(uri: String) = object : java.io.OutputStream() { override fun write(b: Int) = throw java.io.IOException("full") }
        }
        val readable = object : HistoryStore by FakeHistoryStore() {
            override suspend fun writeArchive(output: java.io.OutputStream, includeReceipts: Boolean) = output.write("archive".toByteArray())
        }
        HistoryViewModel(readable, workDispatcher = main.dispatcher, files = full, fileDispatcher = main.dispatcher)
            .exportArchive("content://example/archive", true, null)
        assertThat(full.discarded).containsExactly("content://example/archive" to true)
    }

    @Test fun `a protected export without its passphrase writes nothing and removes the empty document`() = runTest(main.dispatcher) {
        val files = MemoryFiles()
        val vm = HistoryViewModel(FakeHistoryStore(), workDispatcher = main.dispatcher, files = files, fileDispatcher = main.dispatcher)
        vm.exportArchive("content://example/archive", true, null, protect = true)
        assertThat(files.written.size()).isEqualTo(0)
        assertThat(files.discarded).containsExactly("content://example/archive" to false)
        assertThat(vm.transferring.value).isFalse()
    }
}
