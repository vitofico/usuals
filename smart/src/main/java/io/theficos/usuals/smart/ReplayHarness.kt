package io.theficos.usuals.smart

import io.theficos.usuals.model.*
import io.theficos.usuals.parse.ItemIdentity

data class ReplayScore(val hits: Int, val slots: Int, val shown: Int = slots, val firstThree: Int = 0) {
    val precisionAtSix: Double get() = if (slots == 0) 0.0 else hits.toDouble() / slots
}

data class CompanionScore(val slots: Int, val shown: Int, val hits: Int, val review: Int, val lastTrip: Int, val staples: Int) {
    val improves: Boolean get() = shown >= 8 && hits > maxOf(review, lastTrip, staples)
}

data class ReplayReport(val trips: Int, val candidate: ReplayScore, val lastTrip: ReplayScore, val staples: ReplayScore,
    val review: ReplayScore, val companion: CompanionScore, val finalAliases: Boolean, val finalPreferences: Boolean) {
    /** A win is evidence for manual review only. Equal cutoffs prevent fewer suggestions inflating precision. */
    val beatsBoth: Boolean get() = trips >= 8 && candidate.hits > lastTrip.hits && candidate.hits > staples.hits
    val beatsCurrent: Boolean get() = beatsBoth && candidate.hits > review.hits && candidate.firstThree >= review.firstThree
}

private class Score {
    var hits = 0
    var firstThree = 0
    var shown = 0
    fun add(ranked: List<String>, actual: Set<String>) {
        val top = ranked.take(6)
        hits += top.count { it in actual }
        firstThree += top.take(3).count { it in actual }
        shown += top.size
    }
    fun result(trips: Int) = ReplayScore(hits, trips * 6, shown, firstThree)
}

/** A local replay experiment. A pair needs support on three shops and lift over ordinary popularity. */
internal data class Companion(val anchor: String, val key: String, val together: Int, val anchorTrips: Int)

internal fun companionFor(anchor: String, shops: List<Set<String>>, eligible: List<String>, present: Set<String>): Companion? {
    if (shops.size < 6 || anchor !in present) return null
    val withAnchor = shops.filter { anchor in it }
    if (withAnchor.size < 3) return null
    return eligible.asSequence().filterNot { it in present }.mapNotNull { key ->
        val both = withAnchor.count { key in it }
        val usual = shops.count { key in it }
        if (both < 3 || both * 4 < withAnchor.size * 3 || both.toLong() * shops.size * 4 <= usual.toLong() * withAnchor.size * 5) null
        else Companion(anchor, key, both, withAnchor.size)
    }.maxByOrNull { it.together }
}

/** Walk forward with final aliases and choices marked as hindsight. Never send or persist a prediction. */
class ReplayHarness(private val engine: SuggestionEngine, private val ranker: HistoryRanker) {
    private val reviewRanker = ReviewRanker()
    fun evaluate(history: HistorySnapshot): ReplayReport {
        val ordered = history.trips.sortedWith(compareBy<Trip> { it.closedAt }.thenBy { it.id })
        val aliases = history.aliases.associate { it.fromKey to it.toKey }
        val byTrip = history.purchases.groupBy { it.tripId }
        fun key(row: Purchase) = ItemIdentity.purchaseKey(row, aliases)
        val candidate = Score()
        val previous = Score()
        val staples = Score()
        val review = Score()
        var count = 0
        var slots = 0
        var shown = 0
        var pairHits = 0
        var currentHits = 0
        var lastHits = 0
        var stapleHits = 0
        for (trip in ordered) {
            // Equal timestamps are withheld together to prevent import ordering leaking the target.
            val earlier = ordered.takeWhile { it.closedAt < trip.closedAt }
            if (earlier.size < 3) continue
            val training = HistorySnapshot(earlier, earlier.flatMap { byTrip[it.id].orEmpty() }.filter { it.boughtAt < trip.closedAt },
                preferences = history.preferences, aliases = history.aliases)
            val actual = byTrip[trip.id].orEmpty().sortedWith(compareBy<Purchase> { it.boughtAt }.thenBy { it.id.value })
                .map(::key).filter { it.isNotBlank() }.toSet()
            if (actual.isEmpty() || training.purchases.isEmpty()) continue
            val shops = training.purchases.groupBy { it.tripId }.mapValues { (_, rows) -> rows.map(::key).toSet() }
            val lastKeys = shops[earlier.last().id].orEmpty()
            val lastRanked = ranker.memories(training).filter { it.key in lastKeys }
                .sortedWith(compareByDescending<ItemMemory> { it.purchaseCount }.thenBy { it.key }).map { it.key }
            val stapleKeys = engine.staples(training).map { it.key }
            val current = reviewRanker.rank(trip.closedAt, training, emptyList()).map { it.key }
            candidate.add(engine.rank(trip.closedAt, training, emptyList(), intervalsEnabled = true).map { it.key }, actual)
            previous.add(lastRanked, actual)
            staples.add(stapleKeys, actual)
            review.add(current, actual)
            count++

            // Reveal just one item. All four methods spend exactly one slot, including abstentions.
            val anchor = actual.first()
            val pair = companionFor(anchor, shops.values.toList(), current, setOf(anchor))
            fun hit(keys: List<String>) = keys.firstOrNull { it != anchor }?.let { it in actual } == true
            slots++
            if (pair != null) {
                shown++
                if (pair.key in actual) pairHits++
            }
            if (hit(current)) currentHits++
            if (hit(lastRanked)) lastHits++
            if (hit(stapleKeys)) stapleHits++
        }
        return ReplayReport(count, candidate.result(count), previous.result(count), staples.result(count), review.result(count),
            CompanionScore(slots, shown, pairHits, currentHits, lastHits, stapleHits), aliases.isNotEmpty(), history.preferences.isNotEmpty())
    }
}
