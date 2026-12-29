package io.theficos.usuals.ui.shopping

import android.Manifest
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.ui.theme.UsualsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en-w411dp-h891dp")
class ReminderSheetTest {
    @get:Rule val compose = createComposeRule()
    private var closed = 0
    private var stored: String? = null
    private fun controller() = ReminderController({ stored }, { stored = it }, {}, {}, {}, { 1_800_000_000_000L }, { ZoneOffset.UTC })
    private fun show(controller: ReminderController) {
        // Android refuses the permission, as it does after two refusals.
        val refusing = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    dispatchResult(requestCode, false)
                }
            }
        }
        compose.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides refusing) {
            UsualsTheme { ReminderSheet(controller) { closed++ } }
        } }
    }
    private val warning = "Allow notifications to receive reminders. You can change this in Android settings."

    @Test fun `the permission warning waits until a reminder was asked for and refused`() {
        show(controller())
        compose.onNodeWithText(warning).assertDoesNotExist()
        compose.onNodeWithText("Enable reminder").performClick()
        compose.onNodeWithText(warning).assertExists()
    }

    @Test fun `a changed day is not lost on closing without a question`() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val controller = controller().apply { configure(true, 6, 9, 0) }
        show(controller)
        compose.onNodeWithText("Not saved yet").assertDoesNotExist()
        compose.onNodeWithText("Saturday").performClick()
        compose.onNodeWithText("Tuesday").performClick()
        compose.onNodeWithText("Not saved yet").assertExists()
        compose.onNodeWithText("Close").performScrollTo().performClick()
        compose.onNodeWithText("Keep editing").performClick()
        assertThat(closed).isEqualTo(0)
        compose.onNodeWithText("Save reminder").performScrollTo().performClick()
        compose.waitUntil(5_000) { controller.state.value.day == 2 }
        compose.onNodeWithText("Not saved yet").assertDoesNotExist()
        compose.onNodeWithText("Close").performScrollTo().performClick()
        compose.runOnIdle { assertThat(closed).isEqualTo(1) }
    }
}
