package io.theficos.usuals.di

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PreferenceRecipeChoicesTest {
    @Test fun failed_copy_keeps_source_and_retry_preserves_destination_then_explicit_commit_cleans_source() = runTest {
        withContext(Dispatchers.IO) {
            val choices = PreferenceRecipeChoices(ApplicationProvider.getApplicationContext<Context>())
            choices.clear()
            choices.pantry("old", "salt", false)
            val details = RepeatDetails(Quantity.pieces(2), "corner", "whole")
            choices.repeat("old", "milk", details)
            choices.remap("old", "new")
            // Simulated Room rollback leaves the durable original usable.
            assertThat(choices.pantry("old")["salt"]).isFalse()
            assertThat(choices.repeat("old", "milk")).isEqualTo(details)
            choices.pantry("new", "salt", true)
            choices.remap("old", "new")
            assertThat(choices.pantry("new")["salt"]).isTrue()
            assertThat(choices.repeat("new", "milk")).isEqualTo(details)
            choices.finishRemap("old")
            assertThat(choices.pantry("old")).isEmpty()
            assertThat(choices.repeat("old", "milk")).isNull()
            assertThat(choices.repeat("new", "milk")).isEqualTo(details)
            choices.clear()
        }
    }
}
