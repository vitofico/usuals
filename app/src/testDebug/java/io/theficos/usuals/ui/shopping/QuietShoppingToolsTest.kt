package io.theficos.usuals.ui.shopping

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.ui.theme.UsualsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en-w411dp-h891dp")
class QuietShoppingToolsTest {
    @get:Rule val compose = createComposeRule()
    private val milk = SavedShoppingItem("milk", "Milk", 2.0, "LITRE", store = "Market")

    @Test fun `saved items remain visible below collapsed shopping controls`() {
        val preferences = ShoppingPreferences(portable = PortableShoppingPreferences(listOf(milk)))
        compose.setContent { UsualsTheme { ShoppingToolsSheet(preferences, null, {}, {}, {}, alreadyAdded = setOf(milk.id)) } }
        compose.onNodeWithText("Favourites").assertIsDisplayed()
        compose.onNodeWithText("Milk").assertIsDisplayed()
        compose.onNodeWithContentDescription("Milk is already on this list").assertIsNotEnabled()
        compose.onNodeWithText("Shopping mode").assertDoesNotExist()
        compose.onNodeWithContentDescription("Move Fruit and vegetables up").assertDoesNotExist()
        compose.onNodeWithText("Close").assertIsDisplayed()
        compose.onNodeWithText("Shopping preferences").performScrollTo().performClick()
        compose.onNodeWithText("Shopping mode").assertExists()
        compose.onNodeWithText("Aisle order").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Move Fruit and vegetables up").assertExists()
        compose.onNodeWithText("Close").assertIsDisplayed()
    }

    @Test fun `favourite removal is a labelled secondary action without an extra confirmation`() {
        val store = ShoppingToolsStore()
        store.pin(milk)
        compose.setContent {
            val preferences by store.state.collectAsState()
            UsualsTheme { ShoppingToolsSheet(preferences, null, { it(store) }, {}, {}) }
        }
        compose.onNodeWithContentDescription("Remove Milk from favourites").assertDoesNotExist()
        compose.onNodeWithContentDescription("Options for favourite Milk").performClick()
        compose.onNodeWithContentDescription("Remove Milk from favourites").performClick()
        assertThat(store.state.value.portable.favorites).isEmpty()
        compose.onNodeWithText("Milk").assertDoesNotExist()
    }

