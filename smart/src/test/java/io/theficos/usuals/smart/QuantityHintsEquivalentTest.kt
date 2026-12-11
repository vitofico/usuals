package io.theficos.usuals.smart

import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.model.*
import org.junit.Test

class QuantityHintsEquivalentTest {
    private fun purchase(id: String, quantity: Quantity, at: Long) = Purchase(ItemId(id), id, "flour", "flour", quantity = quantity, boughtAt = at)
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
