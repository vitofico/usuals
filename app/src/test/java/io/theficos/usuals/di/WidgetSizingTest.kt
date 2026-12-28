package io.theficos.usuals.di

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WidgetSizingTest {
    @Test fun `small widgets keep the count instead of shrinking text`() {
        assertThat(widgetLineBudget(140, 2f)).isEqualTo(0)
        assertThat(widgetLineBudget(220, 1f)).isGreaterThan(0)
    }
    @Test fun `a long list keeps a remainder while a short list uses the whole budget`() {
        assertThat(widgetVisibleCount(3, 2)).isEqualTo(1)
        assertThat(widgetVisibleCount(2, 2)).isEqualTo(2)
        assertThat(widgetVisibleCount(3, 0)).isEqualTo(0)
    }

    @Test fun deferred_item_is_hidden_until_a_new_trip_or_lifecycle() {
        val item = io.theficos.usuals.model.Item(io.theficos.usuals.model.ItemId("milk"), "milk", "milk", "milk",
            createdAt = 123, updatedAt = 123)
        val saved = io.theficos.usuals.ui.shopping.DeferredShoppingRows(setOf("old"), mapOf("milk" to "123"))
        val hidden = io.theficos.usuals.ui.shopping.deferredItems(saved, listOf("old"))
        assertThat(hidden(item)).isTrue()
        assertThat(hidden(item.copy(createdAt = 124))).isFalse()
        assertThat(io.theficos.usuals.ui.shopping.deferredItems(saved, listOf("new"))(item)).isFalse()
        assertThat(io.theficos.usuals.ui.shopping.deferredItems(null, listOf("old"))(item)).isFalse()
    }
}
