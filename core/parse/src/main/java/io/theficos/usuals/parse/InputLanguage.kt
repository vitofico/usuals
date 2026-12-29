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

    /** Words after which a name only says more about the product before them: "yogur de fresa", "tuna in oil". */
    val productJoiners: List<String> get() = words("connectors") + words("product-joiners")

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

/** An amount and how many tokens it took. */
internal class ReadAmount(val value: Double, val used: Int)

internal class InputGrammar(private val packs: List<InputLanguage>) {
    private fun words(key: String) = packs.flatMap { it.words(key) }.toSet()
    private fun spokenPhrases(key: String) = words(key).map { it.split(' ').map(::foldSpoken) }.sortedByDescending { it.size }
    private fun pairs(key: String) = packs.flatMap { it.pairs(key).entries }.associate { it.toPair() }
    val noise = words("noise")
    val connectors = words("connectors")
    val articles = words("articles")
    val conjunctions = words("conjunctions")
    /** Spoken around an item without naming it: "to the list" behind it, "un po' di" before it. */
    val closingNoise = spokenPhrases("closing-noise")
    val partitives = spokenPhrases("partitives")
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

    private fun isUnit(token: String?): Boolean = token != null && (token in units || token in multipliers ||
        GLUED_QUANTITY.matchEntire(token)?.let { it.groupValues[2] in units } == true)

    private fun combine(a: Double, b: Double): Double? = when {
        b == 100.0 && a >= 1 && a < 10 -> a * 100
        b >= 1 && (a % 100 >= 20 && a % 10 == 0.0 && b < 10 || a >= 100 && a % 100 == 0.0 && b < 100) -> a + b
        else -> null
    }

    private fun spelledNumber(token: String): Double? = numbers[token] ?: token.takeIf { '-' in it }
        ?.split('-')?.map { numbers[it] }?.reduce { a, b -> if (a == null || b == null) null else combine(a, b) }

    /** How many tokens "and a half" takes at [at]; 0 when it is not there. */
    private fun half(folded: List<String>, at: Int): Int = when {
        folded.getOrNull(at) !in conjunctions -> 0
        numbers[folded.getOrNull(at + 1)] == 0.5 -> 2
        folded.getOrNull(at + 1) in articles && numbers[folded.getOrNull(at + 2)] == 0.5 -> 3
        else -> 0
    }

    /** The same behind a unit, unless the half opens the next amount, as in "a litre and half a kilo". */
    fun unitHalf(folded: List<String>, at: Int): Int {
        val used = half(folded, at)
        val next = folded.getOrNull(at + used)
        return if (isUnit(next) || next in articles && isUnit(folded.getOrNull(at + used + 1))) 0 else used
    }

    /**
     * The amount in words or digits that starts at [at]. Spelled numbers combine
     * ("twenty one", "two hundred", "treinta y cinco") and a whole number can end
     * in a half ("two and a half litres"). An amount is above zero, because "zero
     * sugar coke" is a name and nobody asks for none of a thing.
     */
    fun amountAt(folded: List<String>, at: Int = 0): ReadAmount? {
        val first = folded.getOrNull(at) ?: return null
        val word = spelledNumber(first)
        var amount = (word ?: parseDecimal(first))?.takeIf { it > 0 } ?: return null
        var used = 1
        while (word != null) {
            val joined = if (folded.getOrNull(at + used) in conjunctions) 1 else 0
            val next = numbers[folded.getOrNull(at + used + joined)] ?: break
            amount = (if (joined == 1 && next >= 100) null else combine(amount, next)) ?: break
            used += 1 + joined
        }
        val extra = if (amount % 1 == 0.0) half(folded, at + used) else 0
        if (extra == 0 || folded.getOrNull(at + used + extra) in articles) return ReadAmount(amount, used)
        return ReadAmount(amount + 0.5, used + extra)
    }

