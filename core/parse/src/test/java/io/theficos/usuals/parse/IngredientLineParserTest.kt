package io.theficos.usuals.parse

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.*
import org.junit.Test

class IngredientLineParserTest {
    private val parser = IngredientLineParser()
    @Test fun `a preparation comma stays with one ingredient`() {
        val item = parser.parse("1 cebolla, picada")!!
        assertThat(item.name).isEqualTo("cebolla")
        assertThat(item.quantity).isEqualTo(Quantity.pieces(1))
        assertThat(item.note).isEqualTo("picada")
        assertThat(parser.parse("1,5 l milk")!!.quantity).isEqualTo(Quantity(1.5, MeasureUnit.LITRE))
    }
    @Test fun `fractions are exact and ambiguous cup measures stay in notes`() {
        assertThat(parser.parse("1 1/2 kg tomatoes")!!.quantity).isEqualTo(Quantity(1.5, MeasureUnit.KILOGRAM))
        assertThat(parser.parse("½ l milk")!!.quantity).isEqualTo(Quantity(0.5, MeasureUnit.LITRE))
        val cup = parser.parse("1/2 cup flour, sifted")!!
        assertThat(cup.name).isEqualTo("flour")
        assertThat(cup.quantity).isNull()
        assertThat(cup.note).isEqualTo("0.5 cup, sifted")
    }
    @Test fun `nested preparation parentheses and printed metric equivalents keep a usable name`() {
        val onion = parser.parse("1 onion (, chopped (white, yellow or red))")!!
        assertThat(onion.name).isEqualTo("onion")
        assertThat(onion.quantity).isEqualTo(Quantity.pieces(1))
        assertThat(parser.parse("1 lb / 500g beef (or pork, optional)")!!.name).isEqualTo("beef")
        assertThat(parser.parse("1 lb / 500g beef")!!.quantity).isEqualTo(Quantity(500.0, MeasureUnit.GRAM))
        assertThat(parser.parse("2 cups (250g) flour")!!.quantity).isEqualTo(Quantity(250.0, MeasureUnit.GRAM))
    }

    @Test fun fractions_glued_to_known_units_preserve_unknown_suffixes() {
        assertThat(parser.parse("1/2kg flour")!!.quantity).isEqualTo(Quantity(0.5, MeasureUnit.KILOGRAM))
        assertThat(parser.parse("1 1/2kg flour")!!.quantity).isEqualTo(Quantity(1.5, MeasureUnit.KILOGRAM))
        assertThat(parser.parse("1/0kg flour")!!.name).contains("1/0kg")
        assertThat(parser.parse("1/2xyz flour")!!.name).contains("1/2xyz")
    }

    @Test fun a_recipe_line_reads_multiples_of_a_unit_and_glued_measures() {
        assertThat(parser.parse("50 cl de crème")!!.quantity).isEqualTo(Quantity(500.0, MeasureUnit.MILLILITRE))
        assertThat(parser.parse("2 etti di prosciutto")!!.quantity).isEqualTo(Quantity(200.0, MeasureUnit.GRAM))
        val cream = parser.parse("1/2cup half and half")!!
        assertThat(cream.name).isEqualTo("half and half")
        assertThat(cream.quantity).isNull()
    }
}
