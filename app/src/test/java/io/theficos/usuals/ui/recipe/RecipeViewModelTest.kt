package io.theficos.usuals.ui.recipe

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.ItemId
import io.theficos.usuals.parse.LocalUtteranceParser
import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.recipe.IngredientReason
import io.theficos.usuals.recipe.IngredientReview
import io.theficos.usuals.ui.list.*
import io.theficos.usuals.ui.shopping.ShoppingToolsStore
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test

class RecipeViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @Test fun failedScalingKeepsReviewAndShowsTheFailure() = runTest(main.dispatcher) {
        val quantity = io.theficos.usuals.model.Quantity(200_000.0, io.theficos.usuals.model.MeasureUnit.GRAM)
        val rows = listOf(IngredientReview("flour", "flour", ParsedItem("flour", quantity), IngredientReason.NONE))
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun markdown(text: String, emojiQuantities: Boolean) = RecipeLoad.Review("", null, "1", rows)
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), FakeSpeechSource(false),
            recipeStore = recipe, compute = main.dispatcher)
        vm.onSharedText("[ ] flour")
        vm.onRecipeScale(10_000.0)
        val review = vm.state.value.recipe!!.result as RecipeLoad.Review
        assertThat(review.changeFailed).isTrue()
        assertThat(review.rows).isEqualTo(rows)
        vm.onRecipeScale(2.0)
        assertThat((vm.state.value.recipe!!.result as RecipeLoad.Review).changeFailed).isFalse()
    }

    @Test fun `single-line quick shares retain every locally parsed item and require review`() = runTest(main.dispatcher) {
        var proposals = emptyList<ParsedItem>()
        var added = emptyList<ParsedItem>()
        var reviews = 0
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun markdown(text: String, emojiQuantities: Boolean): RecipeLoad = error("Quick shares use the capture parser")
            override suspend fun review(parsed: List<ParsedItem>): RecipeLoad {
                proposals = parsed
                reviews++
                return RecipeLoad.Review("", null, null, parsed.map { IngredientReview(it.name, it.name, it, IngredientReason.NONE) })
            }
            override suspend fun add(rows: List<IngredientReview>, scope: String) { added = rows.map { it.item } }
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), FakeSpeechSource(false), recipeStore = recipe, compute = main.dispatcher)
        vm.onSharedText("leche, huevos y pan")
        assertThat(proposals.map { it.name }).containsExactly("leche", "huevos", "pan").inOrder()
        vm.onReadRecipeMarkdown()
        assertThat(reviews).isEqualTo(2)
        assertThat((vm.state.value.recipe!!.result as RecipeLoad.Review).rows.map { it.item.name })
            .containsExactly("leche", "huevos", "pan").inOrder()
        assertThat(added).isEmpty()
        vm.onDismissRecipe()
        assertThat(added).isEmpty()
        vm.onSharedText("leche, huevos y pan")
        vm.onAddRecipe()
        assertThat(added.map { it.name }).containsExactly("leche", "huevos", "pan").inOrder()
    }
    @Test fun `notes and Markdown links stay local and need confirmation`() = runTest(main.dispatcher) {
        var received: String? = null
        var added = emptyList<ParsedItem>()
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun read(url: String): RecipeLoad = error("A note must not fetch embedded links")
            override suspend fun markdown(text: String, emojiQuantities: Boolean): RecipeLoad {
                received = text
                return RecipeLoad.Review("", null, null, listOf(IngredientReview("milk", "2 l milk", ParsedItem("milk"), IngredientReason.NONE)))
            }
            override suspend fun add(rows: List<IngredientReview>, scope: String) { added = rows.map { it.item } }
        }
        val store = FakeItemStore()
        val vm = ListViewModel(store, LocalUtteranceParser(), FakeSpeechSource(false), recipeStore = recipe, compute = main.dispatcher)
        vm.onOpenRecipe()
        assertThat(vm.state.value.recipe!!.source).isEqualTo(RecipeSource.MARKDOWN)
        for (note in listOf("milk\neggs", "# Shopping\n- [milk](https://example.invalid)",
            "- [milk](https://example.invalid)", "- https://example.invalid", "Shopping\nhttps://example.invalid",
            "Buy milk https://example.invalid/tracker", "milk\u2028https://example.invalid", "> milk, eggs", "<b>milk</b>, eggs")) {
            vm.onSharedText(note)
            assertThat(received).isEqualTo(note)
            assertThat(vm.state.value.recipe!!.source).isEqualTo(RecipeSource.MARKDOWN)
            assertThat(vm.state.value.recipe!!.selected).containsExactly(0)
            vm.onDismissRecipe()
            assertThat(added).isEmpty()
            assertThat(store.current).isEmpty()
        }
        vm.onSharedText("2 l milk")
        assertThat(added).isEmpty()
        vm.onAddRecipe()
        assertThat(added).containsExactly(ParsedItem("milk"))
    }
    @Test fun `sharing a URL reviews ingredients without adding and defaults pantry off`() = runTest(main.dispatcher) {
        var added = emptyList<ParsedItem>()
        val rows = listOf(IngredientReview("onion", "1 onion", ParsedItem("onion"), IngredientReason.NONE),
            IngredientReview("salt", "salt", ParsedItem("salt"), IngredientReason.PANTRY),
            IngredientReview("milk", "milk", ParsedItem("milk"), IngredientReason.ON_LIST))
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun read(url: String) = RecipeLoad.Review(url, "Soup", "4", rows)
            override suspend fun add(rows: List<IngredientReview>, scope: String) { added = rows.map { it.item } }
        }
        val store = FakeItemStore()
        val vm = ListViewModel(store, LocalUtteranceParser(), FakeSpeechSource(false), recipeStore = recipe, compute = main.dispatcher)
        vm.onSharedText("https://example.org/recipe")
        assertThat(store.current).isEmpty()
        assertThat(vm.state.value.recipe!!.selected).containsExactly(0)
        vm.onRecipeToggle(2)
        assertThat(vm.state.value.recipe!!.selected).containsExactly(0)
        vm.onAddRecipe()
        assertThat(added).containsExactly(ParsedItem("onion"))
        assertThat(vm.state.value.recipe).isNull()
    }

    @Test fun `adding closes the sheet at once and keeps going when another import opens`() = runTest(main.dispatcher) {
        val release = CompletableDeferred<Unit>()
        var added = emptyList<IngredientReview>()
        val row = IngredientReview("onion", "onion", ParsedItem("onion"), IngredientReason.NONE, checked = true)
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun markdown(text: String, emojiQuantities: Boolean) = RecipeLoad.Review("", null, null, listOf(row))
            override suspend fun add(rows: List<IngredientReview>, scope: String) { release.await(); added = rows }
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), FakeSpeechSource(false), recipeStore = recipe, compute = main.dispatcher)
        vm.onSharedText("[x] onion\n[ ] leeks")
        vm.onAddRecipe()
        assertThat(vm.state.value.recipe).isNull()
        vm.onOpenRecipe(); vm.onDismissRecipe()
        release.complete(Unit)
        assertThat(added).containsExactly(row)
    }
    @Test fun `confirmed recipe keeps the source scope when selection changes before storage writes`() = runTest(main.dispatcher) {
        val release = CompletableDeferred<Unit>()
        val snapshots = kotlinx.coroutines.flow.MutableStateFlow(io.theficos.usuals.model.ShoppingSnapshot(listId = "groceries"))
        var savedScope: String? = null
        val row = IngredientReview("milk", "milk", ParsedItem("milk"), IngredientReason.NONE)
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun markdown(text: String, emojiQuantities: Boolean) = RecipeLoad.Review("", null, null, listOf(row))
            override suspend fun add(rows: List<IngredientReview>, scope: String) {
                release.await()
                savedScope = scope
            }
        }
        val history = object : io.theficos.usuals.ui.history.ScopedHistoryStore,
            io.theficos.usuals.ui.history.HistoryStore by io.theficos.usuals.ui.history.NoHistoryStore {
            override fun observeShopping() = snapshots
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), FakeSpeechSource(false), recipeStore = recipe,
            historyStore = history, compute = main.dispatcher)
        vm.onSharedText("[ ] milk")
        vm.onAddRecipe()
        snapshots.value = io.theficos.usuals.model.ShoppingSnapshot(listId = "shared")
        release.complete(Unit)
        assertThat(savedScope).isEqualTo("groceries")
    }

    @Test fun `the emoji quantity choice is remembered and rereads the note`() = runTest(main.dispatcher) {
        val choices = mutableListOf<Boolean>()
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun markdown(text: String, emojiQuantities: Boolean): RecipeLoad { choices += emojiQuantities; return RecipeLoad.Review("", null, null, emptyList()) }
        }
        val tools = ShoppingToolsStore()
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), FakeSpeechSource(false), recipeStore = recipe, shoppingTools = tools, background = main.dispatcher, compute = main.dispatcher)
        vm.onOpenRecipe(); vm.onRecipeMarkdown("- Beer 🍺🍺"); vm.onReadRecipeMarkdown()
        vm.onEmojiQuantities(true)
        assertThat(choices).containsExactly(false, true).inOrder()
        assertThat(vm.state.value.recipe!!.result).isInstanceOf(RecipeLoad.Review::class.java)
        assertThat(tools.state.value.emojiQuantities).isTrue()
    }

    @Test fun `closing a pending recipe cancels it and a new import remains usable`() = runTest(main.dispatcher) {
        val pending = CompletableDeferred<RecipeLoad>()
        var cancelled = false
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun read(url: String): RecipeLoad = if (url.endsWith("/slow")) {
                try { pending.await() } finally { cancelled = true }
            } else RecipeLoad.Review(url, "Next recipe", null, emptyList())
        }
        val items = FakeItemStore()
        val vm = ListViewModel(items, LocalUtteranceParser(), FakeSpeechSource(false), recipeStore = recipe, compute = main.dispatcher)
        vm.onOpenRecipe("https://example.org/slow")
        assertThat(vm.state.value.recipe!!.busy).isTrue()
        vm.onDismissRecipe()
        assertThat(cancelled).isTrue()
        assertThat(vm.state.value.recipe).isNull()
        vm.onOpenRecipe("https://example.org/next")
        pending.complete(RecipeLoad.Failed())
        assertThat((vm.state.value.recipe!!.result as RecipeLoad.Review).title).isEqualTo("Next recipe")
        assertThat(items.current).isEmpty()
    }
    @Test fun `photo selection stays local and nothing is added until the reviewed proposal is confirmed`() = runTest(main.dispatcher) {
        var calls = 0; var added = emptyList<ParsedItem>()
        val image = io.theficos.usuals.llm.ModelImage("image/png", byteArrayOf(1))
        val row = IngredientReview("onion", "onion", ParsedItem("onion"), IngredientReason.NONE)
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun photoPreview(uri: String) = RecipeLoad.Photo(image)
            override suspend fun photo(image: io.theficos.usuals.llm.ModelImage): RecipeLoad { calls++; return RecipeLoad.Review("", null, null, listOf(row), true) }
            override suspend fun add(rows: List<IngredientReview>, scope: String) { added = rows.map { it.item } }
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), FakeSpeechSource(false), recipeStore = recipe, compute = main.dispatcher)
        vm.onOpenRecipe(); vm.onRecipeSource(RecipeSource.PHOTO); vm.onRecipePhoto("content://test/photo")
        assertThat(vm.state.value.recipe!!.result).isInstanceOf(RecipeLoad.Photo::class.java)
        assertThat(calls).isEqualTo(0); assertThat(added).isEmpty()
        vm.onRecipeModel()
        assertThat(calls).isEqualTo(1); assertThat(added).isEmpty()
        vm.onAddRecipe(); assertThat(added).containsExactly(ParsedItem("onion"))
    }

    @Test fun failed_second_batch_retries_only_the_unsaved_rows() = runTest(main.dispatcher) {
        val rows = (1..150).map { IngredientReview("item $it", "item $it", ParsedItem("item $it"), IngredientReason.NONE) }
        var fail = true
        val saved = mutableListOf<IngredientReview>()
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun markdown(text: String, emojiQuantities: Boolean) = RecipeLoad.Review("", null, null, rows)
            override suspend fun add(rows: List<IngredientReview>, scope: String) {
                if (saved.isNotEmpty() && fail) error("stop")
                saved.addAll(rows)
            }
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), NoSpeechSource, recipeStore = recipe, compute = main.dispatcher)
        vm.onSharedText("[ ] sample")
        vm.onAddRecipe()
        assertThat(vm.imports.value.single().done).isEqualTo(100)
        assertThat(vm.imports.value.single().failed).isTrue()
        fail = false
        vm.resolveImport(true)
        assertThat(saved).containsExactlyElementsIn(rows).inOrder()
        assertThat(vm.imports.value).isEmpty()
    }

    @Test fun changing_pantry_does_not_restore_an_unrelated_deselected_note() = runTest(main.dispatcher) {
        val rows = listOf(
            IngredientReview("milk", "milk; bread", ParsedItem("milk"), IngredientReason.NONE, true, setOf(0)),
            IngredientReview("bread", "bread", ParsedItem("bread"), IngredientReason.NONE, false, setOf(1)),
        )
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun markdown(text: String, emojiQuantities: Boolean) = RecipeLoad.Review("", null, null, rows)
            override suspend fun pantry(review: RecipeLoad.Review, key: String, keep: Boolean) =
                review.copy(rows = listOf(rows.first().copy(reason = IngredientReason.PANTRY), rows.last()))
            override suspend fun revise(review: RecipeLoad.Review, index: Int, item: ParsedItem) =
                review.copy(rows = listOf(rows.first().copy(checked = false, sourceIndexes = setOf(0, 1))))
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), NoSpeechSource, recipeStore = recipe, compute = main.dispatcher)
        vm.onSharedText("[x] milk; bread\n[ ] bread")
        vm.onRecipeToggle(0)
        vm.onRecipePantry("milk", true)
        assertThat(vm.state.value.recipe!!.selected).containsExactly(1)
        vm.onRecipeEdit(1, ParsedItem("milk"))
        assertThat(vm.state.value.recipe!!.selected).containsExactly(0)
    }

    @Test fun only_explicit_read_sends_the_edited_excerpt() = runTest(main.dispatcher) {
        val sent = mutableListOf<String>()
        val local = mutableListOf<String>()
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun read(url: String) = RecipeLoad.Unstructured(url, "Menu\n1 tomato\nComment")
            override fun disclosure() = ModelDisclosure(true, null, "example")
            override suspend fun model(url: String, text: String): RecipeLoad {
                sent += text
                return RecipeLoad.Failed(modelProblem = RecipeModelProblem.EMPTY)
            }
            override suspend fun markdown(text: String, emojiQuantities: Boolean): RecipeLoad {
                local += text
                return RecipeLoad.Review("", null, null, emptyList())
            }
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), NoSpeechSource, recipeStore = recipe, compute = main.dispatcher)
        vm.onOpenRecipe("https://example.org/recipe")
        vm.onRecipeExcerpt("1 tomato")
        vm.onDismissRecipe()
        vm.onOpenRecipe("https://example.org/recipe")
        vm.onRecipeExcerpt("1 tomato")
        vm.onReviewExcerpt()
        assertThat(local).containsExactly("1 tomato")
        vm.onOpenRecipe("https://example.org/recipe")
        vm.onRecipeExcerpt("1 tomato")
        assertThat(sent).isEmpty()
        vm.onRecipeModel()
        assertThat(sent).containsExactly("1 tomato")
        val retained = vm.state.value.recipe!!.result as RecipeLoad.Unstructured
        assertThat(retained.text).isEqualTo("1 tomato")
        assertThat(retained.failure?.modelProblem).isEqualTo(RecipeModelProblem.EMPTY)
    }

    @Test fun a_model_that_refuses_says_why() = runTest(main.dispatcher) {
        val spent = io.theficos.usuals.llm.ModelProblem(io.theficos.usuals.llm.ModelProblem.Kind.MONTHLY_BUDGET_EXHAUSTED, 429)
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun read(url: String) = RecipeLoad.Unstructured(url, "1 tomato")
            override fun disclosure() = ModelDisclosure(true, null, "example")
            override suspend fun model(url: String, text: String): RecipeLoad = throw io.theficos.usuals.llm.ModelCallException(spent)
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), NoSpeechSource, recipeStore = recipe, compute = main.dispatcher)
        vm.onOpenRecipe("https://example.org/recipe")
        vm.onRecipeModel()
        val retained = vm.state.value.recipe!!.result as RecipeLoad.Unstructured
        assertThat(retained.failure).isEqualTo(RecipeLoad.Failed(callProblem = spent))
    }

    @Test fun `only a link that cannot be read blames the site and an address needs no scheme`() = runTest(main.dispatcher) {
        val read = mutableListOf<String>()
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun read(url: String): RecipeLoad { read += url; error("offline") }
            override suspend fun photoPreview(uri: String): RecipeLoad = error("unreadable")
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), NoSpeechSource, recipeStore = recipe, compute = main.dispatcher)
        vm.onOpenRecipe()
        vm.onRecipeSource(RecipeSource.PHOTO)
        vm.onRecipePhoto("content://photo")
        assertThat(vm.state.value.recipe!!.result).isEqualTo(RecipeLoad.Failed())
        vm.onRecipeSource(RecipeSource.URL)
        for (typed in listOf(" example.org/soup?from=https://example.org ", "HTTP://example.org", "ftp://example.org")) {
            vm.onRecipeUrl(typed)
            vm.onReadRecipe()
        }
        assertThat(read).containsExactly("https://example.org/soup?from=https://example.org", "HTTP://example.org", "ftp://example.org").inOrder()
        assertThat(vm.state.value.recipe!!.result).isEqualTo(RecipeLoad.Failed(io.theficos.usuals.recipe.RecipeProblem.UNREACHABLE))
    }

    @Test fun `servings can be changed again and everything worth buying is chosen at once`() = runTest(main.dispatcher) {
        val rows = listOf(IngredientReason.NONE, IngredientReason.RECENT, IngredientReason.PANTRY, IngredientReason.ON_LIST).map {
            IngredientReview(it.name, it.name, ParsedItem(it.name.lowercase(), io.theficos.usuals.model.Quantity.pieces(2)), it) }
        val recipe = object : RecipeStore by NoRecipeStore {
            override suspend fun markdown(text: String, emojiQuantities: Boolean) = RecipeLoad.Review("", null, "Serves 2", rows)
        }
        val vm = ListViewModel(FakeItemStore(), LocalUtteranceParser(), NoSpeechSource, recipeStore = recipe, compute = main.dispatcher)
        vm.onSharedText("[ ] flour")
        fun review() = vm.state.value.recipe!!.result as RecipeLoad.Review
        vm.onRecipeScale(4.0)
        assertThat(review().servings).isEqualTo("4")
        vm.onRecipeScale(2.5)
        assertThat(review().servings).isEqualTo("2.5")
        vm.onRecipeScale(10.0)
        assertThat(review().servings).isEqualTo("10")
        assertThat(review().rows.first().item.quantity!!.amount).isWithin(1e-9).of(10.0)

        assertThat(vm.state.value.recipe!!.selected).containsExactly(0)
        vm.onRecipeToggleAll()
        assertThat(vm.state.value.recipe!!.selected).containsExactly(0, 1)
        vm.onRecipeToggleAll()
        assertThat(vm.state.value.recipe!!.selected).isEmpty()
    }
}
