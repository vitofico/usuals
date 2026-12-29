package io.theficos.usuals.parse

import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.model.Quantity
import java.io.Reader
import java.util.Locale
import java.util.Properties

/** One data file supplies an input language, independent of the UI locale. */
class InputLanguage private constructor(private val data: Properties) {
    internal fun words(key: String): List<String> = data.getProperty(key, "")
        .split(',').map(String::trim).filter(String::isNotEmpty)
    internal fun pairs(key: String): Map<String, String> = words(key).associate {
        val (word, value) = it.split(':', limit = 2)
        word to value
    }
    val pantryStaples: List<String> get() = words("pantry-staples")
    val ingredientHeadings: List<String> get() = words("ingredient-headings")
    val ignoredRecipeHeadings: List<String> get() = words("ignored-recipe-headings")

    val categorySeeds: Map<String, List<String>>
        get() = data.stringPropertyNames().filter { it.startsWith("category.") }.sorted()
            .associate { it.removePrefix("category.") to words(it) }

    internal val pluralRules: List<Pair<Regex, String>> = data.getProperty("plural-rules", "")
        .split(';').filter(String::isNotBlank).map {
            val (pattern, replacement) = it.split("=>", limit = 2)
            Regex(pattern) to replacement
        }

    companion object {
        fun read(reader: Reader): InputLanguage = InputLanguage(Properties().apply { load(reader) })
    }
}

object InputLanguages {
    // Probe standard language codes so a new resource file needs no registry edit.
    val available: List<InputLanguage> by lazy {
        Locale.getISOLanguages().sorted().mapNotNull { code ->
            InputLanguage::class.java.getResourceAsStream("/input-language/$code.properties")
                ?.bufferedReader(Charsets.UTF_8)?.use { InputLanguage.read(it) }
        }.also { require(it.isNotEmpty()) { "No input language packs found" } }
    }
}

/** A word for [factor] times a stored unit: an etto is 100 g, a centilitre 10 ml. */
internal data class UnitWord(val unit: MeasureUnit, val factor: Double) {
    // Rounded so that 0.55 dl reads 55 ml and not 55.00000000000001.
    fun of(amount: Double) = Quantity(if (factor == 1.0) amount else Math.round(amount * factor * 1000) / 1000.0, unit)
}

/** A fraction at the start of a line: the way it was [written], its value, and the text after it. */
internal class LeadingFraction(val written: String, val amount: Double, val rest: String)

internal class InputGrammar(private val packs: List<InputLanguage>) {
    private fun words(key: String) = packs.flatMap { it.words(key) }.toSet()
    private fun pairs(key: String) = packs.flatMap { it.pairs(key).entries }.associate { it.toPair() }
    val noise = words("noise")
    val connectors = words("connectors")
    val articles = words("articles")
    val conjunctions = words("conjunctions")
    val nonNames = connectors + articles + conjunctions + words("non-names")
    val noteMarkers = words("note-markers").map { " $it " }
    val numbers = pairs("numbers").mapValues { it.value.toDouble() }
    val multipliers = pairs("multipliers").mapValues { it.value.toDouble() }
    val units = pairs("units").mapValues { (_, value) ->
        UnitWord(MeasureUnit.valueOf(value.substringBefore(':')), value.substringAfter(':', "1").toDouble())
    }
    val measures = words("recipe-measures").map(::foldToken).toSet()
    private val measureWords = measures.maxOfOrNull { it.split(' ').size } ?: 0
    private val phrases = words("phrases").map { it.split(' ').map(::foldToken) }.sortedByDescending { it.size }
    val filler = words("filler")
    val pluralExceptions = words("plural-exceptions")
    val pluralRules = packs.flatMap { it.pluralRules }
    private val conjunction = Regex("\\s+(?:" + conjunctions.sorted().joinToString("|", transform = Regex::escape) + ")\\s+", RegexOption.IGNORE_CASE)

    /** How many of the leading tokens name a measure this app does not convert, such as "lb"; 0 for none. */
    fun measureLength(folded: List<String>): Int = (minOf(measureWords, folded.size) downTo 1)
        .firstOrNull { folded.take(it).joinToString(" ") in measures } ?: 0

