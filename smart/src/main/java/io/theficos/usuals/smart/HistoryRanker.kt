package io.theficos.usuals.smart

import io.theficos.usuals.model.*
import io.theficos.usuals.parse.ItemIdentity
import io.theficos.usuals.parse.Normalizer

data class ItemMemory(val key: String, val name: String, val purchaseCount: Int, val lastBoughtAt: Long)

class HistoryRanker {
    fun memories(history: HistorySnapshot): List<ItemMemory> {
        val aliases = history.aliases.associate { it.fromKey to it.toKey }
        return history.purchases.groupBy { ItemIdentity.purchaseKey(it, aliases) }.map { (key, purchases) ->
            val latest = purchases.sortedWith(compareByDescending<Purchase> { it.boughtAt }.thenBy { it.id.value }).first()
            ItemMemory(key, latest.name, purchases.size, latest.boughtAt)
        }.sortedBy { it.key }
    }

    fun autocomplete(query: String, history: HistorySnapshot, excluded: Set<String> = emptySet(), limit: Int = 5): List<ItemMemory> {
        val aliases = history.aliases.associate { it.fromKey to it.toKey }
        val muted = ItemIdentity.preferences(history.preferences, aliases).filterValues { it.muted }.keys
        return autocomplete(query, memories(history), excluded + muted, limit)
    }

    /** Takes [memories] already grouped, so a caller can reuse one grouping of history across keystrokes. */
    fun autocomplete(query: String, memories: List<ItemMemory>, excluded: Set<String> = emptySet(), limit: Int = 5): List<ItemMemory> {
        val typed = Normalizer.normalize(query)
        if (typed.isBlank()) return emptyList()
        return memories.filter { it.key !in excluded }.mapNotNull { memory -> matchRank(memory, typed)?.let { memory to it } }
            .sortedWith(compareBy<Pair<ItemMemory, Int>> { it.second }.thenByDescending { it.first.purchaseCount }
                .thenByDescending { it.first.lastBoughtAt }.thenBy { it.first.key })
            .take(limit).map { it.first }
    }

    /** 0 when the name starts with [typed], 1 when a later word does, 2 when it only contains it, null when it does not match. */
    private fun matchRank(memory: ItemMemory, typed: String): Int? =
        // A barcode key is not something anyone types; any other key is a name the household uses for the item.
        listOfNotNull(Normalizer.normalize(memory.name), memory.key.takeUnless { it.startsWith("gtin:") }).mapNotNull { text ->
            when {
                text.startsWith(typed) -> 0
                " $typed" in text -> 1
                typed in text -> 2
                else -> null
            }
        }.minOrNull()
}
