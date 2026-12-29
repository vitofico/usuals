package io.theficos.usuals.recipe

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.*
import io.theficos.usuals.parse.*
import org.junit.Test

class RecipeImprovementsTest {
    private val planner = IngredientReviewPlanner(IngredientLineParser(), listOf("salt"))
    @Test fun compatible_metric_ingredients_combine_but_incompatible_units_stay_for_review() {
        val rows = planner.plan(listOf("500 g flour", "0.5 kg flour", "2 packs tomatoes", "3 tomatoes"), HistorySnapshot(), emptyList(), 0)
        assertThat(rows.first().item.quantity).isEqualTo(Quantity(1000.0, MeasureUnit.GRAM))
        assertThat(rows.first().original).contains("0.5 kg flour")
        assertThat(rows.last().item.quantity).isNull()
        assertThat(rows.last().item.note).contains("2 packs tomatoes")
    }
    @Test fun pantry_overrides_resolve_confirmed_aliases_without_changing_other_households() {
        val history = HistorySnapshot(aliases = listOf(ItemAlias("sea salt", "salt")))
        assertThat(planner.plan(listOf("sea salt"), history, emptyList(), 0, pantryOverrides = mapOf("salt" to false)).single().reason).isEqualTo(IngredientReason.NONE)
        assertThat(planner.plan(listOf("sea salt"), history, emptyList(), 0).single().reason).isEqualTo(IngredientReason.PANTRY)
    }
    @Test fun numeric_servings_scale_explicit_amounts_and_preserve_originals() {
        val original = planner.plan(listOf("500 g flour", "salt to taste"), HistorySnapshot(), emptyList(), 0)
        val scaled = RecipeScaling.scale(original, 4.0, 2.0)
        assertThat(scaled.first().item.quantity).isEqualTo(Quantity(250.0, MeasureUnit.GRAM))
        assertThat(scaled.map { it.original }).isEqualTo(original.map { it.original })
        assertThat(scaled.last().item.quantity).isNull()
        assertThat(RecipeScaling.servings("4 servings")).isEqualTo(4.0)
        for (yield in listOf("4, 4 servings", "Serves 4", "Para: 4 personas", "4")) assertThat(RecipeScaling.servings(yield)).isEqualTo(4.0)
        for (yield in listOf("4-6", "4 to 6", "four", "4, 6 servings", "0", "1/2", "9-inch pie", "1.000,5", "")) assertThat(RecipeScaling.servings(yield)).isNull()
    }
    @Test fun extraction_reports_source_count_at_the_bound_and_deduplicates_metadata() {
        fun recipe(count: Int) = """<script type="application/ld+json">{"@type":"Recipe","name":"Soup","recipeIngredient":[${(1..count).joinToString(",") { "\"ingredient $it\"" }}]}</script>"""
        val extractor = RecipeJsonLd()
        for (count in listOf(149, 150, 151)) {
            val document = extractor.extract(recipe(count))!!
            assertThat(document.ingredients).hasSize(minOf(150, count))
            assertThat(document.sourceIngredientCount).isEqualTo(count)
        }
        assertThat(extractor.extractAll(recipe(2) + recipe(2))).hasSize(1)
        assertThat(extractor.extractAll(recipe(2) + recipe(3))).hasSize(2)
    }

    @Test fun keeps_distinct_yields_and_methods_with_the_same_ingredients() {
        fun recipe(count: Int, method: String = "Mix") = """<script type="application/ld+json">{"@type":"Recipe","name":"Soup","recipeIngredient":["1 tomato"],"recipeYield":"$count","recipeInstructions":"$method"}</script>"""
        val extractor = RecipeJsonLd()
        assertThat(extractor.extractAll(recipe(2) + recipe(4) + recipe(2) + recipe(2, "Boil"))).hasSize(3)
        assertThat(extractor.extractAll((1..14).joinToString("") { recipe(it) })).hasSize(12)
        assertThat(RecipeScaling.servings("2,5 porzioni")).isEqualTo(2.5)
        assertThat(RecipeScaling.servings("1,000")).isNull()
    }

    @Test fun compares_compatible_amounts_in_the_unit_on_the_list() {
        val row = IngredientReview("rice", "rice", ParsedItem("rice", Quantity(0.75, MeasureUnit.KILOGRAM)),
            IngredientReason.ON_LIST, listed = Quantity(500.0, MeasureUnit.GRAM))
        assertThat(row.shortfall).isEqualTo(Quantity(250.0, MeasureUnit.GRAM))
        assertThat(row.copy(listed = Quantity(1.0, MeasureUnit.LITRE)).shortfall).isNull()
        fun gap(wanted: Double) = row.copy(item = ParsedItem("rice", Quantity(wanted, MeasureUnit.KILOGRAM)),
            listed = Quantity(0.3, MeasureUnit.KILOGRAM)).shortfall
        assertThat(gap(0.1 + 0.2)).isNull()
        assertThat(gap(0.3001)?.unit).isEqualTo(MeasureUnit.GRAM)
        assertThat(gap(0.3001)!!.amount).isWithin(0.0001).of(0.1)
    }
}