    /** Whether the conjunction at [at] stands inside one amount, so that it does not separate two items. */
    private fun insideAmount(folded: List<String>, at: Int): Boolean {
        val last = folded[at - 1]
        fun opening() = folded.subList(0, at).all { it in numbers || isUnit(it) || it in articles || it in noise || amountAt(listOf(it)) != null }
        if (amountAt(listOf(last)) != null) return amountAt(folded, at - 1)!!.used > 1 && opening()
        val used = unitHalf(folded, at)
        if (used == 0 || !isUnit(last)) return false
        // Behind a name, only a half that ends the segment belongs to it: "milk 2 l and half bread" is two items.
        val ends = at + used == folded.size || folded[at + used] in conjunctions
        return ends && (last.first().isDigit() || at >= 2 && amountAt(listOf(folded[at - 2])) != null) || opening()
    }

    private fun joinsAmount(text: String, start: Int, join: IntRange): Boolean {
        fun tokens(part: String) = part.split(WHITESPACE).filter(String::isNotEmpty).map(::quantityToken)
        val before = tokens(text.substring(start, join.first)).ifEmpty { return false }
        val after = tokens(text.substring(join.last + 1).takeWhile { it !in ",;\r\n" })
        return insideAmount(before + foldToken(text.substring(join).trim()) + after, before.size)
    }

    /**
     * "1.000 g" and "1,000 g" are a thousand grams. Kilograms and litres keep the
     * decimal reading, because 1.250 kg is how a scale prints a kilo and a quarter.
     * Only for words as they were typed: a computed 1.125 is not 1125.
     */
    fun ungroup(folded: List<String>): List<String> = folded.mapIndexed { index, word ->
        val (whole, thousands, glued) = GROUPED.matchEntire(word)?.destructured ?: return@mapIndexed word
        val unit = units[glued.ifEmpty { folded.getOrNull(index + 1) }]?.unit
        if (unit == MeasureUnit.KILOGRAM || unit == MeasureUnit.LITRE) word else whole + thousands + glued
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
            val parts = match.groupValues[2].toInt()
            val divisor = match.groupValues[3].toInt()
            // Only less than a whole is an amount: "24/7" is part of a name.
            if (parts == 0 || parts >= divisor) return null
            parts.toDouble() / divisor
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
                val join = if (!inNote && ch.isWhitespace()) conjunction.matchAt(text, index)
                    ?.takeUnless { insidePhrase(text, start, it.range) || joinsAmount(text, start, it.range) } else null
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

internal val WHITESPACE = Regex("\\s+")
internal val GLUED_QUANTITY = Regex("(\\d+(?:[.,]\\d+)?)([a-zñ]+)")
private val DECIMAL = Regex("\\d+(?:[.,]\\d+)?")
private val GROUPED = Regex("([1-9]\\d{0,2})[.,](\\d{3})([a-zñ]*)")

/** Digits with either separator, since a phone keyboard and a dictation disagree. */
internal fun parseDecimal(token: String): Double? =
    if (DECIMAL.matches(token)) token.replace(',', '.').toDoubleOrNull() else null

internal fun quantityToken(raw: String): String =
    foldToken(if (raw.startsWith('.') && raw.getOrNull(1)?.isDigit() == true) "0$raw" else raw)

/** [foldToken] with one kind of apostrophe, kept where a word is elided: "dell'". */
internal fun foldSpoken(raw: String): String {
    val straight = raw.replace('’', '\'')
    return foldToken(straight) + if (straight.length > 1 && straight.endsWith('\'')) "'" else ""
}

private val PHRASE_BREAK = Regex("[\\s,;]+")
// At most three digits on either side: longer ones are codes, and a tiny value would print as 1.0E-5.
private val SLASHED_FRACTION = Regex("^(?:(\\d{1,6})\\s+)?(\\d{1,3})/(\\d{1,3})(?=\\s|$|[a-zA-Z])")
private val VULGAR_FRACTION = Regex("^(\\d{0,6})\\s*([½¼¾⅓⅔⅛⅜⅝⅞])")
private val VULGAR_VALUES = mapOf("½" to 0.5, "¼" to 0.25, "¾" to 0.75, "⅓" to 1.0 / 3, "⅔" to 2.0 / 3,
    "⅛" to 0.125, "⅜" to 0.375, "⅝" to 0.625, "⅞" to 0.875)
