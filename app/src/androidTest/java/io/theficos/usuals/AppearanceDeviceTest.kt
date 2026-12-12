package io.theficos.usuals

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.theficos.usuals.ui.settings.AppearanceSection
import io.theficos.usuals.ui.theme.AppPalette
import io.theficos.usuals.ui.theme.UsualsTheme
import org.junit.Rule
import org.junit.Test

class AppearanceDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun savedPlumIsExplainedUntilAegeanIsChosen() {
        var selected by mutableStateOf(AppPalette.PLUM)
        compose.setContent {
            UsualsTheme(palette = selected) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AppearanceSection(selected, onSelect = { selected = it })
                }
            }
        }
        val legacy = compose.onNodeWithText(compose.activity.getString(R.string.appearance_plum_current))
        val aegean = compose.onNodeWithText(compose.activity.getString(R.string.appearance_aegean))
        legacy.assertExists()
        aegean.performScrollTo().performClick()
        aegean.assertIsSelected()
        legacy.assertDoesNotExist()
    }
}
