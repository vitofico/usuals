package io.theficos.usuals.recipe

/** Ambiguous yields and amounts stay visible rather than being guessed. */
object RecipeScaling {
    fun servings(raw: String?): Double? = raw?.trim()?.takeIf {
        Regex("^[0-9]+(?:[.][0-9]+|,[0-9]{1,2})?(?:\\s+[\\p{L} ]+)?$").matches(it)
    }?.substringBefore(' ')?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

    fun scale(rows: List<IngredientReview>, original: Double, target: Double): List<IngredientReview> {
        require(original.isFinite() && original > 0 && target.isFinite() && target > 0 && target <= 10000)
        return rows.map { row -> row.copy(item = row.item.copy(quantity = row.item.quantity?.let { q ->
            val amount = q.amount * target / original
            require(amount.isFinite() && amount <= 1e9)
            q.copy(amount = amount)
        })) }
    }
}
