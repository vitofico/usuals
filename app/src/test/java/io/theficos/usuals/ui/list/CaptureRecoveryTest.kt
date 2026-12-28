package io.theficos.usuals.ui.list

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.*
import io.theficos.usuals.parse.LocalUtteranceParser
import io.theficos.usuals.ui.history.HistoryStore
import io.theficos.usuals.ui.history.NoHistoryStore
import io.theficos.usuals.ui.history.ScopedHistoryStore
import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.recipe.IngredientReason
import io.theficos.usuals.recipe.IngredientReview
import io.theficos.usuals.smart.ItemMemory
import io.theficos.usuals.ui.recipe.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class CaptureRecoveryTest {
    @get:Rule val main = MainDispatcherRule()
    private fun vm(store: ItemStore) = ListViewModel(store, LocalUtteranceParser(), NoSpeechSource, compute = main.dispatcher)

    @Test fun `hiding and reopening capture preserves a draft and saves it once`() = runTest(main.dispatcher) {
        val store = FakeItemStore()
        val vm = vm(store)
        vm.onType()
        vm.onDraftChange("two apples")
        vm.onDraftDismiss()
        assertThat(vm.state.value.capture).isEqualTo(CaptureState.Idle)
        assertThat(store.current).isEmpty()
        vm.onType()
        assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEqualTo("two apples")
        vm.onDraftSubmit()
        assertThat(store.current).hasSize(1)
        assertThat(store.current.single().quantity).isEqualTo(Quantity.pieces(2))
        vm.onDraftDismiss()
        vm.onType()
        assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEmpty()
    }

    @Test fun `unparseable input remains editable and a correction clears the error`() = runTest(main.dispatcher) {
        val store = FakeItemStore()
        val vm = vm(store)
        vm.onType()
        vm.onDraftChange("!!!")
        vm.onDraftSubmit()
        assertThat(vm.state.value.capture).isEqualTo(CaptureState.Typing("!!!", unrecognized = true))
        assertThat(store.current).isEmpty()
        vm.onDraftChange("milk")
        assertThat((vm.state.value.capture as CaptureState.Typing).unrecognized).isFalse()
        vm.onDraftSubmit()
        assertThat(store.current.single().name).isEqualTo("milk")
    }

    @Test fun `failed capture retains the utterance for correction or retry`() = runTest(main.dispatcher) {
        val backing = FakeItemStore()
        var fail = true
        val store = object : ItemStore by backing {
            override suspend fun capture(drafts: List<CapturedDraft>): List<Item> {
                if (fail) error("unavailable")
                return backing.capture(drafts)
            }
        }
        val vm = vm(store)
        vm.onType(); vm.onDraftChange("milk"); vm.onDraftSubmit()
        assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEqualTo("milk")
        assertThat(backing.current).isEmpty()
        fail = false
        vm.onDraftSubmit()
        assertThat(backing.current).hasSize(1)
    }

    @Test fun `cancelling dictation keeps a partial editable without saving it`() = runTest(main.dispatcher) {
        val store = FakeItemStore()
        val speech = FakeSpeechSource()
        val vm = ListViewModel(store, LocalUtteranceParser(), speech, compute = main.dispatcher)
        vm.onCaptureStart(); speech.hear("milk"); vm.onCaptureCancel()
        speech.finish("milk")
        assertThat(store.current).isEmpty()
        assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEqualTo("milk")
    }

    @Test fun `repeated submission during a slow write cannot queue the draft twice`() = runTest(main.dispatcher) {
        val backing = FakeItemStore()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        var calls = 0
        val store = object : ItemStore by backing {
            override suspend fun capture(drafts: List<CapturedDraft>): List<Item> { calls++; release.await(); return backing.capture(drafts) }
        }
        val vm = vm(store)
        vm.onType(); vm.onDraftChange("milk"); vm.onDraftSubmit(); vm.onDraftSubmit()
        assertThat((vm.state.value.capture as CaptureState.Typing).saving).isTrue()
        assertThat(calls).isEqualTo(1)
        release.complete(Unit)
        assertThat(backing.current).hasSize(1)
    }

    @Test fun `incoming automatic prompts wait while a list sheet or capture is active`() = runTest(main.dispatcher) {
        for (overlay in listOf("editor", "recipe", "review", "typing")) {
            val items = FakeItemStore()
            var offer = false
            val smart = object : SmartStore by NoSmartStore {
                override fun repeatOffers(active: List<Item>, history: HistorySnapshot) = if (offer)
                    listOf(io.theficos.usuals.smart.RepeatOffer("bread", "Bread", 7)) else emptyList()
            }
            val vm = ListViewModel(items, LocalUtteranceParser(), NoSpeechSource, smartStore = smart,
                clock = { 1_700_000_000_000L }, compute = main.dispatcher)
            when (overlay) {
                "editor" -> vm.onEditRow(ListRow(ItemId("edit"), "Milk"))
                "recipe" -> vm.onOpenRecipe()
                "review" -> vm.onOpenReview()
                else -> vm.onType()
            }
            offer = true
            items.add(listOf(item("old", "milk", checked = true).copy(checkedAt = 0)))
            vm.onOpened()
            assertThat(vm.state.value.prompt).isNull()
            assertThat(vm.state.value.repeatOffer).isNull()
        }
    }

    @Test fun `hidden drafts belong to the list where they were entered`() = runTest(main.dispatcher) {
        val snapshot = MutableStateFlow(ShoppingSnapshot("one"))
        val lists = MutableStateFlow(ListDirectory("one", listOf(NamedList("one", "One", false), NamedList("two", "Two", false))))
        val history = object : ScopedHistoryStore, HistoryStore by NoHistoryStore {
            override fun observeShopping() = snapshot
        }
        val directory = object : ListDirectoryStore {
            override fun observe() = lists
            override suspend fun select(id: String) { snapshot.value = ShoppingSnapshot(id); lists.value = lists.value.copy(selected = id) }
            override suspend fun create(name: String) = Unit
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), NoSpeechSource, historyStore = history,
            directoryStore = directory, compute = main.dispatcher)
        vm.onType(); vm.onDraftChange("apples"); vm.onDraftDismiss()
        vm.onSelectList("two"); vm.onType()
        assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEmpty()
        vm.onDraftChange("bread"); vm.onDraftDismiss()
        vm.onSelectList("one"); vm.onType()
        assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEqualTo("apples")
    }

    @Test fun `hint acceptance passes the reviewed value and version unchanged`() = runTest(main.dispatcher) {
        val accepted = mutableListOf<Triple<ItemId, Quantity, ItemVersion?>>()
        val smart = object : SmartStore by NoSmartStore {
            override suspend fun acceptQuantityHint(id: ItemId, quantity: Quantity, version: ItemVersion?) { accepted += Triple(id, quantity, version) }
        }
        val version = ItemVersion("one", "milk", emptyMap(), "life", null, emptyMap(), emptyMap(), "{}")
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), NoSpeechSource, smartStore = smart, compute = main.dispatcher)
        vm.onHintRow(ListRow(ItemId("milk"), "Milk", quantityHint = Quantity.pieces(2), version = version))
        assertThat(accepted).containsExactly(Triple(ItemId("milk"), Quantity.pieces(2), version))
    }

    @Test fun only_unparsed_items_need_correction() = runTest(main.dispatcher) {
        val store = FakeItemStore()
        val vm = vm(store)
        vm.onType()
        vm.onDraftChange("milk, 2 bags, bread,")
        vm.onDraftSubmit()
        assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEqualTo("2 bags")
        vm.onDraftChange("2 shopping bags")
        vm.onDraftSubmit()
        assertThat(store.current.map { it.name }).containsExactly("milk", "bread", "shopping bags")
    }

    @Test fun dictation_preserves_hidden_draft_and_blank_final() = runTest(main.dispatcher) {
        val store = FakeItemStore()
        val speech = FakeSpeechSource()
        val vm = ListViewModel(store, LocalUtteranceParser(), speech, compute = main.dispatcher)
        vm.onType()
        vm.onDraftChange("apples")
        vm.onDraftDismiss()
        vm.onCaptureStart()
        speech.finish("bread")
        vm.onType()
        assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEqualTo("apples")
        vm.onDraftDismiss()
        vm.onCaptureStart()
        speech.hear("two pears")
        speech.finish("")
        assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEqualTo("two pears")
        assertThat(store.current.single().name).isEqualTo("bread")
    }

    @Test fun real_permission_grant_starts_speech_after_refusal() = runTest(main.dispatcher) {
        val speech = FakeSpeechSource()
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), speech, compute = main.dispatcher)
        vm.onSpeechUnavailable()
        vm.onDraftDismiss()
        vm.onMicrophoneGranted()
        assertThat(speech.listenCount).isEqualTo(1)
        vm.onCaptureCancel()
    }

    @Test fun forced_reselection_never_moves_open_recipes_or_capture_to_the_new_list() = runTest(main.dispatcher) {
        for (directoryFirst in listOf(true, false)) {
            val snapshot = MutableStateFlow(ShoppingSnapshot("one"))
            val lists = MutableStateFlow(ListDirectory("one", listOf(NamedList("one", "One", false), NamedList("two", "Two", false))))
            val history = object : ScopedHistoryStore, HistoryStore by NoHistoryStore {
                override fun observeShopping() = snapshot
            }
            val directory = object : ListDirectoryStore {
                override fun observe() = lists
                override suspend fun select(id: String) = Unit
                override suspend fun create(name: String) = Unit
            }
            val captures = mutableListOf<CapturedDraft>()
            val store = object : ItemStore by FakeItemStore() {
                override suspend fun capture(drafts: List<CapturedDraft>): List<Item> { captures += drafts; return emptyList() }
            }
            val saved = mutableListOf<String>()
            val recipe = object : RecipeStore by NoRecipeStore {
                override suspend fun markdown(text: String, emojiQuantities: Boolean) = RecipeLoad.Review("", null, null,
                    listOf(IngredientReview("milk", "milk", ParsedItem("milk"), IngredientReason.NONE)))
                override suspend fun add(rows: List<IngredientReview>, scope: String) { saved += scope }
            }
            val vm = ListViewModel(store, LocalUtteranceParser(), NoSpeechSource, historyStore = history,
                directoryStore = directory, recipeStore = recipe, compute = main.dispatcher)
            val memory = ItemMemory("milk", "milk", 3, 1000)
            vm.onType()
            vm.onDraftChange("apples")
            vm.onSharedText("[ ] milk")
            assertThat(vm.state.value.recipe!!.scope).isEqualTo("one")
            assertThat(vm.state.value.recipe!!.selected).containsExactly(0)
            if (directoryFirst) lists.value = lists.value.copy(selected = "two") else snapshot.value = ShoppingSnapshot("two")
            assertThat(vm.hasCaptureDestination()).isFalse()
            vm.onAddRecipe()
            vm.onDraftSubmit()
            vm.onAutocomplete(memory)
            if (directoryFirst) snapshot.value = ShoppingSnapshot("two") else lists.value = lists.value.copy(selected = "two")
            assertThat(vm.state.value.recipe).isNull()
            assertThat(vm.state.value.capture).isEqualTo(CaptureState.Idle)
            vm.onAddRecipe()
            vm.onDraftSubmit()
            vm.onAutocomplete(memory)
            assertThat(captures).isEmpty()
            assertThat(saved).isEmpty()
            vm.onType()
            assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEmpty()
            vm.onDraftChange("mi")
            vm.onAutocomplete(memory)
            assertThat(captures.single().expectedScope).isEqualTo("two")
            lists.value = lists.value.copy(selected = "one")
            snapshot.value = ShoppingSnapshot("one")
            vm.onType()
            assertThat((vm.state.value.capture as CaptureState.Typing).draft).isEqualTo("apples")
            vm.onDraftSubmit()
            assertThat(captures.last().expectedScope).isEqualTo("one")
        }
    }
}
