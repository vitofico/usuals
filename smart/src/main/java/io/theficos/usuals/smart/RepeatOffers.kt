package io.theficos.usuals.smart

import io.theficos.usuals.model.*
import io.theficos.usuals.parse.ItemIdentity
import kotlin.math.roundToInt

data class RepeatOffer(val key: String, val name: String, val days: Int, val version: ItemVersion? = null)

class RepeatOffers {
    fun offers(active: List<Item>, history: HistorySnapshot): List<RepeatOffer> {
        val suggested = active.filter { it.fromSuggestion && !it.checked }
        if (suggested.isEmpty()) return emptyList()
        val aliases = history.aliases.associate { it.fromKey to it.toKey }
        val prefs = ItemIdentity.preferences(history.preferences, aliases)
        val purchases = history.purchases.groupBy { ItemIdentity.purchaseKey(it, aliases) }
        return suggested.mapNotNull { item ->
            val key = ItemIdentity.key(item, aliases)
            if (prefs[key]?.repeatEveryDays != null || prefs[key]?.muted == true) return@mapNotNull null
            val accepted = purchases[key].orEmpty().filter { it.fromSuggestion }
                .groupBy { it.tripId }.values.map { rows -> rows.maxOf { it.boughtAt } }.sorted()
            if (accepted.size < 2 || accepted.last() >= item.createdAt) return@mapNotNull null
            val gaps = accepted.zipWithNext { a, b -> (b.toDouble() - a) / RepeatPlanner.DAY_MILLIS }.sorted()
            val median = (gaps[(gaps.size - 1) / 2] + gaps[gaps.size / 2]) / 2
            // The open row can veto a poor fit, but never changes the cadence learned from purchases.
            val since = (item.createdAt.toDouble() - accepted.last()) / RepeatPlanner.DAY_MILLIS
            val window = (median * 0.65)..(median * 1.35)
            if (median < 1 || since !in window || gaps.any { it !in window }) null
            else RepeatOffer(key, item.name, median.roundToInt(), item.version)
        }.distinctBy { it.key }.sortedBy { it.key }
    }
}
