package io.theficos.usuals.ui.list

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.ItemId
import io.theficos.usuals.smart.ItemMemory
import io.theficos.usuals.ui.shopping.ListDensity
import io.theficos.usuals.ui.shopping.ShoppingPreferences
import io.theficos.usuals.ui.theme.UsualsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en-w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuietListScreenTest {
    @get:Rule val compose = createComposeRule()
    private val row = ListRow(ItemId("milk"), "Milk")

    @Test fun secondary_features_are_labelled_in_the_menu_instead_of_permanent_toolbars() {
        val opened = mutableListOf<String>()
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(header = ListHeader("Groceries", 1), pending = listOf(row)), ListActions(
                onOpenRecipe = { opened += "import" }, onOpenHistory = { opened += "history" },
                onShoppingTools = { opened += "favourites" }, onShoppingMode = { opened += "shopping" },
                onShareList = { opened += "share" }, onOpenSettings = { opened += "settings" }))
        } }
        compose.onNodeWithText("Milk").assertIsDisplayed()
        compose.onNodeWithText("Start shopping").assertDoesNotExist()
        compose.onNodeWithContentDescription("Share").assertDoesNotExist()
        for ((label, expected) in listOf("Import recipe or list" to "import", "History" to "history", "Favourites and shopping tools" to "favourites",
            "Start shopping" to "shopping", "Share" to "share", "Settings" to "settings")) {
            compose.onNodeWithContentDescription("More options").performClick()
            compose.onNodeWithText(label).performScrollTo().performClick()
            assertThat(opened.last()).isEqualTo(expected)
        }
    }

    @Test fun increased_density_keeps_tappable_rows_and_their_notes() {
        val density = mutableStateOf(ListDensity.STANDARD)
        var checked = false
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(pending = listOf(row.copy(note = "Whole milk")),
                personal = ShoppingPreferences(listDensity = density.value)), ListActions(
                onCheckedChange = { _, value -> checked = value }))
        } }
        val milk = compose.onNodeWithText("Milk")
        fun rowHeight() = milk.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        val standardHeight = rowHeight()
        compose.runOnIdle { density.value = ListDensity.DENSE }
        assertThat(rowHeight().value).isLessThan(standardHeight.value)
        milk.assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Whole milk").assertIsDisplayed()
        milk.performClick()
        assertThat(checked).isTrue()
        compose.runOnIdle { density.value = ListDensity.ROOMY }
        assertThat(rowHeight().value).isGreaterThan(standardHeight.value)
    }

    @Test fun finish_stays_visible_after_the_first_check_without_replacing_capture() {
        val checked = mutableStateOf(emptyList<ListRow>())
        val rows = List(25) { ListRow(ItemId("row-$it"), "Grocery $it") }
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(pending = rows, checked = checked.value), ListActions(
                onCheckedChange = { _, _ -> checked.value = listOf(row.copy(checked = true)) }))
        } }
        val finish = compose.onNodeWithTag("shopping_finish")
        finish.assertDoesNotExist()
        compose.onNodeWithText("Grocery 0").performClick()
        finish.assertIsDisplayed()
        compose.onNodeWithTag(ShoppingListTag).performScrollToIndex(22)
        finish.assertIsDisplayed().assertTextEquals("Finish shop (1)")
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed()
        compose.runOnIdle { checked.value = emptyList() }
        finish.assertDoesNotExist()
    }

    @Test fun review_is_a_quiet_single_action() {
        var opened = 0
        compose.setContent {
            ListContent(ListUiState(pending = listOf(row), reviewCandidates = listOf(io.theficos.usuals.smart.ReviewCandidate("oats", "oats", 0, 2, 2))),
                ListActions(onOpenReview = { opened++ }))
        }
        compose.onNodeWithText("Review your usuals").assertDoesNotExist()
        compose.onNodeWithContentDescription("Review your usuals").assertIsDisplayed().performClick()
        assertThat(opened).isEqualTo(1)
        compose.onNodeWithText("oats").assertDoesNotExist()
    }

    @Test fun picker_dialog_survives_switching_heading_style() {
        val compact = mutableStateOf(false)
        val directory = ListDirectory("home", listOf(NamedList("home", "Groceries", false)))
        compose.setContent { UsualsTheme { NamedListPicker("Groceries", directory, false, ListActions(), compact.value) } }
        compose.onNodeWithText("Groceries").performClick()
        compose.onNodeWithText("New list").assertIsDisplayed()
        compose.runOnIdle { compact.value = true }
        compose.onNodeWithText("New list").assertIsDisplayed()
        compose.runOnIdle { compact.value = false }
        compose.onNodeWithText("New list").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").performClick()
        compose.onNodeWithText("Groceries").assertIsDisplayed()
    }

    @Test fun typing_keeps_capture_and_memory_visible_without_unrelated_controls() {
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(header = ListHeader("Groceries", 1), pending = listOf(row),
                stores = listOf("Market", "Bakery"), capture = CaptureState.Typing("mi"),
                autocomplete = listOf(ItemMemory("milk", "milk", 2, 1_000)),
                reviewCandidates = listOf(io.theficos.usuals.smart.ReviewCandidate("oats", "oats", 0, 2, 2))), ListActions())
        } }
        compose.onNodeWithTag(DraftFieldTag).assertIsDisplayed()
        compose.onNodeWithText("1 item").assertDoesNotExist()
        compose.onNodeWithText("From past shops").assertIsDisplayed()
        compose.onNodeWithContentDescription("More options").assertDoesNotExist()
        compose.onNodeWithText("Store: All stores").assertDoesNotExist()
        compose.onNodeWithContentDescription("Review your usuals").assertDoesNotExist()
        compose.onNodeWithText("Add your first item").assertDoesNotExist()
    }

    @Test fun one_store_selector_filters_and_clears_the_selection() {
        val selected = mutableStateOf<String?>(null)
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(pending = listOf(row), stores = listOf("Market", "Bakery"), selectedStore = selected.value),
                ListActions(onStoreFilter = { selected.value = it }))
        } }
        compose.onNodeWithContentDescription("Store: All stores").performClick()
        compose.onNodeWithText("Market").performClick()
        assertThat(selected.value).isEqualTo("Market")
        compose.onNodeWithContentDescription("Store: Market").performClick()
        compose.onNodeWithText("All stores").performClick()
        assertThat(selected.value).isNull()
    }

    @Test fun shopping_focuses_on_rows_and_keeps_one_finish_reachable() {
        var finished = 0
        var left = 0
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(pending = listOf(row), checked = listOf(ListRow(ItemId("bread"), "Bread", checked = true)),
                personal = ShoppingPreferences(mode = true), reviewCandidates = listOf(io.theficos.usuals.smart.ReviewCandidate("oats", "oats", 0, 2, 2))),
                ListActions(shoppingMode = true, onFinishShop = { finished++ }, onShoppingMode = { left++ }))
        } }
        compose.onNodeWithText("Shopping mode").assertIsDisplayed()
        compose.onNodeWithContentDescription("Review your usuals").assertDoesNotExist()
        compose.onAllNodesWithText("Finish shop (1)").assertCountEquals(1)
        compose.onNodeWithText("Finish shop (1)").assertIsDisplayed().performClick()
        assertThat(finished).isEqualTo(1)
        compose.onNodeWithText("Leave shopping mode").performClick()
        assertThat(left).isEqualTo(1)
    }

    @Test fun normal_mode_keeps_one_pinned_finish_with_the_displayed_snapshot() {
        val checked = listOf(ListRow(ItemId("bread"), "Bread", checked = true))
        var finished: List<ListRow>? = null
        var finishedIds: Set<ItemId>? = null
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(pending = listOf(row), checked = checked),
                ListActions(onFinishShop = { error("Snapshot callback bypassed") },
                    onFinishRows = { rows, ids -> finished = rows; finishedIds = ids }))
        } }
        compose.onAllNodesWithText("Finish shop (1)").assertCountEquals(1)
        compose.onNodeWithTag("shopping_finish").assertIsDisplayed().performClick()
        assertThat(finished).isEqualTo(checked)
        assertThat(finishedIds).containsExactly(checked.single().id)
    }

    @Config(sdk = [33], qualifiers = "en-w320dp-h640dp")
    @Test fun large_text_shopping_controls_wrap_and_leave_groceries_reachable() {
        var left = false
        val checked = listOf(ListRow(ItemId("bread"), "Bread", checked = true))
        var finished: List<ListRow>? = null
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                UsualsTheme { ListContent(ListUiState(header = ListHeader("Groceries", 1), pending = listOf(row), checked = checked,
                    personal = ShoppingPreferences(mode = true)), ListActions(shoppingMode = true, onShoppingMode = { left = true },
                        onFinishShop = { error("Snapshot callback bypassed") }, onFinishRows = { rows, _ -> finished = rows })) }
            }
        }
        compose.onNodeWithText("Shopping mode").assertIsDisplayed()
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Milk"))
        compose.onNodeWithText("Milk").assertIsDisplayed()
        compose.onAllNodesWithText("Finish shop (1)").assertCountEquals(1)
        compose.onNodeWithText("Finish shop (1)").assertIsDisplayed().performClick()
        assertThat(finished).isEqualTo(checked)
        compose.onNodeWithText("Leave shopping mode").assertIsDisplayed().performClick()
        assertThat(left).isTrue()
    }

    // Default width avoids Robolectric's text-field dialog loop: https://github.com/robolectric/robolectric/issues/8460
    @Config(sdk = [33], qualifiers = "en")
    @Test fun picker_keeps_new_list_fixed_and_archived_lists_disclosed() {
        var created: String? = null
        val current = NamedList("home", "Home", false)
        val directory = ListDirectory("home", listOf(current) + (1..15).map { NamedList("list-$it", "List $it", false) } +
            NamedList("old", "Old camping list", false, archived = true))
        compose.setContent { UsualsTheme { ListContent(ListUiState(directory = directory), ListActions(onCreateList = { created = it })) } }
        compose.onNodeWithText("Home").performClick()
        compose.onNodeWithText("New list").assertIsDisplayed()
        compose.onNodeWithContentDescription("Selected").assertExists()
        compose.onNodeWithText("Old camping list").assertDoesNotExist()
        compose.onNodeWithText("Archived (1)").performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed")).performClick()
        compose.onNodeWithText("Archived (1)").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        compose.onNodeWithText("Archived (1)").performClick()
        compose.onNodeWithText("Archived (1)").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        compose.onNodeWithText("Old camping list").assertDoesNotExist()
        compose.onNodeWithText("Archived (1)").performClick()
        compose.onNodeWithText("Old camping list").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("New list").assertIsDisplayed().performClick()
        compose.onNodeWithText("Create").assertIsNotEnabled()
        compose.onNodeWithText("List name").assertIsDisplayed().performTextInput("Weekend groceries")
        compose.onNodeWithText("Create").assertIsEnabled().performClick()
        assertThat(created).isEqualTo("Weekend groceries")
        compose.onNodeWithText("List name").assertDoesNotExist()
    }

    @Config(sdk = [33], qualifiers = "en-w320dp-h640dp")
    @Test fun narrow_large_text_keeps_capture_targets_and_the_list_reachable() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.8f)) {
                UsualsTheme { ListContent(ListUiState(header = ListHeader("A long household shopping list title", 1), pending = listOf(row)), ListActions()) }
            }
        }
        compose.onNodeWithText("Milk").assertIsDisplayed()
        compose.onNodeWithContentDescription("Add items").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("Scan a barcode").assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Config(sdk = [33], qualifiers = "en-w760dp-h360dp-land")
    @Test fun short_landscape_keeps_groceries_and_checkout_reachable_at_large_text() {
        val completed = mutableStateOf(false)
        var opened = ""
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.8f)) {
                UsualsTheme {
                    ListContent(ListUiState(header = ListHeader("Home north", 2), pending = listOf(row),
                        checked = if (completed.value) emptyList() else listOf(ListRow(ItemId("tea"), "Tea", checked = true)),
                        selectedStore = "Market", stores = listOf("Market"), personal = ShoppingPreferences(mode = true),
                        firstShop = completed.value, finishedTrip = if (completed.value) io.theficos.usuals.model.FinishedTrip(
                            io.theficos.usuals.model.Trip("first", 1), 1) else null),
                        ListActions(shoppingMode = true, onFinishShop = { completed.value = true }, onOpenSavedShop = { opened = it }))
                }
            }
        }
        compose.onNodeWithText("Milk").assertIsDisplayed()
        compose.onNodeWithText("Finish shop (1)").assertIsDisplayed().performClick()
        compose.onNodeWithText("Milk").assertIsDisplayed()
        compose.onNodeWithText("Undo").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("View saved shop").performScrollTo().assertIsDisplayed().performClick()
        assertThat(opened).isEqualTo("first")
        compose.onNodeWithTag(CaptureBandTag).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Store: Market").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Leave shopping mode").performScrollTo().assertIsDisplayed()
    }

    @Test fun shopping_counts_only_pending_rows_and_declares_aisle_headings() {
        val expanded = mutableStateOf(false)
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(header = ListHeader("Home", 2), pending = listOf(row),
                checked = listOf(ListRow(ItemId("tea"), "Tea", checked = true)), checkedExpanded = expanded.value,
                personal = ShoppingPreferences(mode = true)), ListActions(shoppingMode = true, onToggleCheckedSection = { expanded.value = !expanded.value }))
        } }
        compose.onNodeWithText("Left to buy · 1").assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
        compose.onNodeWithTag(CheckedDividerTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed")).performClick()
        compose.onNodeWithTag(CheckedDividerTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        compose.onNodeWithText("Tea").assertExists()
    }

    @Config(sdk = [33], qualifiers = "en-w320dp-h760dp")
    @Test fun narrow_rows_place_long_amount_below_name_and_keep_product_action_separate() {
        var checked = false
        var opened = false
        val grocery = row.copy(quantity = io.theficos.usuals.model.Quantity(1250.5, io.theficos.usuals.model.MeasureUnit.MILLILITRE),
            grade = io.theficos.usuals.enrich.NutriScore.A, fromSuggestion = true, repeatEveryDays = 7)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                UsualsTheme {
                    ListContent(ListUiState(pending = listOf(grocery)), ListActions(
                        onProductInfo = { opened = true }, onCheckedRow = { _, value -> checked = value }))
                }
            }
        }
        val name = compose.onNodeWithText("Milk", useUnmergedTree = true)
        val amount = compose.onNodeWithText("1250.5 ml", useUnmergedTree = true)
        assertThat(amount.getUnclippedBoundsInRoot().top.value).isAtLeast(name.getUnclippedBoundsInRoot().bottom.value)
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Button)
            and hasAnyAncestor(isToggleable()), useUnmergedTree = true).performClick()
        assertThat(opened).isTrue()
        assertThat(checked).isFalse()
    }

    @Config(sdk = [33], qualifiers = "en")
    @Test fun a_new_list_name_is_ready_to_type_and_done_creates_it() {
        val created = mutableListOf<String>()
        compose.setContent { UsualsTheme { ListContent(ListUiState(directory = ListDirectory("home", listOf(NamedList("home", "Home", false)))),
            ListActions(onCreateList = { created += it })) } }
        compose.onNodeWithText("Home").performClick()
        compose.onNodeWithText("New list").performClick()
        compose.onNodeWithText("List name").assertIsFocused().performImeAction()
        assertThat(created).isEmpty()
        compose.onNodeWithText("List name").performTextInput("Weekend")
        compose.onNodeWithText("List name").performImeAction()
        compose.waitForIdle()
        assertThat(created).containsExactly("Weekend")
        compose.onNodeWithText("List name").assertDoesNotExist()
    }

    @Test fun a_list_that_is_still_loading_does_not_claim_to_be_empty() {
        val state = mutableStateOf(ListUiState(loading = true))
        compose.setContent { UsualsTheme { ListContent(state.value, ListActions()) } }
        compose.onNodeWithText("Add your first item").assertDoesNotExist()
        compose.runOnIdle { state.value = ListUiState() }
        compose.onNodeWithText("Add your first item").assertExists()
    }

    @Test fun an_item_the_filter_hides_can_be_shown_from_its_notice() {
        val notice = ListNotice.Hidden(listOf("Bread"))
        val state = mutableStateOf(ListUiState(pending = listOf(row), notice = notice))
        var filter: String? = "Lidl"
        compose.setContent { UsualsTheme { ListContent(state.value, ListActions(onStoreFilter = { filter = it },
            onDismissNotice = { assertThat(it).isSameInstanceAs(notice); state.value = state.value.copy(notice = null) })) } }
        compose.onNodeWithText("Added Bread. The store filter hides it.").assertIsDisplayed()
        compose.onNodeWithText("All stores").performClick()
        compose.waitForIdle()
        assertThat(filter).isNull()
        assertThat(state.value.notice).isNull()
        compose.onNodeWithText("Added Bread. The store filter hides it.").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(notice = ListNotice.Transferred("Weekend", moved = true)) }
        compose.onNodeWithText("Moved to Weekend").assertIsDisplayed()
    }
}
