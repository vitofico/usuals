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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToNode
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
    val compose = createComposeRule()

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
    fun what_is_being_said_grows_at_the_end_of_the_list() {
        val state = ListUiState(
            pending = listOf(row("a", "Leche entera")),
            capture = CaptureState.Listening("dos litros de"),
        )

        compose.setContent { UsualsTheme { ListContent(state = state, actions = ListActions()) } }

        compose.onNodeWithText("dos litros de").assertIsDisplayed()
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed().assertContentDescriptionEquals("Listening").assertHasClickAction()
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
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed()
            .assertContentDescriptionEquals("Hold to speak").performTouchInput {
                down(center)
                advanceEventTime(200)
            }
        compose.runOnIdle {
            assertThat(started).isEqualTo(1)
            assertThat(ended).isEqualTo(0)
        }
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed().assertContentDescriptionEquals("Listening").assertHasClickAction()
        compose.onNodeWithTag(CaptureBandTag).assertContentDescriptionEquals("Listening")
        compose.onNodeWithTag(CaptureBandTag).performTouchInput { up() }
        compose.runOnIdle { assertThat(ended).isEqualTo(1) }
        compose.onNodeWithTag(CaptureBandTag).assertIsDisplayed().assertContentDescriptionEquals("Hold to speak").assertHasClickAction()
        compose.onNodeWithTag(CaptureBandTag).assertContentDescriptionEquals("Hold to speak")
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
