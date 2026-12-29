package io.theficos.usuals.ui.history

import android.view.View
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.foundation.layout.Column
import androidx.lifecycle.ViewModelStore
import io.theficos.usuals.model.*
import io.theficos.usuals.ui.theme.UsualsTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en-w411dp-h891dp")
class QuietHistoryScreenTest {
    @get:Rule val compose = createComposeRule()
    private val models = ViewModelStore()
    private lateinit var host: View
    private var screenDensity = 1f
    private var effectiveFontScale = 1f
    private val snapshot = HistorySnapshot(trips = listOf(Trip("trip", 1_000_000)),
        purchases = listOf(Purchase(ItemId("milk"), "trip", "milk", "Milk", boughtAt = 1_000_000)))
    private fun render(fontScale: Float = 1f, store: HistoryStore = object : HistoryStore by NoHistoryStore { override fun observe() = flowOf(snapshot) },
        files: HistoryFiles = NoHistoryFiles): HistoryViewModel {
        val vm = HistoryViewModel(store, clock = { 1_000_000 }, workDispatcher = kotlinx.coroutines.Dispatchers.Main.immediate, files = files)
        models.put("history-quiet", vm)
        compose.setContent {
            val density = LocalDensity.current
            val view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                val effective = LocalDensity.current
                SideEffect { host = view; screenDensity = effective.density; effectiveFontScale = effective.fontScale }
                UsualsTheme { HistoryScreen(vm) {} }
            }
        }
        compose.waitUntil(10_000) { vm.state.value.history.purchases.isNotEmpty() }
        return vm
    }
    @After fun clear() { compose.runOnIdle { models.clear() } }

    @Test fun `purchase text toggles one accessible history selection`() {
        render()
        compose.onNodeWithText("Milk").assertIsToggleable().performClick().assertIsOn()
        compose.onAllNodes(isToggleable()).assertCountEquals(1)
        compose.onNodeWithText("Add selected (1)").assertExists()
    }

    @Test fun `deleting a shop requires confirmation and removes selected purchases`() {
        val store = FakeHistoryStore().also { it.data.value = snapshot }
        val vm = render(store = store)
        compose.onNode(hasText("Milk") and isToggleable()).performClick()
        compose.onNodeWithContentDescription("Shop options, Jan 1, 1970").performClick()
        compose.onNodeWithText("Delete shop").performClick()
        assertThat(store.deletions).isEqualTo(0)
        compose.onNodeWithText("Whole shop · Milk").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Milk").assertExists()
        compose.onNodeWithContentDescription("Shop options, Jan 1, 1970").performClick()
        compose.onNodeWithText("Delete shop").performClick()
        compose.onNodeWithTag("history_delete_confirm").performClick()
        compose.runOnIdle { assertThat(store.deletions).isEqualTo(1) }
        compose.waitUntil(10_000) { vm.state.value.history.trips.isEmpty() }
        compose.onNodeWithText("Milk").assertDoesNotExist()
        compose.onNodeWithText("Add selected (1)").assertDoesNotExist()
        compose.onNodeWithText("Shop deleted from history.").assertExists()
        assertThat(store.deletions).isEqualTo(1)
    }

    @Test fun `shopping statistics are collapsed and independent of purchase search`() {
        val vm = render()
        compose.onNodeWithTag("stats_shops").assertDoesNotExist()
        compose.onNodeWithTag("shopping_stats_toggle").performClick()
        compose.onNodeWithTag("stats_shops").assertTextEquals("Saved shops: 1")
        compose.onNodeWithTag("stats_purchases").assertTextEquals("Items recorded: 1")
        compose.onNodeWithTag("stats_different").assertTextEquals("Different items: 1")
        compose.runOnIdle { vm.search("nothing matches") }
        compose.onNodeWithTag("stats_purchases").assertTextEquals("Items recorded: 1")
        compose.onNodeWithTag("shopping_stats_toggle").performClick()
        compose.onNodeWithTag("stats_shops").assertDoesNotExist()
    }

    @Test fun `shops appear directly and management is behind history options`() {
        render()
        compose.onNodeWithText("Milk").assertIsDisplayed()
        compose.onNodeWithText("Export data").assertDoesNotExist()
        compose.onNodeWithText("Import data").assertDoesNotExist()
        compose.onNodeWithContentDescription("History options").performClick()
        compose.onNodeWithText("Export data").assertExists()
        compose.onNodeWithText("Import data").assertExists()
        compose.onNodeWithText("Add a past shop").performClick()
        compose.onNodeWithText("Save past shop").assertExists().assertIsNotEnabled()
    }

    @Test fun `selected purchases can be added above an open search keyboard`() {
        val vm = render()
        compose.onNodeWithText("Search past purchases").performClick().performTextReplacement("Milk")
        compose.onNode(hasText("Milk") and isToggleable()).performClick()
        val keyboard = (300 * screenDensity).toInt()
        compose.runOnIdle {
            ViewCompat.dispatchApplyWindowInsets(host, WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (24 * screenDensity).toInt()))
                .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
                .build())
        }
        compose.waitForIdle()
        val button = compose.onNodeWithText("Add selected (1)").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val bottom = compose.onRoot().fetchSemanticsNode().boundsInRoot.bottom
        assertThat(button.bottom).isAtMost(bottom - keyboard + 1f)
        compose.onNodeWithText("Add selected (1)").performClick()
        compose.waitUntil(10_000) { vm.state.value.notice == HistoryNotice.REBOUGHT }
    }

    @Test
    @Config(sdk = [33], qualifiers = "en-w411dp-h360dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `history information scrolls at large text while close stays reachable`() {
        val previousScale = RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setFontScale(1.8f)
        try {
            render(fontScale = 1.8f)
            assertThat(host.resources.configuration.fontScale).isWithin(0.01f).of(1.8f)
            compose.onNodeWithContentDescription("History options").performClick()
            compose.onNodeWithText("About your history").performClick()
            val explanation = "Exports include your named lists, shops, purchases and item preferences. Keys, membership and cached product data stay on the phone."
            val scroll = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText(explanation)))
            val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val dialogBounds = compose.onNode(isDialog()).fetchSemanticsNode().boundsInRoot
            val textBounds = compose.onNodeWithText(explanation).fetchSemanticsNode().boundsInRoot
            val scrollBounds = scroll.fetchSemanticsNode().boundsInRoot
            val configuration = host.resources.configuration
            val geometry = "host=${host.width}x${host.height}, config=${configuration.screenWidthDp}x${configuration.screenHeightDp}dp, " +
                "fontScale=${configuration.fontScale}/$effectiveFontScale, dialog=${dialogBounds.width}x${dialogBounds.height}, " +
                "textHeight=${textBounds.height}, scrollHeight=${scrollBounds.height}, maxRange=${range.maxValue()}"
            assertWithMessage(geometry).that(range.maxValue()).isGreaterThan(0f)
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) { action ->
                assertThat(action(0f, 10_000f)).isTrue()
            }
            compose.waitForIdle()
            assertWithMessage(geometry).that(range.value()).isGreaterThan(0f)
            compose.onNodeWithText(explanation).assertIsDisplayed()
            compose.onNodeWithText("Close").assertIsDisplayed().performClick()
            compose.onNodeWithText(explanation).assertDoesNotExist()
        } finally {
            RuntimeEnvironment.setFontScale(previousScale)
        }
    }

    @Test fun `adding selected purchases stays visible below the list`() {
        render()
        compose.onNode(hasText("Milk") and isToggleable()).performClick()
        compose.onNodeWithText("Add selected (1)").assertIsDisplayed()
    }

    @Test fun `search results offer a clear action without showing an empty history`() {
        val vm = render()
        compose.onNodeWithText("Search past purchases").performTextReplacement("missing")
        compose.waitUntil(10_000) { vm.state.value.query == "missing" }
        compose.onNodeWithText("Finish a shop to start your purchase history.").assertDoesNotExist()
        compose.onNodeWithText("Clear search").performClick()
        compose.waitUntil(10_000) { vm.state.value.query.isEmpty() }
        compose.onNodeWithText("Milk").assertExists()
    }

    @Test fun `repeated shop buttons say which shop they belong to`() {
        render()
        compose.onNodeWithContentDescription("Add receipt, Jan 1, 1970").assertExists()
        compose.onNodeWithContentDescription("Select this shop, Jan 1, 1970").assertExists()
    }

    @Test fun `an unread history shows progress instead of an empty one`() {
        val vm = HistoryViewModel(object : HistoryStore by NoHistoryStore { override fun observe() = kotlinx.coroutines.flow.MutableSharedFlow<HistorySnapshot>() },
            workDispatcher = kotlinx.coroutines.Dispatchers.Main.immediate)
        models.put("history-loading", vm)
        compose.setContent { UsualsTheme { HistoryScreen(vm) {} } }
        compose.onNodeWithTag("history_loading").assertExists()
        compose.onNodeWithText("Finish a shop to start your purchase history.").assertDoesNotExist()
    }

    @Test fun `a past shop takes its date from the calendar and shows why it was not saved`() {
        val fake = FakeHistoryStore().also { it.data.value = snapshot }
        var date = 0L
        render(store = object : HistoryStore by fake {
            override fun pastItemCount(text: String) = 1
            override suspend fun importPast(text: String, date_: Long, operationId: String, scope: String): FinishedTrip { date = date_; throw java.io.IOException() }
        })
        compose.onNodeWithContentDescription("History options").performClick()
        compose.onNodeWithText("Add a past shop").performClick()
        compose.onNodeWithContentDescription("Choose date").performClick()
        compose.onNodeWithText("OK").assertIsEnabled().performClick()
        compose.onNodeWithText("Paste the items you bought").performTextReplacement("milk")
        compose.onNodeWithText("Save past shop").performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(date).isLessThan(86_400_000L)
        compose.onNode(hasText("Could not save or read the data", substring = true) and hasAnyAncestor(isDialog())).assertExists()
    }

    // The passphrase fields are tested outside their dialog: a text field in an AlertDialog never becomes idle under Robolectric.
    @Test fun `a new passphrase is one line and has to be typed twice`() {
        var password by mutableStateOf("")
        var repeated by mutableStateOf("")
        compose.setContent { UsualsTheme { Column { NewPassphrase(password, { password = it }, repeated, { repeated = it }) } } }
        compose.onNodeWithText("Passphrase").performTextInput("long\nenough")
        compose.runOnIdle { assertThat(password).isEqualTo("longenough") }
        compose.onNodeWithText("Repeat passphrase").performTextInput("longenoug")
        compose.onNodeWithText("The passphrases do not match.").assertExists()
        assertThat(newPassphraseReady(password, repeated)).isFalse()
        compose.onNodeWithText("Repeat passphrase").performTextInput("h")
        compose.onNodeWithText("The passphrases do not match.").assertDoesNotExist()
        assertThat(newPassphraseReady(password, repeated)).isTrue()
        assertThat(newPassphraseReady("short", "short")).isFalse()
    }

    @Test fun `the keyboard submits the passphrase of a protected backup`() {
        var submitted = 0
        compose.setContent { UsualsTheme { PassphraseField("right one", {}, io.theficos.usuals.R.string.archive_passphrase) { submitted++ } } }
        compose.onNode(hasSetTextAction()).performImeAction()
        assertThat(submitted).isEqualTo(1)
    }

    @Test fun `an export shows that it is running and holds back a second one`() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val files = object : HistoryFiles by NoHistoryFiles {
            override val temporary = java.io.File(System.getProperty("java.io.tmpdir")!!)
            override fun write(uri: String): java.io.OutputStream = java.io.ByteArrayOutputStream()
        }
        val store = object : HistoryStore by NoHistoryStore {
            override fun observe() = flowOf(snapshot)
            override suspend fun writeArchive(output: java.io.OutputStream, includeReceipts: Boolean) { gate.await(); output.write("{}".toByteArray()) }
        }
        val vm = render(store = store, files = files)
        compose.onNodeWithTag("history_transfer").assertDoesNotExist()
        compose.onNodeWithContentDescription("History options").performClick()
        compose.onNodeWithText("Export data").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Protect with a passphrase (ZIP AES-256)").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Include receipt photos").assertHeightIsAtLeast(48.dp).assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText("Protect with a passphrase (ZIP AES-256)").assertIsToggleable().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Cancel").performClick()

        compose.runOnIdle { vm.exportArchive("content://example/archive", true, null) }
        compose.onNodeWithTag("history_transfer").assertExists()
        compose.onNodeWithContentDescription("History options").performClick()
        compose.onNodeWithText("Export data").assertIsNotEnabled()
        compose.onNodeWithText("Import data").assertIsNotEnabled()
        gate.complete(Unit)
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("history_transfer").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Export data").assertIsEnabled()
    }

    @Test fun `unsaved receipt lines survive a close until they are given up`() {
        val editor = ReceiptEditor(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate), object : ReceiptStore by NoReceiptStore {
            override suspend fun photo(uri: String) = io.theficos.usuals.llm.VisionChallenge.create().image
        }, { "2026-10-25" }, java.time.ZoneId.of("UTC")) {}
        editor.open("list")
        compose.setContent { UsualsTheme { ReceiptSheet(editor) } }
        compose.runOnIdle { editor.photo("content://example/receipt") }
        compose.waitUntil(10_000) { editor.state.value?.image != null }
        compose.runOnIdle { editor.text("milk") }
        compose.onNodeWithText("Close").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Discard changes?").assertExists()
        compose.onNodeWithText("Keep editing").performClick()
        compose.runOnIdle { assertThat(editor.state.value!!.text).isEqualTo("milk") }
        compose.onNodeWithText("Close").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Discard changes").performClick()
        compose.runOnIdle { assertThat(editor.state.value).isNull() }
    }
}
