package io.theficos.usuals.ui.list

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.model.Quantity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en")
class QuantityTextTest {
    @Test
    fun `quantities render with app resources and locale-aware numbers`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cases = listOf(
            Quantity.pieces(2) to "×2",
            Quantity(0.0004, MeasureUnit.KILOGRAM) to "0.0004 kg",
            Quantity(0.5, MeasureUnit.KILOGRAM) to "0.5 kg",
            Quantity(1.5, MeasureUnit.LITRE) to "1.5 l",
            Quantity(2.0, MeasureUnit.LITRE) to "2 l",
            Quantity(500.0, MeasureUnit.GRAM) to "500 g",
            Quantity(750.0, MeasureUnit.MILLILITRE) to "750 ml",
            Quantity(2.0, MeasureUnit.PACK) to "2 pk",
        )
        for ((quantity, text) in cases) {
            assertWithMessage("formatting $quantity").that(formatQuantity(context, quantity)).isEqualTo(text)
        }
    }

    @Test fun arabic_keyboard_and_editable_amounts_round_trip_without_grouping() {
        val quantity = Quantity(1.23456, MeasureUnit.LITRE)
        val amount = editableAmount(quantity, java.util.Locale.forLanguageTag("ar-EG"))
        assertWithMessage("importable text").that(amount).isEqualTo("1.23456")
        assertWithMessage("editor round trip").that(parseEditableAmount(amount)).isEqualTo(quantity.amount)
        assertWithMessage("Arabic keyboard").that(parseEditableAmount("١٫٢٣٤٥٦")).isEqualTo(quantity.amount)
        assertWithMessage("mixed separators").that(parseEditableAmount("١٫٢,٣")).isNull()
    }

    @Test fun decimal_comma_editing_keeps_full_precision() {
        assertWithMessage("decimal separator").that(editableAmount(Quantity(1.23456, MeasureUnit.LITRE), java.util.Locale.GERMAN))
            .isEqualTo("1,23456")
    }

    @Test fun `three decimals are never written as thousands`() {
        val root = java.util.Locale.ROOT
        assertThat(editableAmount(Quantity(1.125, MeasureUnit.GRAM), root)).isEqualTo("1.1250")
        assertThat(editableAmount(Quantity(1.234, MeasureUnit.KILOGRAM), root)).isEqualTo("1.234")
        assertThat(io.theficos.usuals.parse.IngredientLineParser().parse("1.1250 g saffron")!!.quantity)
            .isEqualTo(Quantity(1.125, MeasureUnit.GRAM))
    }
}
