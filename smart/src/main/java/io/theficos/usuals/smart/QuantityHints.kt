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
        fun identity(q: Quantity): Pair<String, Double> = q.inBaseUnits()?.let { q.unit.dimension.name to it } ?: (q.unit.name to q.amount)
        // Each shop gets one vote. An ambiguous shop still occupies its place in the five-shop window.
        val votes = purchases.sortedWith(compareByDescending<Purchase> { it.boughtAt }.thenBy { it.id.value })
            .groupBy { it.tripId }.values.take(5).mapNotNull { rows ->
                val first = rows.first().quantity ?: return@mapNotNull null
                first.takeIf { q -> q.amount > 0 && q.amount.isFinite() && rows.all { it.quantity?.let(::identity) == identity(q) } }
            }
        val groups = votes.groupBy(::identity).values
        val most = groups.maxOfOrNull { it.size } ?: return null
        return groups.singleOrNull { it.size == most && most >= 2 }?.first()
    }
}
