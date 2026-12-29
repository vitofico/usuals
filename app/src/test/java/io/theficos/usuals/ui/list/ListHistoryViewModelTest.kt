package io.theficos.usuals.ui.list

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.*
import io.theficos.usuals.parse.LocalUtteranceParser
import io.theficos.usuals.ui.history.FakeHistoryStore
import io.theficos.usuals.ui.history.InMemoryPromptMemory
import kotlinx.coroutines.flow.MutableStateFlow
import io.theficos.usuals.ui.history.ScopedHistoryStore
import io.theficos.usuals.ui.history.HistoryStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Rule
import org.junit.Test

class ListHistoryViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val now = 1_700_000_000_000L
    private fun vm(items: FakeItemStore, history: FakeHistoryStore, memory: InMemoryPromptMemory = InMemoryPromptMemory()) =
        ListViewModel(items, LocalUtteranceParser(), FakeSpeechSource(), clock = { now }, historyStore = history, prompts = memory, compute = main.dispatcher)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun `buy next time is a durable local view choice and never checks or purchases the row`() = runTest(main.dispatcher) {
        val store = FakeItemStore(listOf(item("milk", "milk")))
        val history = FakeHistoryStore()
        val tools = io.theficos.usuals.ui.shopping.ShoppingToolsStore()
        val vm = ListViewModel(store, LocalUtteranceParser(), FakeSpeechSource(), historyStore = history,
            shoppingTools = tools, background = main.dispatcher, compute = main.dispatcher)
        vm.onDefer(vm.state.value.pending.single())
        runCurrent()
        assertThat(vm.state.value.pending).isEmpty()
        assertThat(vm.state.value.deferred.single().checked).isFalse()
        assertThat(history.finishCalls).isEqualTo(0)
        assertThat(history.data.value.purchases).isEmpty()
        history.data.value = HistorySnapshot(trips = listOf(Trip("new-shop", now)))
        runCurrent()
        assertThat(vm.state.value.pending.single().name).isEqualTo("Milk")
        assertThat(vm.state.value.deferred).isEmpty()
    }

    @Test fun `a stale batch is offered only once even after reopening and checking new rows`() = runTest(main.dispatcher) {
        val old = item("old", "milk", checked = true).copy(checkedAt = now - 13 * 60 * 60 * 1000L)
        val items = FakeItemStore(listOf(old, item("open", "bread")))
        val history = FakeHistoryStore()
        val memory = InMemoryPromptMemory()
        val first = vm(items, history, memory)
        assertThat(first.state.value.prompt!!.ids).containsExactly(old.id)
        first.onDismissPrompt()
        first.onOpened()
        assertThat(first.state.value.prompt).isNull()
        val reopened = vm(items, history, memory)
        assertThat(reopened.state.value.prompt).isNull()
        items.add(listOf(item("new", "apples", checked = true).copy(checkedAt = now)))
        assertThat(reopened.state.value.prompt).isNull()
    }

    @Test fun `checking every row leaves the checked batch available without a dialog`() = runTest(main.dispatcher) {
        val items = FakeItemStore(listOf(item("milk", "milk")))
        val viewModel = vm(items, FakeHistoryStore())
        viewModel.onCheckedRow(viewModel.state.value.pending.single(), true)
        assertThat(viewModel.state.value.prompt).isNull()
        assertThat(viewModel.state.value.checked.map { it.id }).containsExactly(ItemId("milk"))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun `items carried across completed shops stay on the list without a dialog`() = runTest(main.dispatcher) {
        val pending = item("milk", "milk", createdAt = 1000)
        val items = FakeItemStore(listOf(pending))
        val history = FakeHistoryStore()
        val viewModel = vm(items, history)
        for (count in listOf(3, 6)) {
            val trips = (1..count).map { Trip("shop-$it", pending.createdAt + it * 100L) }
            history.data.value = HistorySnapshot(trips = trips)
            runCurrent()
            assertThat(viewModel.state.value.prompt).isNull()
            assertThat(viewModel.state.value.pending.map { it.id }).containsExactly(pending.id)
        }

        val reopened = vm(items, history)
        reopened.onOpened()
        assertThat(reopened.state.value.prompt).isNull()
        assertThat(reopened.state.value.pending.map { it.id }).containsExactly(pending.id)
    }

    @Test fun `double finish is serialized and Undo targets the returned trip`() = runTest(main.dispatcher) {
        val history = FakeHistoryStore().apply { gate = CompletableDeferred() }
        val viewModel = vm(FakeItemStore(listOf(item("milk", "milk", checked = true))), history)
        viewModel.onFinishShop()
        viewModel.onFinishShop()
        assertThat(history.finishCalls).isEqualTo(1)
        assertThat(viewModel.state.value.busy).isTrue()
        history.gate!!.complete(Unit)
        assertThat(viewModel.state.value.finishedTrip!!.trip.id).isEqualTo("trip")
        viewModel.onUndoFinish()
        assertThat(history.undone).isEqualTo("trip")
        assertThat(viewModel.state.value.finishedTrip).isNull()
    }

    @Test fun `wallet is offered only for a successful finish started in shopping mode`() = runTest(main.dispatcher) {
        val tools = io.theficos.usuals.ui.shopping.ShoppingToolsStore()
        val vm = ListViewModel(FakeItemStore(listOf(item("milk", "milk", checked = true))), LocalUtteranceParser(), FakeSpeechSource(),
            historyStore = FakeHistoryStore(), shoppingTools = tools, compute = main.dispatcher)
        vm.onFinishShop()
        assertThat(vm.state.value.finishedInShoppingMode).isFalse()
        tools.mode(true)
        vm.onFinishShop()
        assertThat(vm.state.value.finishedInShoppingMode).isTrue()
        assertThat(vm.state.value.finishedTrip).isNotNull()
    }

    @Test fun `stale finish forwards only the selected rows`() = runTest(main.dispatcher) {
        val history = FakeHistoryStore()
        val viewModel = vm(FakeItemStore(), history)
        viewModel.onFinishShop(setOf(ItemId("old")))
        assertThat(history.requestedIds).containsExactly(ItemId("old"))
    }

    @Test fun `swipe removal never closes a shop`() = runTest(main.dispatcher) {
        val history = FakeHistoryStore()
        val items = FakeItemStore(listOf(item("milk", "milk")))
        val viewModel = vm(items, history)
        viewModel.onRemoveRow(viewModel.state.value.pending.single())
        assertThat(items.current).isEmpty()
        assertThat(history.finishCalls).isEqualTo(0)
    }

    @Test fun `a failed finish keeps the list and presents a recoverable error`() = runTest(main.dispatcher) {
        val items = FakeItemStore(listOf(item("milk", "milk", checked = true)))
        val history = FakeHistoryStore().apply { fail = true }
        val viewModel = vm(items, history)
        viewModel.onFinishShop()
        assertThat(items.current).hasSize(1)
        assertThat(viewModel.state.value.historyError).isTrue()
        assertThat(viewModel.state.value.busy).isFalse()
        assertThat(viewModel.state.value.finishedTrip).isNull()
    }    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun `a losing optimistic Finish has no Undo control for the other devices accepted trip`() = runTest(main.dispatcher) {
        val items = FakeItemStore(listOf(item("milk", "milk", checked = true)))
        val history = FakeHistoryStore()
        val snapshots = MutableStateFlow(ShoppingSnapshot(items = items.current, history = HistorySnapshot(trips = listOf(Trip("trip", 10_000)))))
        val scoped = object : ScopedHistoryStore, HistoryStore by history {
            override fun observeShopping() = snapshots
        }
        val vm = ListViewModel(items, LocalUtteranceParser(), FakeSpeechSource(), clock = { now }, historyStore = scoped, compute = main.dispatcher)
        vm.onFinishShop()
        assertThat(vm.state.value.finishedTrip!!.trip.id).isEqualTo("trip")
        snapshots.value = snapshots.value.copy(listId = "another-list")
        runCurrent()
        assertThat(vm.state.value.finishedTrip).isNull()
        snapshots.value = snapshots.value.copy(listId = "", history = HistorySnapshot(trips = listOf(Trip("accepted-elsewhere", 11_000))))
        runCurrent()
        assertThat(vm.state.value.finishedTrip).isNull()
    }


    @Test fun `first successful completion offers History only once even after undo`() = runTest(main.dispatcher) {
        val store = FakeItemStore(listOf(item("milk", "milk", checked = true)))
        val history = FakeHistoryStore().apply { fail = true }
        val prompts = InMemoryPromptMemory()
        val first = vm(store, history, prompts)
        first.onFinishShop()
        assertThat(first.state.value.firstShop).isFalse()
        history.fail = false
        first.onDismissHistoryError()
        first.onFinishShop()
        assertThat(first.state.value.firstShop).isTrue()
        first.onUndoFinish()
        assertThat(first.state.value.firstShop).isFalse()
        val next = vm(store, history, prompts)
        next.onFinishShop()
        assertThat(next.state.value.firstShop).isFalse()
        assertThat(next.state.value.finishedTrip).isNotNull()
    }

    @Test fun `undo refusal and preferences errors have distinct notices`() = runTest(main.dispatcher) {
        val backing = FakeHistoryStore()
        val refusing = object : HistoryStore by backing {
            override suspend fun undo(tripId: String): Boolean = false
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), FakeSpeechSource(), historyStore = refusing,
            background = main.dispatcher, compute = main.dispatcher)
        vm.onFinishShop()
        vm.onUndoFinish()
        assertThat(vm.state.value.listProblem).isEqualTo(ListProblem.UNDO)
        vm.onDismissHistoryError()
        assertThat(vm.state.value.historyError).isFalse()
        vm.updateShoppingTools { error("disk full") }
        assertThat(vm.state.value.listProblem).isEqualTo(ListProblem.PREFERENCES)
    }

    @Test fun `undoing a shop puts back the rows left for next time`() = runTest(main.dispatcher) {
        val backing = FakeHistoryStore()
        val history = object : HistoryStore by backing {
            override suspend fun finish(onlyIds: Set<ItemId>?) = FinishedTrip(Trip("new-shop", now), 1)
                .also { backing.data.value = HistorySnapshot(trips = listOf(it.trip)) }
            override suspend fun undo(tripId: String): Boolean { backing.data.value = HistorySnapshot(); return true }
        }
        val vm = ListViewModel(FakeItemStore(listOf(item("milk", "milk"), item("bread", "bread", checked = true))), LocalUtteranceParser(),
            FakeSpeechSource(), historyStore = history, background = main.dispatcher, compute = main.dispatcher)
        vm.onDefer(vm.state.value.pending.single())
        vm.onFinishShop()
        assertThat(vm.state.value.deferred).isEmpty()
        vm.onUndoFinish()
        assertThat(vm.state.value.deferred.single().name).isEqualTo("Milk")
        assertThat(vm.state.value.pending).isEmpty()
    }

    @Test fun `a shop that recorded nothing says so`() = runTest(main.dispatcher) {
        val history = object : HistoryStore by FakeHistoryStore() { override suspend fun finish(onlyIds: Set<ItemId>?): FinishedTrip? = null }
        val vm = ListViewModel(FakeItemStore(listOf(item("milk", "milk", checked = true))), LocalUtteranceParser(), FakeSpeechSource(),
            historyStore = history, compute = main.dispatcher)
        vm.onFinishShop()
        assertThat(vm.state.value.listProblem).isEqualTo(ListProblem.NOTHING_FINISHED)
        assertThat(vm.state.value.finishedTrip).isNull()
        assertThat(vm.state.value.busy).isFalse()
    }
}
