package io.theficos.usuals.parse

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.math.BigDecimal

class CaptureParityTest {
    @Test fun shared_browser_android_capture_contract() {
        val parser = LocalUtteranceParser()
        requireNotNull(javaClass.getResourceAsStream("/capture-parity.tsv")).bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
                val (input, expected) = line.split('\t', limit = 2)
                val actual = parser.parse(input).joinToString("|") { row -> listOf(row.name,
                    row.quantity?.amount?.let { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }.orEmpty(),
                    row.quantity?.unit?.name.orEmpty(), row.note.orEmpty(), Normalizer.normalize(row.name)).joinToString("~") }
                assertWithMessage(input).that(actual).isEqualTo(expected)
            }
        }
    }
}
