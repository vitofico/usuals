package io.theficos.usuals.ui.list

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.*
import io.theficos.usuals.parse.LocalUtteranceParser
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class StoreFilterTest {
    @get:Rule val main = MainDispatcherRule()
    @Test fun `store filters affect shopping rows and can return to the whole living list`() = runTest(main.dispatcher) {
        val store = FakeItemStore()
        store.add(listOf(
            Item(ItemId("a"), "milk", "milk", "milk", store = "market", createdAt = 0, updatedAt = 0),
            Item(ItemId("b"), "bread", "bread", "bread", store = "bakery", createdAt = 0, updatedAt = 0),
        ))
        val vm = ListViewModel(store, LocalUtteranceParser(), FakeSpeechSource(false), compute = main.dispatcher)
        vm.onStoreFilter("market")
        assertThat(vm.state.value.pending.map { it.name }).containsExactly("Milk")
        assertThat(vm.state.value.stores).containsExactly("bakery", "market").inOrder()
        val selected = store.current.first()
        store.remove(selected.id, null)
        assertThat(vm.state.value.pending).isEmpty()
        assertThat(vm.state.value.selectedStore).isEqualTo("market")
        store.add(listOf(selected))
        assertThat(vm.state.value.pending.map { it.name }).containsExactly("Milk")
        vm.onStoreFilter(null)
        assertThat(vm.state.value.pending).hasSize(2)
    }

    @Test fun `two spellings of one store are one filter and keep what was stored`() = runTest(main.dispatcher) {
        val rows = listOf("Lidl", "lidl ", "bakery", "Zara", " ").mapIndexed { i, store -> item("$i", "item $i", position = i.toDouble()).copy(store = store) }
        val vm = ListViewModel(FakeItemStore(rows), LocalUtteranceParser(), FakeSpeechSource(false), compute = main.dispatcher)
        assertThat(vm.state.value.stores).containsExactly("bakery", "Lidl", "Zara").inOrder()
        vm.onStoreFilter("Lidl")
        assertThat(vm.state.value.pending.map { it.store }).containsExactly("Lidl", "lidl ").inOrder()
    }
}
