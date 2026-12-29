package io.theficos.usuals.recipe

/** Ambiguous yields and amounts stay visible rather than being guessed. */
object RecipeScaling {
    private val digits = Regex("[0-9]+(?:[.,][0-9]+)*")
    private val number = Regex("[0-9]+(?:[.][0-9]+|,[0-9]{1,2})?")

    /** The one number a yield states, also when it is repeated ("4, 4 servings") or follows a word ("Serves 4"). */
    fun servings(raw: String?): Double? {
        if (raw == null || !digits.replace(raw, "").all { it.isLetter() || it.isWhitespace() || it in ",:" }) return null
        val stated = digits.findAll(raw).map { it.value }.toList()
        if (!stated.all(number::matches)) return null
        return stated.map { it.replace(',', '.').toDouble() }.distinct().singleOrNull()?.takeIf { it.isFinite() && it > 0 }
    }

    fun scale(rows: List<IngredientReview>, original: Double, target: Double): List<IngredientReview> {
        require(original.isFinite() && original > 0 && target.isFinite() && target > 0 && target <= 10000)
        return rows.map { row -> row.copy(item = row.item.copy(quantity = row.item.quantity?.let { q ->
            val amount = q.amount * target / original
            require(amount.isFinite() && amount <= 1e9)
            q.copy(amount = amount)
        })) }
    }
}
