package io.theficos.usuals.ui.history

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReceiptPhotoBoundsTest {
    @Test fun `pan reaches every edge and is clamped after rotation and reset`() {
        val portrait = IntSize(400, 800)
        val rightBottom = boundedReceiptOffset(1200, 2400, portrait, 8f, Offset(100_000f, 100_000f))
        val leftTop = boundedReceiptOffset(1200, 2400, portrait, 8f, Offset(-100_000f, -100_000f))
        assertThat(rightBottom).isEqualTo(Offset(1400f, 2800f))
        assertThat(leftTop).isEqualTo(-rightBottom)
        assertThat(boundedReceiptOffset(1200, 2400, IntSize(800, 400), 8f, rightBottom)).isEqualTo(Offset(400f, 1400f))
        assertThat(boundedReceiptOffset(1200, 2400, portrait, 1f, rightBottom)).isEqualTo(Offset.Zero)
        assertThat(boundedReceiptOffset(1200, 2400, IntSize.Zero, 8f, rightBottom)).isEqualTo(Offset.Zero)
    }
}
