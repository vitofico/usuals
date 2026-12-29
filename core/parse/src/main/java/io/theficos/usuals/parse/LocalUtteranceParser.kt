package io.theficos.usuals.parse

import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.model.Quantity

/**
 * Rules, no network, no model, no tokens.
 *
 * This is the parser that runs on every capture, standing at an open fridge
 * with wet hands, and the reason it exists is that the common shapes of a
 * grocery utterance are boringly regular: an optional verb, an optional
 * quantity, a name, and sometimes a note. "Añade dos litros de leche" does not
 * need a language model, and paying for one would make the fast path slow.
 *
 * What it handles, deliberately and no more:
 *
 * - Leading verbs and politeness: "añade", "apunta", "hay que comprar", "add",
 *   and what closes the sentence: "please", "a la lista".
 * - A leading partitive, which names no amount: "du lait", "un po' di pane".
 * - Quantities with units, written or spoken: "dos litros de", "medio kilo de",
 *   "500 g", "1,5 l", "500g", "half a litre of".
 * - Counts, in digits or words below a thousand, plus "medio", "docena" and
 *   "par", and fractions and multiples: "1/2 kg", "1½ l", "2x milk", "milk x2".
 * - A half behind a unit or a number: "un litro y medio", "two and a half kilos".
 * - Measures it does not convert, kept as a note: "2 lb chicken".
 * - Fixed product names that look like grammar: "bolsa de basura", "7 up".
 * - Several items in one breath, separated by a comma, "y" or "and".
 * - A note after "para", "for", or in parentheses.
 *
 * Capture stays local. Parts we cannot interpret remain available for correction.
 *
 * Two contracts it will not break: it never throws, whatever arrives, and it
 * never emits an item with a blank name. A capture path that crashes on a
 * strange speech-recogniser result loses the thing the person just said.
 */
