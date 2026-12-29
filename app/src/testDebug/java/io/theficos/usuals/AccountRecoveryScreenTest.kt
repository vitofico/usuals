package io.theficos.usuals

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.theficos.usuals.sync.*
import io.theficos.usuals.ui.account.*
import io.theficos.usuals.ui.theme.UsualsTheme
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en-w320dp-h640dp")
class AccountRecoveryScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var approved = 0
    private var signouts = 0
    private var exports = 0
    private var needsApproval = false
    private val discarded = mutableListOf<String>()
    private var failures = emptyList<FailedChange>()
    private fun viewModel(): AccountViewModel {
        val store = object : SyncStateStore {
            var state = ClientState(connection = ServerConnection("https://usuals.example.org",
                InstanceInfo(name = "Usuals", server = ServerInfo("synthetic-server", "synthetic-key"), accounts = true, ai = false),
                "alice", "synthetic-token", Long.MAX_VALUE, account = ConnectionAccount("alice", "Alice")))
            override fun read() = state
            override fun update(change: (ClientState) -> ClientState) = change(state).also { state = it }
        }
        val connection = ConnectionClient(store, object : RelayTransport {
            override suspend fun request(origin: String, method: String, path: String, body: ByteArray?, token: String?, maxResponse: Int): WireResponse = error("unexpected request")
        })
        val session = object : AccountSession {
            override suspend fun expired() = false
            override suspend fun name() = "Alice"
            override fun needsUploadApproval() = needsApproval
            override suspend fun uploadSummary() = UploadSummary(7, 3)
            override suspend fun receiptPhotos() = 4
            override suspend fun failedChanges() = failures
            override suspend fun discardChange(list: String, id: String) { discarded += id; failures = emptyList() }
            override suspend fun connected() { approved++; needsApproval = false }
            override suspend fun signOut(force: Boolean): Int { signouts++; return 0 }
        }
        return AccountViewModel(connection, session, Dispatchers.Main.immediate)
    }

    @Test fun uploadReviewShowsDestinationCountsAndAnExportBeforeApproval() {
        needsApproval = true
        val vm = viewModel()
        compose.setContent { UsualsTheme { AccountScreen(vm, {}, onExport = { exports++ }) } }
        compose.onNodeWithText(compose.activity.getString(R.string.account_upload_destination, "Alice", "https://usuals.example.org")).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.account_upload_lists, 7, 7)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.account_upload_archived, 3, 3)).assertIsDisplayed()
        assertEquals(0, approved)
        compose.onNodeWithText(compose.activity.getString(R.string.account_export_history)).performScrollTo().performClick()
        assertEquals(1, exports)
        assertEquals(0, approved)
        compose.onNodeWithText(compose.activity.getString(R.string.account_upload_approve)).performScrollTo().performClick()
        assertEquals(1, approved)
    }

    @Test fun signOutShowsThePhotoLossAndExportCanLeaveWithoutRemovingAnything() {
        val vm = viewModel()
        compose.setContent { UsualsTheme { AccountScreen(vm, {}, onExport = { exports++ }) } }
        compose.onNodeWithText(compose.activity.getString(R.string.account_sign_out)).performScrollTo().performClick()
        compose.onNodeWithText(compose.activity.resources.getQuantityString(R.plurals.account_receipts_removed, 4, 4)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.account_export_history)).performScrollTo().performClick()
        assertEquals(1, exports)
        assertEquals(0, signouts)
    }

    @Test fun discardingARefusedChangeAsksFirst() {
        failures = listOf(FailedChange("home", "change", "Home", "Bread", true))
        val vm = viewModel()
        compose.setContent { UsualsTheme { AccountScreen(vm, {}, onExport = {}) } }
        val discard = compose.activity.getString(R.string.account_failed_discard)
        compose.onNodeWithText(discard).performScrollTo().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.account_failed_discard_help)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.edit_cancel)).performClick()
        assertEquals(emptyList<String>(), discarded)
        compose.onNodeWithText(discard).performScrollTo().performClick()
        compose.onNodeWithTag("discard_confirm").performClick()
        assertEquals(listOf("change"), discarded)
    }

    @Test fun aLinkShowsItsAddressWhenNoAppOpensIt() {
        // How Compose's own handler reports a phone without a browser.
        val nothing = object : androidx.compose.ui.platform.UriHandler {
            override fun openUri(uri: String) = throw IllegalArgumentException("Can't open $uri.")
        }
        val vm = viewModel()
        compose.setContent { UsualsTheme {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides nothing) { AccountScreen(vm, {}, onExport = {}) }
        } }
        compose.onNodeWithText(compose.activity.getString(R.string.settings_server_account)).performScrollTo().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.link_unavailable, "https://usuals.example.org")).assertIsDisplayed()
    }
}