    @Test fun `close remains visible with large text and many saved items`() {
        val preferences = ShoppingPreferences(portable = PortableShoppingPreferences((1..50).map { milk.copy(id = "milk-$it", name = "Milk $it") }))
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.6f)) {
                UsualsTheme { ShoppingToolsSheet(preferences, null, {}, {}, {}) }
            }
        }
        compose.onNodeWithText("Close").assertIsDisplayed()
        compose.onNodeWithText("Aisle order").assertIsDisplayed()
        compose.onNodeWithText("Shopping preferences").performScrollTo().performClick()
        compose.onNodeWithText("Close").assertIsDisplayed()
    }

    @Test fun `full explanation and privacy remain available from information`() {
        compose.setContent { UsualsTheme { ShoppingToolsSheet(ShoppingPreferences(), null, {}, {}, {}) } }
        compose.onNodeWithText("Save items here to add them to any list again, with their quantity and store. You choose when to add them. Items already open are skipped.").assertDoesNotExist()
        compose.onNodeWithContentDescription("About favourites").performClick()
        compose.onNodeWithText("Save items here to add them to any list again, with their quantity and store. You choose when to add them. Items already open are skipped.").assertExists()
        compose.onNodeWithText("These choices stay on this device. Favourites and store layouts are included in your data exports; they are not shared with anyone.").assertExists()
    }

    @Test fun `adding a pack returns to the list and a failure keeps the review open`() {
        val preferences = ShoppingPreferences(portable = PortableShoppingPreferences(packs = listOf(OccasionPack("picnic", "Picnic", listOf(milk)))))
        var accepts = false
        var closed = 0
        compose.setContent { UsualsTheme { OccasionPacksSheet(preferences, emptyList(), { false }, { true }, { accepts }, { closed++ }) } }
        compose.onNodeWithContentDescription(text(io.theficos.usuals.R.string.pack_use_named, "Picnic")).performScrollTo().performClick()
        compose.onNodeWithText(text(io.theficos.usuals.R.string.pack_add_selected)).performClick()
        compose.waitForIdle()
        assertThat(closed).isEqualTo(0)
        accepts = true
        compose.onNodeWithText(text(io.theficos.usuals.R.string.pack_add_selected)).performClick()
        compose.waitForIdle()
        assertThat(closed).isEqualTo(1)
    }
    private fun text(id: Int, vararg values: Any) = org.robolectric.RuntimeEnvironment.getApplication().getString(id, *values)

    private fun packs(preferences: ShoppingPreferences, rows: Int = 0, saves: Boolean = true, add: (List<SavedShoppingItem>) -> Unit = {}) = compose.setContent {
        val current = (1..rows).map { io.theficos.usuals.ui.list.ListRow(io.theficos.usuals.model.ItemId("$it"), "Item $it", rawName = "Item $it") }
        UsualsTheme { OccasionPacksSheet(preferences, current, { false }, { saves }, { add(it); false }, {}) }
    }
    private val picnic = ShoppingPreferences(portable = PortableShoppingPreferences(packs = listOf(
        OccasionPack("picnic", "Picnic", listOf(milk.copy(amount = 1.5), SavedShoppingItem("bread", "Bread"))))))

    @Test fun `a failure to save does not follow the person back to the packs`() {
        packs(picnic, saves = false)
        compose.onNodeWithContentDescription("Edit Picnic").performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Could not save these changes. Try again.").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("New pack").assertExists()
        compose.onNodeWithText("Could not save these changes. Try again.").assertDoesNotExist()
    }

    // A dialog with a text field never settles on Robolectric's larger screen, so its tests use the small one.
    @Config(sdk = [33], qualifiers = "en")
    @Test fun `an item left out of a review stays out after its amount changes`() {
        var added = emptyList<SavedShoppingItem>()
        packs(picnic) { added = it }
        compose.onNodeWithContentDescription("Review and add Picnic").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Milk").performScrollTo().performClick().assertIsOff()
        compose.onNodeWithContentDescription("Edit Milk").performScrollTo().performClick()
        compose.onNode(hasText("Quantity") and hasSetTextAction()).performTextReplacement("3")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithContentDescription("Milk").performScrollTo().assertIsOff()
        compose.onNodeWithText("Add selected").performClick()
        compose.waitForIdle()
        assertThat(added.map { it.name }).containsExactly("Bread")
    }

    @Config(sdk = [33], qualifiers = "en")
    @Test fun `each wrong field of a pack item explains itself and units have names`() {
        packs(picnic)
        val wrong = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Error)
        compose.onNodeWithContentDescription("Edit Picnic").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Edit Milk").performScrollTo().performClick()
        compose.onNodeWithText("Item name").performTextReplacement("...")
        compose.onNodeWithText("Item name").assert(wrong)
        compose.onNode(hasText("Quantity") and hasSetTextAction()).assert(wrong.not())
        compose.onNodeWithText("Unit: l").performScrollTo().performClick()
        compose.onNodeWithText("Pieces").assertExists()
        compose.onNodeWithText("1 g").assertDoesNotExist()
    }

    @Config(sdk = [33], qualifiers = "de")
    @Test fun `a pack item's amount is written and read the local way`() {
        packs(picnic)
        compose.onNodeWithContentDescription("Picnic bearbeiten").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Milk bearbeiten").performScrollTo().performClick()
        compose.onNode(hasText("1,5") and hasSetTextAction()).assertExists()
        // Nothing changed, so leaving asks nothing.
        compose.onNode(hasText("Abbrechen") and hasAnyAncestor(isDialog() and hasAnyDescendant(hasText("1,5")))).performClick()
        compose.onNodeWithText("Änderungen verwerfen?").assertDoesNotExist()
        compose.onNodeWithText("1,5").assertDoesNotExist()
    }

    @Test fun `full packs and a list too long for one say the limit`() {
        val full = ShoppingPreferences(portable = PortableShoppingPreferences(packs = List(60) { OccasionPack("a$it", "Pack $it") }),
            otherPacks = mapOf("other" to List(40) { OccasionPack("b$it", "Other $it") }))
        packs(full, rows = 201)
        compose.onNodeWithText("Save current list").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("This list has more than 200 items, too many for one pack.").assertExists()
        compose.onNodeWithText("New pack").performScrollTo().performClick()
        compose.onNodeWithText("Pack name").performTextReplacement("One more")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("This device already keeps 100 packs", substring = true).assertExists()
    }

    @Test fun `unreadable preferences can be started over after a question`() {
        val store = ShoppingToolsStore(read = { "damaged" })
        compose.setContent {
            val preferences by store.state.collectAsState()
            UsualsTheme { ShoppingToolsSheet(preferences, null, { it(store) }, {}, {}) }
        }
        compose.onNodeWithText("Start over").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertThat(store.state.value.unavailable).isTrue()
        compose.onNodeWithText("Start over").performClick()
        compose.onNode(hasText("Start over") and hasClickAction() and hasAnyAncestor(isDialog() and hasAnyDescendant(hasText("Start over?")))).performClick()
        assertThat(store.state.value.unavailable).isFalse()
        compose.onNodeWithText("Shopping preferences").assertExists()
    }
}
