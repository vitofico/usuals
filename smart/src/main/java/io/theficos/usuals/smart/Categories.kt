package io.theficos.usuals.smart

import io.theficos.usuals.parse.InputLanguage
import io.theficos.usuals.parse.InputLanguages
import io.theficos.usuals.parse.Normalizer

enum class Category {
    PRODUCE, DAIRY, BAKERY, MEAT, FISH, FROZEN, PANTRY, DRINKS, SNACKS, HOUSEHOLD, PERSONAL_CARE, OTHER,
}

/** The bundled packs unless a caller names others, read on first use: normalizing every seed is too slow for app start. */
class CategoryClassifier(packs: List<InputLanguage>? = null) {
    private val languages by lazy { packs ?: InputLanguages.available }

    /** A phrase two categories share keeps the earlier one. */
    private val seeds: Map<String, Category> by lazy {
        val phrases = languages.map { it.categorySeeds }
        HashMap<String, Category>().apply {
            for (category in Category.entries) for (words in phrases) for (word in words[category.name].orEmpty()) {
                Normalizer.normalize(word).takeIf { it.isNotBlank() }?.let { putIfAbsent(it, category) }
            }
        }
    }
    private val longest by lazy { seeds.keys.maxOfOrNull { it.split(' ').size } ?: 0 }
    private val joiners by lazy { languages.flatMap { it.productJoiners }.map(Normalizer::normalize).toSet() }

    private val produceNames by lazy { languages.flatMap { it.categorySeeds[Category.PRODUCE.name].orEmpty() }.map(Normalizer::normalize).toSet() }

    /**
     * True when the whole name is a produce seed word. [classify] matches a seed
     * anywhere in a name, so "salsa de tomate" can file under Produce; a fact
     * about the food itself has to hold for the name as a whole.
     */
    fun isProduceName(name: String): Boolean = Normalizer.normalize(name) in produceNames

    /**
     * The longest phrase decides, so "frozen peas" is Frozen even though "peas" is Produce. Among equals the one that
     * names the product does: the last, as in "strawberry jam", unless a joiner makes the rest a detail, as in "yogur de fresa".
     */
    fun classify(name: String, override: String? = null): Category {
        Category.entries.firstOrNull { it.name == override }?.let { return it }
        // A name has a handful of phrases and the packs hundreds of seeds, so look its phrases up instead of trying each seed.
        val words = Normalizer.normalize(name).split(' ')
        for (size in minOf(words.size, longest) downTo 1) {
            val found = (0..words.size - size).mapNotNull { from ->
                seeds[words.subList(from, from + size).joinToString(" ")]?.let { from to it }
            }
            if (found.isEmpty()) continue
            val end = if (found.size == 1) words.size else detailStart(name, found.first().first + size)
            return found.last { (from, _) -> from < end }.second
        }
        return Category.OTHER
    }

    /** The first normalized word, from [after] on, that a joiner in [name] turns into a detail. Joiners may be filler, so [name] is read raw. The first word joins nothing: "a tomato soup". */
    private fun detailStart(name: String, after: Int): Int {
        val spoken = name.split(SEPARATORS).filter { it.isNotEmpty() }
        return spoken.indices.drop(1).filter { Normalizer.normalize(spoken[it]) in joiners }
            .map { Normalizer.normalize(spoken.take(it).joinToString(" ")).split(' ').size }
            .firstOrNull { it >= after } ?: Int.MAX_VALUE
    }

    private companion object {
        val SEPARATORS = Regex("[^\\p{L}\\p{M}\\p{Nd}]+")
    }
}

/** A temporary index of choices explicitly saved on this device. Shared defaults and seeds are never votes. */
class CategoryCorrections {
    private val choices = linkedMapOf<String, Category>()
    private var scope: String? = null

    @Synchronized fun record(list: String, key: String, category: Category?) {
        if (scope != list) {
            scope = list
            choices.clear()
        }
        choices.remove(key)
        if (category != null) choices[key] = category
        if (choices.size > 200) choices.remove(choices.keys.first())
    }

    /** Snapshot once per list presentation. Remote changes can invalidate a vote, never create one. */
    @Synchronized fun hints(list: String, current: Map<String, String?>): CategoryHints {
        val records = if (scope != list) emptyMap() else choices.filter { (key, category) -> current[key] == category.name }
        return CategoryHints(records)
    }
}

class CategoryHints internal constructor(private val records: Map<String, Category>) {
    private val byToken = records.entries.flatMap { (key, category) ->
        tokens(key).map { token -> token to category }
    }.groupBy({ it.first }, { it.second })

    fun suggest(key: String): Category? {
        if (key in records) return null
        val votes = tokens(key).mapNotNull { byToken[it] }
        if (votes.none { it.size >= 3 }) return null
        return votes.flatten().distinct().singleOrNull()?.takeUnless { it == Category.OTHER }
    }

    private fun tokens(key: String) = key.split(' ').filter { it.length >= 4 && it.all(Char::isLetter) }.distinct()
}
