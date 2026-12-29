package io.theficos.usuals.ui.list

import io.theficos.usuals.model.*
import io.theficos.usuals.smart.Category
import io.theficos.usuals.smart.ItemMemory
import io.theficos.usuals.smart.RepeatOffer

data class ItemPresentation(val category: Category, val override: Category?, val repeatEveryDays: Int?, val quantityHint: Quantity? = null, val useRepeatDetails: Boolean = false, val categoryHint: Category? = null)
data class ItemEdit(val id: ItemId, val name: String, val quantity: Quantity?, val category: Category?, val repeatEveryDays: Int?, val store: String? = null, val version: ItemVersion? = null, val changeCategory: Boolean = true, val changeRepeat: Boolean = true, val note: String? = null, val useRepeatDetails: Boolean = false, val changeRepeatDetails: Boolean = false) {
    companion object {
        const val MAX_NOTE = 500
        /** A longer note from a pack or the browser stays as it is and can be shortened. It never blocks another edit. */
        fun noteLimit(stored: String?): Int = maxOf(MAX_NOTE, stored.orEmpty().length)
    }
}

interface SmartStore {
    fun review(now: Long, history: HistorySnapshot, active: List<Item>): List<io.theficos.usuals.smart.ReviewCandidate> = emptyList()
    suspend fun addReviewed(key: String, scope: String, now: Long, quantity: Quantity? = null): ReviewAddResult = ReviewAddResult.Unavailable
    suspend fun muteReviewed(key: String, scope: String, now: Long): Boolean = false
    suspend fun undoReviewed(version: ItemVersion): Boolean = false
    suspend fun addPack(items: List<io.theficos.usuals.ui.shopping.SavedShoppingItem>, scope: String): Int = addAgain(items, scope)
    suspend fun addAgain(items: List<io.theficos.usuals.ui.shopping.SavedShoppingItem>, scope: String): Int = 0
    fun prepareNames(history: HistorySnapshot, active: List<Item>): io.theficos.usuals.smart.CaptureMatcher? = null
    fun repeatOffers(active: List<Item>, history: HistorySnapshot): List<RepeatOffer> = emptyList()
    suspend fun setRepeat(offer: RepeatOffer) = Unit
    suspend fun acceptQuantityHint(id: ItemId, quantity: Quantity, version: ItemVersion?) = Unit
    suspend fun matchCaptures(choices: List<CaptureMatchChoice>, remember: Boolean): List<Item>? = null
    suspend fun muteSuggestion(key: String, scope: String) = Unit
    fun present(items: List<Item>, history: HistorySnapshot): Map<ItemId, ItemPresentation>
    fun autocomplete(query: String, history: HistorySnapshot, active: List<Item>): List<ItemMemory>
    suspend fun maintainRepeats(now: Long, observed: List<Item>, history: HistorySnapshot)
    suspend fun edit(value: ItemEdit): Boolean
    suspend fun finish(onlyIds: Set<ItemId>?): FinishedTrip?
    suspend fun finishVersions(versions: List<ItemVersion>, onlyIds: Set<ItemId>?): FinishedTrip? = finish(onlyIds)
    suspend fun undo(tripId: String): Boolean
}

object NoSmartStore : SmartStore {
    override fun present(items: List<Item>, history: HistorySnapshot) = emptyMap<ItemId, ItemPresentation>()
    override fun autocomplete(query: String, history: HistorySnapshot, active: List<Item>) = emptyList<ItemMemory>()
    override suspend fun maintainRepeats(now: Long, observed: List<Item>, history: HistorySnapshot) = Unit
    override suspend fun edit(value: ItemEdit) = false
    override suspend fun finish(onlyIds: Set<ItemId>?) = null
    override suspend fun undo(tripId: String) = false
}
