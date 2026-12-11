package io.theficos.usuals.smart

import io.theficos.usuals.model.*
import io.theficos.usuals.parse.ItemIdentity

class QuantityHints {
    fun hint(key: String, history: HistorySnapshot): Quantity? {
        val aliases = history.aliases.associate { it.fromKey to it.toKey }
        return hint(history.purchases.filter { ItemIdentity.purchaseKey(it, aliases) == key })
    }

    /** The hint from one item's purchases, so a whole list groups history once instead of scanning it per row. */
    fun hint(purchases: List<Purchase>): Quantity? {
        val recent = purchases.sortedWith(compareByDescending<Purchase> { it.boughtAt }.thenBy { it.id.value }).take(5)
        fun identity(q: Quantity): Pair<String, Double> = q.inBaseUnits()?.let { q.unit.dimension.name to it } ?: (q.unit.name to q.amount)
        val counts = recent.mapNotNull { it.quantity }.groupingBy(::identity).eachCount()
        return recent.mapNotNull { it.quantity }.distinctBy(::identity).filter { (counts[identity(it)] ?: 0) >= 2 }
            .sortedByDescending { counts[identity(it)] }.firstOrNull()
    }
}
