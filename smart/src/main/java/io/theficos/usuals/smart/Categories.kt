package io.theficos.usuals.smart

import io.theficos.usuals.parse.InputLanguage
import io.theficos.usuals.parse.InputLanguages
import io.theficos.usuals.parse.Normalizer

enum class Category {
    PRODUCE, DAIRY, BAKERY, MEAT, FISH, FROZEN, PANTRY, DRINKS, SNACKS, HOUSEHOLD, PERSONAL_CARE, OTHER,
}

/** The bundled packs unless a caller names others, read on first use: normalizing every seed is too slow for app start. */
class CategoryClassifier(packs: List<InputLanguage>? = null) {
    private data class Seed(val key: String, val category: Category)
    private val seeds by lazy { (packs ?: InputLanguages.available).flatMap { pack ->
        pack.categorySeeds.flatMap { (code, words) ->
            val category = Category.entries.firstOrNull { it.name == code } ?: return@flatMap emptyList()
            words.map { Seed(Normalizer.normalize(it), category) }
        }
    }.distinct().filter { it.key.isNotBlank() }.sortedWith(
        compareByDescending<Seed> { it.key.split(' ').size }.thenByDescending { it.key.length }
            .thenBy { it.category.ordinal },
    ) }

    /** Each phrase's place in [seeds]. A phrase two categories share keeps the first. */
    private val ranks by lazy { HashMap<String, Int>().apply { seeds.forEachIndexed { rank, seed -> putIfAbsent(seed.key, rank) } } }
    private val longest by lazy { seeds.firstOrNull()?.key?.split(' ')?.size ?: 0 }

    private val produceNames by lazy { seeds.filter { it.category == Category.PRODUCE }.map { it.key }.toSet() }

    /**
     * True when the whole name is a produce seed word. [classify] matches a seed
     * anywhere in a name, so "salsa de tomate" can file under Produce; a fact
     * about the food itself has to hold for the name as a whole.
     */
    fun isProduceName(name: String): Boolean = Normalizer.normalize(name) in produceNames

    fun classify(name: String, override: String? = null): Category {
        Category.entries.firstOrNull { it.name == override }?.let { return it }
        // A name has a handful of phrases and the packs hundreds of seeds, so look its phrases up instead of trying each seed.
        val words = Normalizer.normalize(name).split(' ')
        val best = words.indices.mapNotNull { from ->
            (from + 1..minOf(words.size, from + longest)).mapNotNull { to -> ranks[words.subList(from, to).joinToString(" ")] }.minOrNull()
        }.minOrNull()
        return best?.let { seeds[it].category } ?: Category.OTHER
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
