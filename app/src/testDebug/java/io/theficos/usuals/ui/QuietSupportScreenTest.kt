package io.theficos.usuals.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.Gtin
import io.theficos.usuals.ui.account.AccountSignIn
import io.theficos.usuals.ui.account.AccountState
import io.theficos.usuals.ui.scan.ScanNameOffer
import io.theficos.usuals.ui.scan.ScanNameProblem
import io.theficos.usuals.ui.scan.ScanNameSheet
import io.theficos.usuals.ui.theme.UsualsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuietSupportScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun manual_sign_in_is_available_without_losing_the_server_draft() {
        var state by mutableStateOf(AccountState())
        var submitted = 0
        compose.setContent {
            UsualsTheme { Column(Modifier.fillMaxWidth()) {
                AccountSignIn(state, { state = state.copy(origin = it) }, { submitted++ }, {}, {})
            } }
        }
        compose.onNodeWithText("Server address").assertDoesNotExist()
        compose.onNodeWithText("Sign in without a QR code").performClick()
        compose.onNodeWithText("Server address").performTextInput("https://usuals.example.org")
        compose.onNodeWithText("Sign in without a QR code").performClick()
        compose.onNodeWithText("Server address").assertDoesNotExist()
        compose.onNodeWithText("Sign in without a QR code").performClick()
        compose.onNodeWithText("https://usuals.example.org").assertExists()
        compose.onNodeWithText("Sign in in your browser").performClick()
        assertThat(submitted).isEqualTo(1)
    }

    @Test fun an_incoming_server_address_reveals_the_manual_sign_in_path() {
        var state by mutableStateOf(AccountState())
        compose.setContent {
            UsualsTheme { Column { AccountSignIn(state, {}, {}, {}, {}) } }
        }
        compose.runOnIdle { state = state.copy(origin = "https://usuals.example.org") }
        compose.onNodeWithText("https://usuals.example.org").assertExists()
        compose.onNodeWithText("Sign in without a QR code").performClick()
        compose.runOnIdle { state = state.copy(origin = "https://other.example.org") }
        compose.onNodeWithText("https://other.example.org").assertExists()
    }

    @Test fun manual_scan_capture_is_primary_and_online_lookup_requires_a_choice() {
        var added: String? = null
        var lookup = 0
        compose.setContent {
            UsualsTheme {
                ScanNameSheet(ScanNameOffer(requireNotNull(Gtin.parse("3017620422003")), null, null, false,
                    ScanNameProblem.LOOKUP_DISABLED), 1, false, { name, _ -> added = name }, {}, {}, { lookup++ })
            }
        }
        compose.onNodeWithText("Enable product names").assertDoesNotExist()
        compose.onNodeWithText("Name").performTextInput("Milk")
        compose.onNodeWithText("Add to list").assertIsDisplayed().performClick()
        assertThat(added).isEqualTo("Milk")
        assertThat(lookup).isEqualTo(0)
        compose.onNodeWithText("Online product lookup").performClick()
        compose.onNodeWithText("Enable product names").performClick()
        assertThat(lookup).isEqualTo(1)
    }

    @Test fun scan_confirmation_stays_visible_with_large_text() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.6f)) {
                UsualsTheme {
                    ScanNameSheet(ScanNameOffer(requireNotNull(Gtin.parse("3017620422003")), "Milk", null, false,
                        ScanNameProblem.UNAVAILABLE), 3, false, { _, _ -> }, {}, {}, onRetry = {})
                }
            }
        }
        compose.onNodeWithText("Add to list").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Don't add the rest").assertIsDisplayed()
    }

    @Test fun the_keyboard_signs_in_once_an_address_is_there() {
        var state by mutableStateOf(AccountState())
        var submitted = 0
        compose.setContent {
            UsualsTheme { Column { AccountSignIn(state, { state = state.copy(origin = it) }, { submitted++ }, {}, {}) } }
        }
        compose.onNodeWithText("Sign in without a QR code").performClick()
        compose.onNodeWithText("Server address").performImeAction()
        assertThat(submitted).isEqualTo(0)
        compose.onNodeWithText("Server address").performTextInput("https://usuals.example.org")
        compose.onNodeWithText("https://usuals.example.org").performImeAction()
        assertThat(submitted).isEqualTo(1)
    }

    @Test fun a_product_that_was_not_added_says_so_on_its_sheet() {
        val offer = ScanNameOffer(requireNotNull(Gtin.parse("3017620422003")), "Milk", null, false)
        var shown by mutableStateOf(offer)
        compose.setContent { UsualsTheme { ScanNameSheet(shown, 1, false, { _, _ -> }, {}, {}, onRetry = {}) } }
        val failed = "Could not save or read the data. Your list is still here. Try again."
        compose.onNodeWithText(failed).assertDoesNotExist()
        compose.runOnIdle { shown = offer.copy(addFailed = true) }
        compose.onNodeWithText(failed).assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText("Add to list").assertIsEnabled()
    }

    @Test fun swiping_one_scan_away_still_shows_the_next_one() {
        val offers = listOf("3017620422003" to "Cocoa", "4006381333931" to "Pen").map { (code, name) -> ScanNameOffer(requireNotNull(Gtin.parse(code)), name, null, false) }
        var queue by mutableStateOf(offers)
        compose.setContent { UsualsTheme { queue.firstOrNull()?.let { ScanNameSheet(it, queue.size, false, { _, _ -> }, { queue = queue.drop(1) }, {}, onRetry = {}) } } }
        compose.onNodeWithText("Cocoa").assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
        assertThat(queue).hasSize(1)
        compose.onNodeWithText("Pen").assertIsDisplayed()
    }
}
