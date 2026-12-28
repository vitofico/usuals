package io.theficos.usuals.smart

import io.theficos.usuals.model.*
import io.theficos.usuals.parse.ItemIdentity
import io.theficos.usuals.parse.Normalizer

/** Offline prefix replay is a proxy, never observed acceptance or a rollout decision. */
data class AutocompleteScore(val queries: Int, val topFiveHits: Int, val topOneHits: Int, val estimatedCharactersSaved: Int)
data class AutocompleteComparison(val current: AutocompleteScore, val distinctShops: AutocompleteScore)

class AutocompleteReplay(private val ranker: HistoryRanker = HistoryRanker()) {
    fun evaluate(history: HistorySnapshot): AutocompleteComparison {
        val aliases = history.aliases.associate { it.fromKey to it.toKey }
        var queries = 0
        val hits = IntArray(2); val first = IntArray(2); val saved = IntArray(2)
        for (trip in history.trips.sortedWith(compareBy<Trip> { it.closedAt }.thenBy { it.id })) {
            val prior = history.trips.filter { it.closedAt < trip.closedAt }.map { it.id }.toSet()
            val training = history.copy(trips = history.trips.filter { it.id in prior }, purchases = history.purchases.filter { it.tripId in prior && it.boughtAt < trip.closedAt })
            val memories = ranker.memories(training)
            if (memories.isEmpty()) continue
            val counts = training.purchases.groupBy { ItemIdentity.purchaseKey(it, aliases) }.mapValues { (_, rows) -> rows.map { it.tripId }.distinct().size }
            for (purchase in history.purchases.filter { it.tripId == trip.id }.distinctBy { ItemIdentity.purchaseKey(it, aliases) }) {
                val key = ItemIdentity.purchaseKey(purchase, aliases)
                val name = Normalizer.normalize(purchase.name)
                if (name.length < 2) continue
                val prefix = name.take(2)
                val current = ranker.autocomplete(prefix, memories)
                val occasions = memories.filter { it.key.contains(prefix) || Normalizer.normalize(it.name).contains(prefix) }
                    .sortedWith(compareByDescending<ItemMemory> { it.key.startsWith(prefix) }.thenByDescending { counts[it.key] ?: 0 }
                        .thenByDescending { it.lastBoughtAt }.thenBy { it.key }).take(5)
                queries++
                for ((index, results) in listOf(current, occasions).withIndex()) {
                    if (results.any { it.key == key }) hits[index]++
                    if (results.firstOrNull()?.key == key) { first[index]++; saved[index] += (purchase.name.length - 2).coerceAtLeast(0) }
                }
            }
        }
        return AutocompleteComparison(AutocompleteScore(queries, hits[0], first[0], saved[0]), AutocompleteScore(queries, hits[1], first[1], saved[1]))
    }
}
