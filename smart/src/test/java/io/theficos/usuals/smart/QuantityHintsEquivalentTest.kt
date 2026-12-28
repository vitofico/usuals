package io.theficos.usuals.smart

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.*
import org.junit.Test

class QuantityHintsEquivalentTest {
    private fun purchase(id: String, quantity: Quantity, at: Long) = Purchase(ItemId(id), id, "flour", "flour", quantity = quantity, boughtAt = at)
    @Test fun one_vote_per_trip_and_no_hint_for_ties_or_mixed_trips() {
        val half = Quantity(500.0, MeasureUnit.GRAM)
        val kg = Quantity(0.5, MeasureUnit.KILOGRAM)
        val a = purchase("a", half, 1)
        val duplicate = a.copy(id = ItemId("aa"))
        val b = purchase("b", kg, 2)
        val hints = QuantityHints()
        assertThat(hints.hint(listOf(a, duplicate))).isNull()
        assertThat(hints.hint(listOf(a, duplicate, b))).isEqualTo(kg)
        assertThat(hints.hint(listOf(a, duplicate.copy(quantity = Quantity.pieces(2)), b))).isNull()
        assertThat(hints.hint(listOf(a, b, purchase("c", Quantity.pieces(2), 3), purchase("d", Quantity.pieces(2), 4)))).isNull()
    }

    @Test fun physical_equivalents_count_together_and_latest_familiar_unit_is_displayed() {
        assertThat(QuantityHints().hint(listOf(purchase("a", Quantity(1000.0, MeasureUnit.GRAM), 1), purchase("b", Quantity(1.0, MeasureUnit.KILOGRAM), 2))))
            .isEqualTo(Quantity(1.0, MeasureUnit.KILOGRAM))
        assertThat(QuantityHints().hint(listOf(purchase("a", Quantity(1.0, MeasureUnit.PIECE), 1), purchase("b", Quantity(1.0, MeasureUnit.PACK), 2)))).isNull()
    }
    @Test fun replay_uses_earlier_distinct_shops_and_never_mutates_ranking() {
        val trips = listOf(Trip("one", 10), Trip("two", 20), Trip("three", 30))
        val history = HistorySnapshot(trips = trips, purchases = listOf(
            Purchase(ItemId("a"), "one", "milk", "milk", boughtAt = 10),
            Purchase(ItemId("b"), "one", "milk", "milk", boughtAt = 10),
            Purchase(ItemId("c"), "two", "milk", "milk", boughtAt = 20),
            Purchase(ItemId("d"), "three", "milk", "milk", boughtAt = 30)))
        val report = AutocompleteReplay().evaluate(history)
        assertThat(report.current.queries).isEqualTo(2)
        assertThat(report.current.topOneHits).isEqualTo(2)
        assertThat(report.distinctShops).isEqualTo(report.current)
        assertThat(history.purchases).hasSize(4)
    }
}
