package io.theficos.usuals

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.theficos.usuals.model.*
import io.theficos.usuals.ui.list.*
import io.theficos.usuals.ui.scan.ScanNameOffer
import io.theficos.usuals.ui.scan.ScanNameSheet
import io.theficos.usuals.ui.shopping.*
import io.theficos.usuals.ui.theme.UsualsTheme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runners.model.Statement

/** Synthetic state only; no microphone, server, or installed shopping database is used. */
class PhoneAccessibilityDeviceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val enabled = TestRule { test, description -> object : Statement() {
        override fun evaluate() {
            assumeTrue(InstrumentationRegistry.getArguments().getString("phoneQa") == "synthetic")
            compose.apply(test, description).evaluate()
        }
    } }
    private fun text(id: Int) = compose.activity.getString(id)

    @Test fun shoppingUpdateIsReadableAndEarlierEntriesRemainReachable() {
        compose.setContent { UsualsTheme {
            io.theficos.usuals.ui.settings.WhatsNewScreen(onBack = {}, onFindListDensity = {})
        } }
        for (id in listOf(R.string.whats_new_latest, R.string.whats_new_measures_title, R.string.whats_new_unsaved_title,
            R.string.whats_new_shortcut_title,
            R.string.whats_new_resume_title, R.string.whats_new_amount_title,
            R.string.whats_new_earlier, R.string.whats_new_aegean_title)) {
            compose.onNodeWithText(text(id)).performScrollTo().assertIsDisplayed()
        }
        assertTrue(text(R.string.whats_new_shortcut_body).contains(text(R.string.capture_shortcut)))
        compose.onNodeWithText(text(R.string.whats_new_shortcut_body)).performScrollTo().assertIsDisplayed()
    }

    @Test fun microphoneHasSemanticStartAndStopAndCaptureHasPersistentLabel() {
        var capture by mutableStateOf<CaptureState>(CaptureState.Idle)
        var started = 0
        var stopped = 0
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(capture = capture, speechRoute = SpeechRoute.DEVICE), ListActions(
                onCaptureStart = { started++; capture = CaptureState.Listening() },
                onCaptureEnd = { stopped++; capture = CaptureState.Idle },
                onType = { capture = CaptureState.Typing() },
                onDraftChange = { capture = CaptureState.Typing(it) }))
        } }
        fun activateWhenReady(labelId: Int) {
            val control = hasTestTag(CaptureBandTag) and hasContentDescription(text(labelId)) and hasClickAction()
            compose.waitUntil(10_000) {
                compose.onAllNodes(control).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
            }
            compose.onNode(control).performSemanticsAction(SemanticsActions.OnClick)
        }
        activateWhenReady(R.string.capture_hint)
        compose.runOnIdle { assertEquals(1, started) }
        activateWhenReady(R.string.capture_listening)
        compose.runOnIdle { assertEquals(1, stopped) }
        compose.onNodeWithText(text(R.string.capture_type)).performClick()
        compose.onNodeWithContentDescription(text(R.string.capture_field_label)).assert(hasSetTextAction()).performTextInput("milk")
        compose.onNodeWithContentDescription(text(R.string.capture_field_label)).assertTextContains("milk")
    }

    @Test fun addingItemsKeepsTheDraftFocusedThroughoutSaving() {
        var typing by mutableStateOf(CaptureState.Typing())
        compose.setContent { UsualsTheme {
            ListContent(ListUiState(capture = typing), ListActions(
                onDraftChange = { typing = typing.copy(draft = it) },
                onDraftSubmit = { typing = typing.copy(saving = true) },
            ))
        } }
        val field = compose.onNodeWithContentDescription(text(R.string.capture_field_label))
        for (item in listOf("milk", "bread")) {
            field.assertIsFocused().performTextInput(item)
            if (item == "milk") field.performImeAction()
            else compose.onNodeWithText(text(R.string.capture_add)).performClick()
            compose.runOnIdle { assertTrue(typing.saving) }
            field.assertIsEnabled().assertIsFocused()
            compose.runOnIdle { typing = CaptureState.Typing() }
            field.assertIsFocused()
        }
    }

    @Test fun dirtyEditorProtectsExitsAndRequiresSaveBeforePinning() {
        var dismissed = false
        compose.setContent { UsualsTheme {
            EditItemSheet(ListRow(ItemId("milk"), "Milk", rawName = "Milk"), false,
                onSave = {}, onDismiss = { dismissed = true }, onRemove = {}, onPin = {})
        } }
        compose.onNodeWithText(text(R.string.edit_name)).performTextReplacement("Oat milk")
        compose.onNodeWithText(text(R.string.shopping_pin)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.edit_cancel)).performClick()
        compose.onNodeWithText(text(R.string.draft_keep_editing)).performClick()
        compose.onNodeWithText("Oat milk").assertExists()
        compose.runOnIdle { assertFalse(dismissed) }
        compose.onNodeWithText(text(R.string.edit_cancel)).performClick()
        compose.onNodeWithText(text(R.string.draft_discard)).performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test fun scanDraftSurvivesLookupAndRecreationWithReviewedQuantity() {
        val code = Gtin.parse("4006381333931")!!
        var offer by mutableStateOf(ScanNameOffer(code, "Milk", null, false))
        var saved: Pair<String, Quantity?>? = null
        val restoration = StateRestorationTester(compose)
        restoration.setContent { UsualsTheme { ScanNameSheet(offer, 1, false,
            onConfirm = { name, quantity -> saved = name to quantity }, onSkip = {}, onSkipAll = {}) } }
        compose.onNodeWithText(text(R.string.edit_name)).performTextReplacement("Oat milk")
        compose.onNodeWithText(text(R.string.edit_quantity)).performTextReplacement("2")
        compose.runOnIdle { offer = offer.copy(name = "Lookup replacement") }
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Oat milk").assertExists()
        compose.onNodeWithText(text(R.string.scan_name_confirm)).performClick()
        compose.runOnIdle { assertEquals("Oat milk" to Quantity.pieces(2), saved) }
    }

    @Test fun packDraftSurvivesRecreationAndDeletionRequiresConfirmation() {
        val tools = ShoppingToolsStore()
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            val preferences by tools.state.collectAsState()
            UsualsTheme { OccasionPacksSheet(preferences, emptyList(), { false },
                update = { it(tools); true }, add = { true }, onDismiss = {}) }
        }
        compose.onNodeWithText(text(R.string.pack_new)).performClick()
        compose.onNodeWithText(text(R.string.pack_name)).performTextReplacement("Weekend")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Weekend").assertExists()
        compose.onNodeWithText(text(R.string.pack_save)).performClick()
        compose.waitUntil(5_000) { tools.state.value.portable.packs.isNotEmpty() }
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.pack_delete_named, "Weekend")).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, tools.state.value.portable.packs.size) }
        compose.onNodeWithText(text(R.string.pack_cancel)).performClick()
        compose.runOnIdle { assertEquals(1, tools.state.value.portable.packs.size) }
    }
}
