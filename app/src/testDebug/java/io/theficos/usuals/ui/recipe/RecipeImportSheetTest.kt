package io.theficos.usuals.ui.recipe

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import io.theficos.usuals.ui.theme.UsualsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en")
class RecipeImportSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `close dismisses a recipe while its page is loading`() {
        var visible by mutableStateOf(true)
        compose.setContent {
            UsualsTheme {
                if (visible) RecipeImportSheet(RecipeUiState(url = "https://example.org/slow", busy = true),
                    onUrl = {}, onRead = {}, onModel = {}, onToggle = {}, onAdd = {}, onDismiss = { visible = false })
            }
        }
        compose.onNodeWithText("Close").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("Import list or recipe").assertDoesNotExist()
    }
    @Test fun `a note that is too long says so above a long pasted text`() {
        val note = (1..600).joinToString("\n") { "- item $it" }
        compose.setContent { UsualsTheme {
            RecipeImportSheet(RecipeUiState(source = RecipeSource.MARKDOWN, markdown = note, result = RecipeLoad.Failed(importProblem = ImportProblem.TOO_LARGE)),
                onUrl = {}, onRead = {}, onModel = {}, onToggle = {}, onAdd = {}, onDismiss = {})
        } }
        compose.onNodeWithText("This source is too large", substring = true).assertIsDisplayed()
    }
    @Test fun `Markdown and photo both require an explicit review action`() {
        var state by mutableStateOf(RecipeUiState(source = RecipeSource.MARKDOWN, markdown = "- milk"))
        var reads = 0
        compose.setContent { UsualsTheme {
            RecipeImportSheet(state, onUrl = {}, onRead = {}, onModel = { reads++ }, onToggle = {}, onAdd = {}, onDismiss = {},
                onSource = { state = state.copy(source = it) }, onReadMarkdown = { reads++ })
        } }
        compose.onNodeWithText("Review items").performScrollTo().performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assert(reads == 1); state = state.copy(source = RecipeSource.PHOTO,
            result = RecipeLoad.Photo(io.theficos.usuals.llm.VisionChallenge.create().image)) }
        compose.onNodeWithText("Read photo with my model").performScrollTo().assertIsEnabled()
        compose.runOnIdle { assert(reads == 1) }
        compose.onNodeWithText("Read photo with my model").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assert(reads == 2) }
    }

    @Test fun `a phone without a file picker says the file was not read`() {
        var failures = 0
        val registry = object : androidx.activity.result.ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: androidx.activity.result.contract.ActivityResultContract<I, O>, input: I, options: androidx.core.app.ActivityOptionsCompat?) =
                throw android.content.ActivityNotFoundException()
        }
        val owner = object : androidx.activity.result.ActivityResultRegistryOwner { override val activityResultRegistry = registry }
        compose.setContent { UsualsTheme {
            androidx.compose.runtime.CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides owner) {
                RecipeImportSheet(RecipeUiState(source = RecipeSource.MARKDOWN), onUrl = {}, onRead = {}, onModel = {}, onToggle = {}, onAdd = {}, onDismiss = {},
                    onFileFailure = { failures++ })
            }
        } }
        compose.onNodeWithText("Open text or Markdown file").performScrollTo().performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assert(failures == 1) }
    }

    @Test fun `an ingredient is chosen by its name and its other controls stay separate`() {
        val toggled = mutableListOf<Int>()
        var kept: Boolean? = null
        val row = io.theficos.usuals.recipe.IngredientReview("milk", "200 ml milk", io.theficos.usuals.parse.ParsedItem("Milk"), io.theficos.usuals.recipe.IngredientReason.NONE)
        compose.setContent { UsualsTheme {
            RecipeImportSheet(RecipeUiState(result = RecipeLoad.Review("https://example.org/r", "Pancakes", null, listOf(row))),
                onUrl = {}, onRead = {}, onModel = {}, onToggle = { toggled += it }, onAdd = {}, onDismiss = {}, onPantry = { _, keep -> kept = keep })
        } }
        compose.onNodeWithText("Milk").performScrollTo().assertIsToggleable().assertHeightIsAtLeast(48.dp).assertIsOff()
            .performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assert(toggled == listOf(0)) }
        compose.onNodeWithText("Usually keep this").performScrollTo().assertIsToggleable().performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.runOnIdle { assert(kept == true); assert(toggled.size == 1) }
        compose.onNodeWithText("Pancakes").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }
}
