package io.theficos.usuals.ui.history

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArchiveCountResourcesTest {
    @Test fun `archive summaries use native singular and plural quantities in every language`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expected = mapOf(
            "en" to ("1 list" to "2 lists"), "es" to ("1 lista" to "2 listas"),
            "it" to ("1 lista" to "2 liste"), "fr" to ("1 liste" to "2 listes"), "de" to ("1 Liste" to "2 Listen"),
        )
        for ((language, forms) in expected) {
            val configuration = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
            val resources = context.createConfigurationContext(configuration).resources
            assertThat(resources.getQuantityString(R.plurals.archive_count_lists, 1, 1)).isEqualTo(forms.first)
            assertThat(resources.getQuantityString(R.plurals.archive_count_lists, 2, 2)).isEqualTo(forms.second)
            for (resource in listOf(R.plurals.archive_count_photos, R.plurals.archive_count_rows, R.plurals.archive_count_shops,
                R.plurals.archive_count_purchases, R.plurals.archive_count_unchanged, R.plurals.archive_omitted_photos,
                R.plurals.archive_photo_count, R.plurals.archive_retention_warning)) {
                assertThat(resources.getQuantityString(resource, 1, 1)).isNotEqualTo(resources.getQuantityString(resource, 2, 1))
            }
        }
    }
}