class LocalUtteranceParser(
    packs: List<InputLanguage>? = null,
) : UtteranceParser {
    /** Built on first use, so starting the app does not wait for the language packs. */
    private val grammar by lazy { InputGrammar(packs ?: InputLanguages.available) }

    override fun parse(utterance: String): List<ParsedItem> = parseCapture(utterance).items

    override fun parseCapture(utterance: String): CaptureParse {
        if (utterance.isBlank()) return CaptureParse(emptyList())
        val remainder = mutableListOf<String>()
        val items = grammar.segments(utterance).mapNotNull { segment ->
            parseSegment(segment).also {
                if (it == null && segment.any(Char::isLetterOrDigit)) remainder += segment.trim()
            }
        }
        return CaptureParse(items, remainder.joinToString(", "))
    }

    internal fun parseIngredientLine(line: String): ParsedItem? = parseSegment(line)

    private fun parseSegment(segment: String): ParsedItem? {
        val notes = mutableListOf<String>()
        var text = takeParentheticals(segment.trim(), notes)
        text = dropClosing(takeTrailingNote(dropClosing(text), notes))

        var words = text.split(WHITESPACE).filter { it.isNotBlank() }
        if (words.isEmpty()) return null

        words = words.drop(leadingNoise(words))
        if (words.isEmpty()) return null

        // A fixed product name stays whole: only what stands around it is read as a quantity.
        if (grammar.phraseIn(words.map(::foldToken))?.first != 0) words = dropPartitive(words)
        val phrase = grammar.phraseIn(words.map(::foldToken))
        val fixedName = phrase?.let { words.drop(it.first) }.orEmpty()
        words = words.dropLast(fixedName.size)

        val fraction = grammar.leadingFraction(words.joinToString(" "))
        if (fraction != null) words = "${fraction.amount} ${fraction.rest}".trim().split(' ')

        var quantity: Quantity? = null
        val folded = if (fraction == null) grammar.ungroup(words.map(::quantityToken)) else words.take(1) + words.drop(1).map(::quantityToken)
        val measure = leadingMeasure(folded).takeIf { it < words.size + fixedName.size } ?: 0
        val leading = if (measure == 0) leadingQuantity(folded) else null
        if (measure > 0 || leading != null) {
            if (measure > 0) notes.add(0, (listOf(fraction?.written ?: words[0]) + words.subList(1, measure)).joinToString(" "))
            quantity = leading?.quantity
            words = words.drop(leading?.consumed ?: measure)
            // "dos litros DE leche": the connector belongs to the quantity
            // phrase, not to the name.
            if (words.isNotEmpty() && foldToken(words.first()) in grammar.connectors) {
                words = words.drop(1)
            } else if (words.isNotEmpty()) {
                words = listOf(stripElision(words.first())) + words.drop(1)
            }
            words = words + fixedName
        } else {
            words = words + fixedName
            val trailing = trailingQuantity(grammar.ungroup(words.drop(phrase?.last?.plus(1) ?: 0).map(::quantityToken)))
            if (trailing != null && words.size > trailing.consumed) {
                quantity = trailing.quantity
                words = words.dropLast(trailing.consumed)
            }
        }

        val name = cleanName(words)
        if (!isUsableName(name)) return null

        return ParsedItem(
            name = name,
            quantity = quantity,
            note = notes.filter { it.isNotBlank() }.joinToString(", ").ifBlank { null },
        )
    }

    /**
     * A quantity and how many tokens of the segment it accounted for. [half] is
     * what "and a half" behind them adds: half a kilo, or six of a dozen.
     */
    private class Taken(val quantity: Quantity, val consumed: Int, val half: Double = 0.0) {
        fun andHalf(tokens: Int) = Taken(quantity.copy(amount = quantity.amount + half), consumed + tokens)
    }

    private fun UnitWord.taken(amount: Double, consumed: Int) = Taken(of(amount), consumed, of(0.5).amount)

    /** "please" and "to the list" at the end of what was said, as long as something else was said too. */
    private fun dropClosing(text: String): String {
        val said = text.split(WHITESPACE).filter { it.isNotBlank() }
        val keys = said.map(::foldSpoken)
        var end = said.size
        while (true) {
            val closing = grammar.closingNoise.firstOrNull { end > it.size && keys.subList(end - it.size, end) == it } ?: break
            end -= closing.size
        }
        return if (end < said.size) said.take(end).joinToString(" ") else text
    }

    /**
     * "du lait", "un po' di pane" and "a few eggs" name the thing and no amount.
     * An elided article is part of a word: "dell'olio".
     */
    private fun dropPartitive(words: List<String>): List<String> {
        val keys = words.map(::foldSpoken)
        for (phrase in grammar.partitives) {
            if (phrase.size > words.size || keys.subList(0, phrase.size - 1) != phrase.dropLast(1)) continue
            val last = phrase.last()
            val key = keys[phrase.size - 1]
            if (last.endsWith('\'') && key.startsWith(last) && key.length > last.length)
                return listOf(words[phrase.size - 1].replace('’', '\'').substringAfter('\'')) + words.drop(phrase.size)
            if (key == last && words.size > phrase.size) return words.drop(phrase.size)
        }
        return words
    }

    /**
     * Number of leading tokens that are verb or politeness noise. Stops at the
     * first token that could be part of a name, so "compra el pan" loses two
     * tokens and "un pan" loses none: "un" is a count, not an article.
     */
    private fun leadingNoise(words: List<String>): Int {
        var i = 0
        while (i < words.size) {
            val word = words[i]
            val token = foldToken(word)
            if (token !in grammar.noise) break
            // French thé and Spanish/Italian té or tè collide with English and French noise.
            if (token == "the" && !java.text.Normalizer.normalize(word, java.text.Normalizer.Form.NFC).contains("the", ignoreCase = true)) break
            if (token == "te" && words.getOrNull(i + 1)?.let(::foldToken) != "plait") break
            i++
        }
        return i
    }

    /**
     * Leading tokens that hold an amount in a measure the app does not convert,
     * such as "2 lb", "8oz" or "half a pound"; 0 for none.
     */
    private fun leadingMeasure(folded: List<String>): Int {
        if (folded.isEmpty()) return 0
        GLUED_QUANTITY.matchEntire(folded.first())?.let { return if (it.groupValues[2] in grammar.measures) 1 else 0 }
        val amount = grammar.amountAt(folded) ?: return 0
        val start = amount.used + if (folded.getOrNull(amount.used) in grammar.articles) 1 else 0
        val length = grammar.measureLength(folded.drop(start))
        return if (length == 0) 0 else start + length
    }

    /** "2x", "x2", "2 x" or "x 2", as a count and the tokens it took. */
    private fun timesCount(first: String, second: String?): Taken? {
        val glued = TIMES_COUNT.matchEntire(first)
        val digits = when {
            glued != null -> glued.groupValues[1] + glued.groupValues[2]
            first in TIMES && second != null -> second
            second in TIMES -> first
            else -> return null
        }
        val count = digits.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Taken(Quantity.pieces(count), if (glued != null) 1 else 2)
    }

    /**
     * Reads a quantity off the front of the segment.
     *
     * The shapes, in the order they are tried: a number glued to its unit
     * ("500g"), a number followed by a unit or a multiplier ("dos litros", "una
     * docena"), a bare number ("tres manzanas"), and a bare unit standing in
     * for one of it ("pack de cervezas"). A bare unit only counts when a
     * connector or a half follows, otherwise an item called "bolsas" would parse as a
     * quantity with nothing left to buy.
     */
    private fun leadingQuantity(folded: List<String>): Taken? {
        val read = leadingAmount(folded) ?: return null
        val more = if (read.half > 0) grammar.unitHalf(folded, read.consumed) else 0
        return if (more > 0) read.andHalf(more) else read
    }

    private fun leadingAmount(folded: List<String>): Taken? {
        if (folded.isEmpty()) return null

        gluedQuantity(folded.first())?.let { return it }
        timesCount(folded.first(), folded.getOrNull(1))?.let { return it }

        val read = grammar.amountAt(folded)
        val amount = read?.value
        var cursor = read?.used ?: 0
        // "2 % milk" names the milk, not two of it.
        if (amount != null && folded.getOrNull(cursor)?.startsWith('%') == true) return null
        if (amount == null && folded.first() !in grammar.multipliers && folded.first() !in grammar.units) return null

        // "half a litre": English slips an article between the number and the
        // unit, and Spanish does not.
        if (amount != null &&
            cursor < folded.size &&
            folded[cursor] in grammar.articles &&
            cursor + 1 < folded.size &&
            (folded[cursor + 1] in grammar.units || folded[cursor + 1] in grammar.multipliers)
        ) {
            cursor++
        }

        if (cursor < folded.size) {
            val multiplier = grammar.multipliers[folded[cursor]]
            if (multiplier != null) {
                return Taken(Quantity((amount ?: 1.0) * multiplier, MeasureUnit.PIECE), cursor + 1, multiplier / 2)
            }
            val followed = folded.getOrNull(cursor + 1) in grammar.connectors || grammar.unitHalf(folded, cursor + 1) > 0
            // Italian “chili di” is a mass. English “chili peppers” is a product.
            if (folded[cursor] == "chili" && !followed) {
                return amount?.let { Taken(Quantity(it, MeasureUnit.PIECE), cursor) }
            }
            val unit = grammar.units[folded[cursor]]
            if (unit != null) {
                if (amount == null && !followed) return null
                return unit.taken(amount ?: 1.0, cursor + 1)
            }
        }

        return if (amount == null) null else Taken(Quantity(amount, MeasureUnit.PIECE), cursor)
    }

    /**
     * Reads a quantity off the end instead, for the shapes people type rather
     * than speak: "leche x2", "leche 2 x", "coca cola 2l", "leche 2 l". Only consulted when
     * nothing was found at the front, and only when a name would survive it.
     */
    private fun trailingQuantity(folded: List<String>): Taken? {
        if (folded.isEmpty()) return null
        val last = folded.last()

        timesCount(last, null)?.let { return it }
        if (folded.size >= 2) timesCount(folded[folded.size - 2], last)?.let { if (it.consumed == 2) return it }

        gluedQuantity(last)?.let { return it }

        // "leche un litro y medio": read what stands before the half, then add it.
        (2..3).firstOrNull { it < folded.size && grammar.unitHalf(folded, folded.size - it) == it }?.let { more ->
            return trailingQuantity(folded.dropLast(more))?.takeIf { it.half > 0 }?.andHalf(more)
        }

        val unit = grammar.units[last] ?: return null
        val at = folded.size - 1
        for (start in maxOf(0, at - LONGEST_AMOUNT) until at) {
            val read = grammar.amountAt(folded, start) ?: continue
            if (read.used == at - start) return unit.taken(read.value, read.used + 1)
        }
        return null
    }

    /** "500g", "1,5l", "750ml": a number with its unit written against it. */
    private fun gluedQuantity(token: String): Taken? {
        val match = GLUED_QUANTITY.matchEntire(token) ?: return null
        val amount = parseDecimal(match.groupValues[1])?.takeIf { it > 0 } ?: return null
        val unit = grammar.units[match.groupValues[2]] ?: return null
        return unit.taken(amount, 1)
    }

    private fun takeParentheticals(text: String, notes: MutableList<String>): String {
        val main = StringBuilder()
        val note = StringBuilder()
        var depth = 0
        for (ch in text) when {
            ch == '(' -> { if (depth++ > 0) note.append(ch) }
            ch == ')' && depth > 0 -> { if (--depth == 0) { notes += note.toString().trim(); note.clear(); main.append(' ') } else note.append(ch) }
            depth > 0 -> note.append(ch)
            else -> main.append(ch)
        }
        if (note.isNotEmpty()) notes += note.toString().trim()
        return main.toString().trim()
    }

    /**
     * Splits a trailing "para ..." or "for ..." off as a note, keeping the
     * marker word: "leche para el café" is an item called leche with the note
     * "para el café", because the note is read back as a sentence.
     */
    private fun takeTrailingNote(text: String, notes: MutableList<String>): String {
        for (marker in grammar.noteMarkers) {
            val index = text.indexOf(marker, ignoreCase = true)
            if (index <= 0) continue
            val head = text.substring(0, index).trim()
            if (head.isBlank()) continue
            notes += text.substring(index).trim()
            return head
        }
        return text
    }

    private fun cleanName(words: List<String>): String =
        words.joinToString(" ").trim().trim { it in EDGE_PUNCTUATION }.trim()

    /**
     * A name has to be something a person could buy. A segment that reduces to
     * punctuation, a stray digit, or nothing but connectors and conjunctions is
     * a hesitation rather than an item, and it gets dropped instead of landing
     * on the list as a row called "de".
     */
    private fun isUsableName(name: String): Boolean {
        if (name.isBlank()) return false
        if (name.none { it.isLetter() }) return false
        return name.split(WHITESPACE).any { foldToken(it) !in grammar.nonNames }
    }
}

internal fun stripElision(word: String): String =
    if (word.length > 2 && word[0].equals('d', ignoreCase = true) && word[1] in "'’" && word[2].isLetter()) word.drop(2) else word

/** "two hundred and fifty five" and a half word. */
private const val LONGEST_AMOUNT = 6
private val TIMES = setOf("x", "×")
private val TIMES_COUNT = Regex("[x×](\\d+)|(\\d+)[x×]")
private const val EDGE_PUNCTUATION = ".,;:!?¡¿\"'`()[]{}*·•_/\\|-"
