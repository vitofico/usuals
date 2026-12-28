package io.theficos.usuals.recipe

import io.theficos.usuals.model.*
import io.theficos.usuals.parse.*

enum class IngredientReason { NONE, ON_LIST, PANTRY, RECENT }
data class IngredientReview(val key: String, val original: String, val item: ParsedItem, val reason: IngredientReason, val checked: Boolean = false,
    val sourceIndexes: Set<Int> = emptySet(), val listed: Quantity? = null, val listedVersion: ItemVersion? = null) {
    val canSetTotal: Boolean get() = listedVersion != null && !checked && shortfall != null && (item.quantity?.amount ?: 0.0) <= 1e9
    val shortfall: Quantity? get() {
        val wanted = item.quantity ?: return null
        val current = listed ?: return null
        if (wanted.unit.dimension != current.unit.dimension) return null
        val required = if (wanted.unit == current.unit) wanted.amount else
            (wanted.inBaseUnits() ?: return null) / (Quantity(1.0, current.unit).inBaseUnits() ?: return null)
        val gap = required - current.amount
        if (!gap.isFinite() || gap <= 0.0) return null
        // Match the list's three decimal places. Use smaller units before hiding rounding noise.
        val result = when {
            gap < 0.001 && current.unit == MeasureUnit.KILOGRAM -> Quantity(gap * 1000, MeasureUnit.GRAM)
            gap < 0.001 && current.unit == MeasureUnit.LITRE -> Quantity(gap * 1000, MeasureUnit.MILLILITRE)
            else -> current.copy(amount = gap)
        }
        return result.takeIf { it.amount > 0.0005 }
    }
}

class IngredientReviewPlanner(private val parser: IngredientLineParser, pantry: List<String>) {
    private val pantryKeys = pantry.map(Normalizer::normalize).toSet()
    /** Lines at [checked] indexes were ticked in the source; a merged row is ticked only when all its lines were. */
    fun plan(lines: List<String>, history: HistorySnapshot, active: List<Item>, now: Long, checked: Set<Int> = emptySet(), pantryOverrides: Map<String, Boolean> = emptyMap()): List<IngredientReview> =
        planned(lines.mapIndexedNotNull { index, line -> parser.parse(line)?.let { Line(line, it, index in checked, index) } }, history, active, now, pantryOverrides)

    fun planParsed(lines: List<Pair<String, ParsedItem>>, history: HistorySnapshot, active: List<Item>, now: Long, pantryOverrides: Map<String, Boolean> = emptyMap()): List<IngredientReview> =
        planned(lines.mapIndexed { index, pair -> Line(pair.first, pair.second, false, index) }, history, active, now, pantryOverrides)

    private data class Line(val source: String, val item: ParsedItem, val checked: Boolean, val index: Int)

    private fun planned(lines: List<Line>, history: HistorySnapshot, active: List<Item>, now: Long, pantryOverrides: Map<String, Boolean>): List<IngredientReview> {
        val aliases = history.aliases.associate { it.fromKey to it.toKey }
        val present = active.groupBy { ItemIdentity.key(it, aliases) }
        val recent = history.purchases.filter { it.boughtAt in (now - 7 * 86_400_000L)..now }
            .map { ItemIdentity.purchaseKey(it, aliases) }.toSet()
        return lines.groupBy { ItemIdentity.resolve(Normalizer.normalize(it.item.name), aliases) }.mapNotNull { (key, group) ->
            if (key.isBlank()) return@mapNotNull null
            val first = group.first().item
            val quantities = group.map { it.item.quantity }
            val nonnull = quantities.filterNotNull()
            val combined = when {
                nonnull.size != quantities.size -> if (group.size == 1) first.quantity else null
                nonnull.map { it.unit }.distinct().size == 1 -> first.quantity?.copy(amount = nonnull.sumOf { it.amount })
                nonnull.all { it.inBaseUnits() != null } && nonnull.map { it.unit.dimension }.distinct().size == 1 -> {
                    val unit = first.quantity!!.unit
                    Quantity(nonnull.sumOf { it.inBaseUnits()!! } / Quantity(1.0, unit).inBaseUnits()!!, unit)
                }
                else -> null
            }
            val pantry = pantryOverrides[key] ?: pantryOverrides.entries.filter { ItemIdentity.resolve(it.key, aliases) == key }.minByOrNull { it.key }?.value
                ?: pantryKeys.any { " $key ".contains(" $it ") }
            val listed = present[key]?.singleOrNull()
            IngredientReview(key, group.map { it.source }.distinct().joinToString("; "),
                first.copy(quantity = combined, note = (group.mapNotNull { it.item.note } +
                    if (group.size > 1 && combined == null) group.map { it.source } else emptyList())
                    .distinct().joinToString("; ").ifBlank { null }),
                when { key in present -> IngredientReason.ON_LIST; pantry -> IngredientReason.PANTRY
                    key in recent -> IngredientReason.RECENT; else -> IngredientReason.NONE }, group.all { it.checked },
                group.map { it.index }.toSet(), listed?.quantity, listed?.takeUnless { it.checked }?.version)
        }
    }
}
