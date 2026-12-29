package io.theficos.usuals.ui.list

import io.theficos.usuals.model.Quantity
import io.theficos.usuals.model.MeasureUnit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.SemanticsActions
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.ItemId
import io.theficos.usuals.ui.theme.UsualsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The list surface, rendered.
 *
 * Robolectric rather than an emulator, so this runs in the same `dgradle test`
 * as everything else and stays honest about the copy: the locale is pinned to
 * English, which is the default resource set, so the assertions below are the
 * strings a person actually reads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en")
class ListScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun groceries(count: Int, list: String = "Grocery") = List(count) { row("$list-$it", "$list $it") }

    private fun row(id: String, name: String, quantity: Quantity? = null, checked: Boolean = false) =
        ListRow(id = ItemId(id), name = name, quantity = quantity, checked = checked)

    // Native geometry is needed for touch inside the dock's rounded clipping.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun the_keyboard_has_a_direct_action_without_requesting_voice() {
        var typed = 0
        var voice = 0
        compose.setContent {
            UsualsTheme {
                ListContent(ListUiState(), ListActions(onType = { typed++ }, onCaptureStart = { voice++ }))
            }
        }
        compose.onNodeWithText("Add items").assertIsDisplayed()
            .assertContentDescriptionEquals("Add items")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHasClickAction().performClick()
        assertThat(typed).isEqualTo(1)
        assertThat(voice).isEqualTo(0)
    }

    @Test
    fun an_empty_list_is_an_instruction_rather_than_a_mascot() {
        compose.setContent {
            UsualsTheme { ListContent(state = ListUiState(), actions = ListActions()) }
        }

        compose.onNodeWithText("Type below, hold to speak, or scan a barcode.").assertIsDisplayed()
        // The band is still there and still says what to do with it.
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed().assertContentDescriptionEquals("Hold to speak").assertHasClickAction()
    }

    @Test
    fun items_are_listed_with_their_quantities_and_the_list_above_them() {
        val state = ListUiState(
            header = ListHeader(itemCount = 3),
            pending = listOf(
                row("a", "Leche entera", Quantity.pieces(2)),
                row("b", "Tomates"),
                row("c", "Aceite de oliva", Quantity(0.5, MeasureUnit.LITRE)),
            ),
        )

        compose.setContent { UsualsTheme { ListContent(state = state, actions = ListActions()) } }

        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Leche entera"))
        compose.onNodeWithText("Leche entera").assertIsDisplayed()
        compose.onNodeWithText("×2").assertIsDisplayed()
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Tomates"))
        compose.onNodeWithText("Tomates").assertIsDisplayed()
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Aceite de oliva"))
        compose.onNodeWithText("Aceite de oliva").assertIsDisplayed()
        compose.onNodeWithText("0.5 l").assertIsDisplayed()
        // An unnamed list falls back rather than showing a blank.
        compose.onNodeWithText("Home").assertIsDisplayed()
        compose.onNodeWithText("3 items").assertIsDisplayed()
    }

    @Test
    fun checked_items_collapse_into_a_counted_rule_and_open_on_tap() {
        var state by mutableStateOf(
            ListUiState(
                pending = listOf(row("a", "Leche entera")),
                checked = listOf(row("b", "Tomates", checked = true), row("c", "Pan de payés", checked = true)),
                checkedExpanded = false,
            ),
        )

        compose.setContent {
            UsualsTheme {
                ListContent(
                    state = state,
                    actions = ListActions(
                        onToggleCheckedSection = { state = state.copy(checkedExpanded = !state.checkedExpanded) },
                    ),
                )
            }
        }

        // Done is done: two rows become one rule, and the list stays clean.
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("2 checked off"))
        compose.onNodeWithText("2 checked off").assertIsDisplayed()
        compose.onNodeWithText("Tomates").assertDoesNotExist()
        compose.onNodeWithText("Pan de payés").assertDoesNotExist()
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Leche entera"))
        compose.onNodeWithText("Leche entera").assertIsDisplayed()
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("2 checked off"))

        compose.onNodeWithTag(CheckedDividerTag).performClick()

        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Tomates"))
        compose.onNodeWithText("Tomates").assertIsDisplayed()
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Pan de payés"))
        compose.onNodeWithText("Pan de payés").assertIsDisplayed()
    }

    @Test
    fun what_is_being_said_shows_beside_the_button_on_a_long_list() {
        val state = ListUiState(
            pending = groceries(40),
            capture = CaptureState.Listening("dos litros de"),
        )

        compose.setContent { UsualsTheme { ListContent(state = state, actions = ListActions()) } }

        compose.onNodeWithText("dos litros de").assertIsDisplayed()
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed().assertContentDescriptionEquals("Listening").assertHasClickAction()
    }

    /** The window drawn in software, because captureToImage waits for a frame Robolectric never delivers. */
    private fun voiceButtonPixels(): List<Int> {
        val bounds = compose.onNodeWithTag(CaptureBandTag).fetchSemanticsNode().boundsInWindow
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        val middle = ((bounds.left + bounds.right) / 2).toInt()
        return (bounds.top.toInt() until bounds.bottom.toInt()).map { bitmap.getPixel(middle, it) }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun the_voice_button_shows_focus_and_a_live_microphone() {
        var capture by mutableStateOf<CaptureState>(CaptureState.Idle)
        lateinit var focus: FocusManager
        compose.setContent {
            focus = LocalFocusManager.current
            UsualsTheme { ListContent(ListUiState(capture = capture), ListActions()) }
        }
        val idle = voiceButtonPixels()
        compose.runOnIdle { capture = CaptureState.Listening() }
        val listening = voiceButtonPixels()
        assertThat(listening[8]).isNotEqualTo(idle[8])
        compose.runOnIdle { capture = CaptureState.Idle }
        assertThat(voiceButtonPixels()).isEqualTo(idle)
        // The scan button is last, the voice button before it.
        compose.runOnIdle { repeat(2) { focus.moveFocus(FocusDirection.Previous) } }
        val focused = voiceButtonPixels()
        assertThat(focused[0]).isNotEqualTo(idle[0])
        assertThat(focused[0]).isNotEqualTo(focused[3])
        assertThat(focused[8]).isEqualTo(idle[8])
    }

    @Test
    fun a_postponed_row_keeps_its_amount_and_note() {
        compose.setContent { UsualsTheme { ListContent(ListUiState(
            deferred = listOf(row("a", "Milk", Quantity(6.0, MeasureUnit.LITRE)).copy(note = "lactose free"))), ListActions()) } }
        compose.onNodeWithText("6 l · lactose free").assertIsDisplayed()
    }

    @Test
    fun suggested_corrections_scroll_into_view() {
        var state by mutableStateOf(ListUiState(pending = groceries(40)))
        compose.setContent { UsualsTheme { ListContent(state, ListActions()) } }
        compose.onNodeWithTag(ShoppingListTag).performScrollToIndex(39)
        val review = CaptureMatchReview(item("banana", "bananna"), listOf(io.theficos.usuals.smart.NameMatch(
            io.theficos.usuals.smart.ItemMemory("banana", "banana", 3, 0), true)))
        compose.runOnIdle { state = state.copy(captureMatches = listOf(review)) }
        compose.onNodeWithTag(CaptureMatchesTag).assertIsDisplayed()
    }

    @Test
    fun another_list_opens_at_its_top() {
        var state by mutableStateOf(ListUiState(directory = ListDirectory("home"), pending = groceries(40)))
        compose.setContent { UsualsTheme { ListContent(state, ListActions()) } }
        compose.onNodeWithTag(ShoppingListTag).performScrollToIndex(39)
        compose.runOnIdle { state = state.copy(directory = ListDirectory("other"), pending = groceries(40, "Tool")) }
        compose.onNodeWithText("Tool 0").assertIsDisplayed()
    }

    @Test
    fun the_store_menu_ticks_the_store_in_use() {
        compose.setContent { UsualsTheme { ListContent(ListUiState(pending = groceries(1), stores = listOf("Bakery", "Lidl"), selectedStore = "lidl"), ListActions()) } }
        compose.onNodeWithContentDescription("Store: lidl").performClick()
        compose.onNode(isSelected()).assertTextEquals("Lidl")
    }

    @Test
    fun the_reminder_to_finish_covers_rows_another_store_hides() {
        var finished: Set<ItemId>? = null
        val ids = setOf(ItemId("a"), ItemId("b"))
        compose.setContent { UsualsTheme { ListContent(
            ListUiState(checked = listOf(row("a", "Milk", checked = true)), selectedStore = "Market", prompt = ListPrompt(ids)),
            ListActions(onFinishShop = { finished = it }, onFinishRows = { _, _ -> error("limited to the visible rows") })) } }
        compose.onNodeWithText("Finish shop").performClick()
        assertThat(finished).isEqualTo(ids)
    }

    @Test
    fun a_row_offers_removal_and_postponing_without_a_gesture() {
        var removed: ItemId? = null
        var deferred: ItemId? = null
        compose.setContent { UsualsTheme { ListContent(
            ListUiState(pending = listOf(row("a", "Milk")), checked = listOf(row("b", "Bread", checked = true)), checkedExpanded = true),
            ListActions(onSwipeRemoveRow = { removed = it.id }, onDefer = { deferred = it.id })) } }
        fun actions(name: String) = compose.onNodeWithText(name).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val open = actions("Milk")
        assertThat(open.map { it.label }).containsExactly("Remove", "Buy next time").inOrder()
        compose.runOnIdle { open.forEach { it.action() } }
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Bread"))
        assertThat(actions("Bread").map { it.label }).containsExactly("Remove")
        assertThat(removed).isEqualTo(ItemId("a"))
        assertThat(deferred).isEqualTo(ItemId("a"))
    }

    @Test
    fun a_swipe_that_is_refused_puts_the_row_back() {
        var busy by mutableStateOf(true)
        var asked = 0
        compose.setContent { UsualsTheme { ListContent(ListUiState(pending = listOf(row("a", "Milk")), busy = busy),
            ListActions(onSwipeRemoveRow = { asked++ })) } }
        compose.onNodeWithText("Milk").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Milk").assertIsDisplayed()
        assertThat(asked).isEqualTo(0)
        // Accepted by the screen but refused by the view model, which leaves the row in the list.
        compose.runOnIdle { busy = false }
        compose.onNodeWithText("Milk").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Milk").assertIsDisplayed()
        assertThat(asked).isAtLeast(1)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun voice_starts_on_press_and_stops_on_release() {
        var started = 0
        var ended = 0
        var capture by mutableStateOf<CaptureState>(CaptureState.Idle)

        compose.setContent {
            UsualsTheme {
                ListContent(
                    state = ListUiState(capture = capture),
                    actions = ListActions(
                        onCaptureStart = {
                            started++
                            capture = CaptureState.Listening()
                        },
                        onCaptureEnd = {
                            ended++
                            capture = CaptureState.Idle
                        },
                    ),
                )
            }
        }

        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed().assertContentDescriptionEquals("Hold to speak").assertHasClickAction()
        compose.onNodeWithTag(CaptureBandTag).performTouchInput {
            down(center)
            advanceEventTime(200)
        }
        compose.runOnIdle {
            assertThat(started).isEqualTo(1)
            assertThat(ended).isEqualTo(0)
        }
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed().assertContentDescriptionEquals("Listening").assertHasClickAction()
        compose.onNodeWithTag(CaptureBandTag).performTouchInput { up() }
        compose.runOnIdle { assertThat(ended).isEqualTo(1) }
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed().assertContentDescriptionEquals("Hold to speak").assertHasClickAction()
    }

    @Test
    fun a_tap_on_the_list_while_typing_closes_the_field_without_checking_the_item() {
        var dismissed = 0
        var checked = 0
        val state = ListUiState(header = ListHeader(itemCount = 1), pending = listOf(row("a", "Milk")),
            capture = CaptureState.Typing(draft = "eg"))
        compose.setContent {
            UsualsTheme { ListContent(state, ListActions(onDraftDismiss = { dismissed++ }, onCheckedChange = { _, _ -> checked++ })) }
        }
        compose.onNodeWithText("Milk").performClick()
        compose.runOnIdle {
            assertThat(dismissed).isEqualTo(1)
            assertThat(checked).isEqualTo(0)
        }
    }

    @Test
    fun removing_all_items_asks_first() {
        var cleared = 0
        compose.setContent {
            UsualsTheme {
                ListContent(ListUiState(header = ListHeader(name = "Home", itemCount = 1), pending = listOf(row("a", "Milk"))),
                    ListActions(onClearItems = { cleared++ }))
            }
        }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Manage list").performClick()
        compose.onNodeWithText("Remove all items").performClick()
        compose.onNodeWithText("Remove all items from Home?").assertIsDisplayed()
        compose.runOnIdle { assertThat(cleared).isEqualTo(0) }
        compose.onNodeWithText("Remove all items").performClick()
        compose.runOnIdle { assertThat(cleared).isEqualTo(1) }
    }

    @Test
    fun a_phone_without_dictation_types_in_the_same_place_with_no_dialog() {
        val state = ListUiState(
            capture = CaptureState.Typing(draft = "", becauseSpeechIsUnavailable = true),
        )

        compose.setContent { UsualsTheme { ListContent(state = state, actions = ListActions()) } }

        compose.onNodeWithTag(DraftFieldTag).assertIsDisplayed()
        compose.onNodeWithContentDescription("Items to add").assertIsDisplayed().assert(hasSetTextAction())
        compose.onNodeWithText("Dictation is not available on this phone, type what you need.")
            .assertIsDisplayed()
        // The band is still the band: no modal took the screen over.
        compose.onNodeWithTag(CaptureBandTag).assertDoesNotExist()
    }

    @Test
    fun a_refused_microphone_is_named_and_leads_to_the_app_settings() {
        compose.setContent { UsualsTheme { ListContent(ListUiState(
            capture = CaptureState.Typing(becauseSpeechIsUnavailable = true, microphoneRefused = true)), ListActions()) } }
        compose.onNodeWithText("Dictation is not available on this phone, type what you need.").assertDoesNotExist()
        compose.onNodeWithText("Microphone access is off.", substring = true).assertExists()
        compose.onNodeWithText("Open app settings").performClick()
        assertThat(org.robolectric.Shadows.shadowOf(compose.activity).nextStartedActivity.action)
            .isEqualTo(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    }
    @Test fun capture_matches_are_inline_and_apply_multiple_choices_together() {
        val first = item("banana", "bananna", Quantity.pieces(3))
        val second = item("yogurt", "yogrut", Quantity(1.0, MeasureUnit.LITRE))
        fun review(source: io.theficos.usuals.model.Item, name: String) = CaptureMatchReview(source,
            listOf(io.theficos.usuals.smart.NameMatch(io.theficos.usuals.smart.ItemMemory(name, name, 3, 0), true)))
        var state by mutableStateOf(ListUiState(captureMatches = listOf(review(first, "banana"), review(second, "yogurt"))))
        var applied = emptyList<String>()
        compose.setContent { UsualsTheme { ListContent(state, ListActions(
            onCaptureMatchSelect = { id, key -> state = state.copy(captureMatches = state.captureMatches.map {
                if (it.incoming.id == id) it.copy(selectedKey = key) else it
            }) },
            onApplyCaptureMatches = { applied = state.captureMatches.mapNotNull { it.selectedKey } },
        )) } }
        compose.onNodeWithTag(CaptureMatchesTag).assertExists()
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Use “banana”"))
        compose.onNodeWithText("Use “banana”").performClick()
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("1 l"))
        compose.onNodeWithText("1 l").assertIsDisplayed()
        compose.onNodeWithText("Use “yogurt”").performClick()
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Apply choices"))
        compose.onNodeWithText("Apply choices").performClick()
        assertThat(applied).containsExactly("banana", "yogurt")
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed()
    }

    @Test fun automatic_matches_offer_undo_inline() {
        val original = item("banana", "bananna", Quantity.pieces(3))
        val review = CaptureMatchReview(original, emptyList(), matched = original.copy(name = "banana"))
        var undone: ItemId? = null
        compose.setContent { UsualsTheme { ListContent(ListUiState(captureMatches = listOf(review)),
            ListActions(onUndoCaptureMatch = { undone = it })) } }
        compose.onNodeWithTag(ShoppingListTag).performScrollToNode(hasText("Automatically matched to “banana”"))
        compose.onNodeWithText("Automatically matched to “banana”").assertIsDisplayed()
        compose.onNodeWithText("Undo match").performClick()
        assertThat(undone).isEqualTo(original.id)
    }

}
