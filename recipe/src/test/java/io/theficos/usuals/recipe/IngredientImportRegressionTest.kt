package io.theficos.usuals.recipe

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.HistorySnapshot
import io.theficos.usuals.model.ItemAlias
import io.theficos.usuals.parse.IngredientLineParser
import org.junit.Test

class IngredientImportRegressionTest {
    @Test fun standaloneRuleAndListTitleDoNotHideShoppingRows() {
        val parser = MarkdownIngredients()
        assertThat(parser.read("---\n\n- milk\n- flour").ingredients).containsExactly("milk", "flour").inOrder()
        assertThat(parser.read("# Notes\n- [ ] milk").ingredients).containsExactly("milk")
    }

    @Test fun jsonLdAcceptsUnquotedTypeAndPreservesStructuredNamesAndFractions() {
        val document = RecipeJsonLd().extract("""
            <script type=application/ld+json>
            {"@type":"Recipe","recipeIngredient":[{"value":2,"unitText":"kg","text":"flour"},"&frac12; kg sugar"]}
            </script>
        """.trimIndent())!!
        assertThat(document.ingredients).containsExactly("2 kg flour", "½ kg sugar").inOrder()
        assertThat(IngredientLineParser().parse(document.ingredients.last())?.quantity?.amount).isEqualTo(0.5)
    }

    @Test fun exactPantryOverrideBeatsEarlierAlias() {
        val planner = IngredientReviewPlanner(IngredientLineParser(), emptyList())
        val history = HistorySnapshot(aliases = listOf(ItemAlias("leche", "milk")))
        val rows = planner.plan(listOf("Milk"), history, emptyList(), 0L,
            pantryOverrides = linkedMapOf("leche" to true, "milk" to false))
        assertThat(rows.single().reason).isEqualTo(IngredientReason.NONE)
    }
}
