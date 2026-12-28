package io.theficos.usuals.ui.list

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.ItemId
import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.model.Quantity
import io.theficos.usuals.parse.IngredientLineParser
import io.theficos.usuals.recipe.MarkdownIngredients
import java.util.Locale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ShareRoundTripTest {
    @Test fun shareWithBrowserInEachLocale() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val parser = IngredientLineParser()
        val markdown = MarkdownIngredients()
        val fixtures = requireNotNull(javaClass.getResourceAsStream("/share-roundtrip.txt")).bufferedReader().use { it.readLines() }
        assertThat(fixtures).hasSize(15)
        for (line in fixtures) {
            val (language, unit, name, phone, web) = line.split('|')
            val context = app.createConfigurationContext(Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(language))
            })
            val quantity = Quantity(if (unit == "LITRE") 1.5 else 2.0, MeasureUnit.valueOf(unit))
            val row = ListRow(ItemId("sample"), name, quantity, note = "private")
            assertThat(shareLine(context, row)).isEqualTo(phone)
            val item = requireNotNull(parser.parse(markdown.read("# Market\n$web").ingredients.single()))
            assertThat(item.name).ignoringCase().isEqualTo(name)
            assertThat(item.quantity).isEqualTo(quantity)
        }
    }
}
