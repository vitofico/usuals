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
}