    /** Where a fixed product name such as "bolsa de basura" stands, so that its words are not read as grammar. */
    fun phraseIn(folded: List<String>): IntRange? = folded.indices.firstNotNullOfOrNull { start ->
        phrases.firstOrNull { it == folded.subList(start, minOf(start + it.size, folded.size)) }?.let { start until start + it.size }
    }

    /** Reads "1/2", "1 1/2", "½" and "1½" off the front. Letters glued to it must be a unit or a measure. */
    fun leadingFraction(raw: String): LeadingFraction? {
        val vulgar = VULGAR_FRACTION.find(raw)
        val slashed = if (vulgar == null) SLASHED_FRACTION.find(raw) ?: return null else null
        val match = vulgar ?: slashed!!
        val rest = raw.substring(match.range.last + 1)
        val part = if (vulgar != null) VULGAR_VALUES.getValue(vulgar.groupValues[2]) else {
            val glued = rest.takeWhile { it.isLetter() }
            if (glued.isNotEmpty() && foldToken(glued).let { it !in units && it !in measures }) return null
            val divisor = match.groupValues[3].toDouble()
            if (divisor == 0.0) return null
            match.groupValues[2].toDouble() / divisor
        }
        return LeadingFraction(match.value, (match.groupValues[1].toDoubleOrNull() ?: 0.0) + part, rest.trimStart())
    }

    /** Whether the conjunction at [join] belongs to a fixed product name, as in "mac and cheese". */
    private fun insidePhrase(text: String, start: Int, join: IntRange): Boolean {
        val longest = phrases.firstOrNull()?.size ?: return false
        val before = text.substring(start, join.first).split(PHRASE_BREAK).filter(String::isNotEmpty).takeLast(longest)
        val after = text.substring(join.last + 1).splitToSequence(PHRASE_BREAK).filter(String::isNotEmpty).take(longest)
        val tokens = (before + text.substring(join).trim() + after).map(::foldToken)
        return phrases.any { phrase ->
            (maxOf(0, before.size - phrase.size + 1)..before.size).any { at -> phrase == tokens.subList(at, minOf(at + phrase.size, tokens.size)) }
        }
    }

    /** Incomplete parentheses keep their remaining text together for review. */
    fun segments(text: String): List<String> {
        val result = mutableListOf<String>()
        var depth = 0
        var inNote = false
        var start = 0
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            if (ch == '(') depth++
            if (ch == ')' && depth > 0) depth--
            if (depth == 0) {
                val decimal = ch == ',' && text.getOrNull(index - 1)?.isDigit() == true && text.getOrNull(index + 1)?.isDigit() == true
                if (noteMarkers.any { text.regionMatches(index, it, 0, it.length, ignoreCase = true) }) inNote = true
                val join = if (!inNote && ch.isWhitespace()) conjunction.matchAt(text, index)?.takeUnless { insidePhrase(text, start, it.range) } else null
                if (ch == ';' || ch == ',' && !decimal || ch == '\n' || ch == '\r' || join != null) {
                    result += text.substring(start, index)
                    index = join?.range?.last?.plus(1) ?: (index + 1)
                    start = index
                    inNote = false
                    continue
                }
            }
            index++
        }
        result += text.substring(start)
        return result
    }
}

private val PHRASE_BREAK = Regex("[\\s,;]+")
// At most three digits on either side: longer ones are codes, and a tiny value would print as 1.0E-5.
private val SLASHED_FRACTION = Regex("^(?:(\\d{1,6})\\s+)?(\\d{1,3})/(\\d{1,3})(?=\\s|$|[a-zA-Z])")
private val VULGAR_FRACTION = Regex("^(\\d{0,6})\\s*([½¼¾⅓⅔⅛⅜⅝⅞])")
private val VULGAR_VALUES = mapOf("½" to 0.5, "¼" to 0.25, "¾" to 0.75, "⅓" to 1.0 / 3, "⅔" to 2.0 / 3,
    "⅛" to 0.125, "⅜" to 0.375, "⅝" to 0.625, "⅞" to 0.875)
