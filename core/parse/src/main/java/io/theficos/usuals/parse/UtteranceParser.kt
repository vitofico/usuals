package io.theficos.usuals.parse

import io.theficos.usuals.model.Quantity

/**
 * One item pulled out of something a person said or typed.
 *
 * [name] is display text, kept in the person's own words and casing, accents
 * and all. The cache key is derived from it later through [Normalizer], never
 * stored here.
 */
data class ParsedItem(
    val name: String,
    val quantity: Quantity? = null,
    val note: String? = null,
)

/** Only rejected segments survive a successful multi-item save. */
data class CaptureParse(val items: List<ParsedItem>, val remainder: String = "")

interface UtteranceParser {
    fun parseCapture(utterance: String): CaptureParse = CaptureParse(parse(utterance))
    fun parse(utterance: String): List<ParsedItem>
}
