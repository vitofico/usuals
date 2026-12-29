package io.theficos.usuals.parse

/** One ingredient line is one item. Commas describe preparation, never another item. */
class IngredientLineParser(
    private val parser: LocalUtteranceParser = LocalUtteranceParser(),
    packs: List<InputLanguage> = InputLanguages.available,
) {
    private val grammar = InputGrammar(packs)

    fun parse(line: String): ParsedItem? {
        val notes = mutableListOf<String>()
        val main = StringBuilder()
        val parenthesis = StringBuilder()
        var depth = 0
        val raw = line.trim().trimStart('*', '•', '-', ' ')
        for ((index, ch) in raw.withIndex()) {
            when {
                ch == '(' -> { if (depth > 0) parenthesis.append(ch); depth++ }
                ch == ')' && depth > 0 -> {
                    depth--
                    if (depth == 0) { notes += parenthesis.toString().trim().trimStart(',', ' '); parenthesis.clear(); main.append(' ') }
                    else parenthesis.append(ch)
                }
                depth > 0 -> parenthesis.append(ch)
                (ch == ',' || ch == ';') && !(raw.getOrNull(index - 1)?.isDigit() == true && raw.getOrNull(index + 1)?.isDigit() == true) -> {
                    notes += raw.substring(index + 1).trim()
                    break
                }
                else -> main.append(ch)
            }
        }
        if (parenthesis.isNotEmpty()) notes += parenthesis.toString()
        var text = main.toString().replace(Regex("\\s+"), " ").trim()
        var measure: String? = null
        // Only a measure needs the fraction worked out here. The line itself goes on as the author wrote it.
        val words = (grammar.leadingFraction(text)?.let { "${it.amount} ${it.rest}" } ?: text).split(' ')
        val amount = words.firstOrNull().orEmpty()
        val hasAmount = foldToken(amount) in grammar.numbers || Regex("^[0-9]+(?:[.,][0-9]+)?$").matches(amount)
        // The last word is left out of the search, because the ingredient still needs a name.
        val count = if (hasAmount) grammar.measureLength(words.drop(1).dropLast(1).map(::foldToken)) else 0
        if (count > 0) {
            measure = words.take(count + 1).joinToString(" ")
            text = words.drop(count + 1).joinToString(" ").trimStart('/', ' ')
            if (foldToken(text.substringBefore(' ')) in grammar.connectors) text = text.substringAfter(' ', "")
            else text = stripElision(text)
        }
        var parsed = parser.parseIngredientLine(text) ?: return null
        // A metric equivalent explicitly printed by the author can be used without conversion.
        if (measure != null && parsed.quantity == null) {
            val metric = notes.firstOrNull { Regex("^[0-9]+(?:[.,][0-9]+)?\\s*(g|kg|ml|l)$", RegexOption.IGNORE_CASE).matches(it) }
            if (metric != null) parsed = parser.parseIngredientLine("$metric ${parsed.name}") ?: parsed
        }
        return parsed.copy(note = (listOfNotNull(measure, parsed.note) + notes).filter { it.isNotBlank() }.joinToString(", ").ifBlank { null })
    }
}
