package io.theficos.usuals.ui.list

import io.theficos.usuals.model.Item
import io.theficos.usuals.model.ItemId
import kotlinx.coroutines.flow.Flow

/**
 * What the list surface needs from storage, and nothing else.
 *
 * This is a port, not a repository. `:data:local` owns the real repository and
 * the Room database behind it, and `di/RepositoryItemStore` adapts one to the
 * other in a dozen lines. The indirection buys two things worth more than the
 * file it costs: the list screen and its view model compile and are testable
 * without Room or an Android context, and a change to the repository's shape
 * lands in one adapter rather than in the view model.
 *
 * Every read is a [Flow] because the list is offline-first: the UI reads from
 * disk and the writes come back through the same query, so a local write never
 * waits on the network and never has to be echoed into the UI by hand.
 */
interface ItemStore {

    /** Every item in the list, checked and unchecked, in any order. */
    fun items(): Flow<List<Item>>

    /** Capture carries source data; storage owns identity, ordering and deduplication. */
    suspend fun capture(drafts: List<CapturedDraft>): List<Item>

    /** Transfers the exact row the person reviewed, retaining it when a move cannot be proved safe. */
    suspend fun transfer(source: io.theficos.usuals.model.ItemVersion, destination: String, move: Boolean): io.theficos.usuals.model.ItemTransferResult =
        io.theficos.usuals.model.ItemTransferResult.DESTINATION_UNAVAILABLE

    suspend fun setChecked(id: ItemId, checked: Boolean, version: io.theficos.usuals.model.ItemVersion?)
    suspend fun remove(id: ItemId, version: io.theficos.usuals.model.ItemVersion?)
    suspend fun removeAll(rows: List<Pair<ItemId, io.theficos.usuals.model.ItemVersion?>>)
}

/** A parsed capture before storage allocates its authoritative identity and position. */
data class CapturedDraft(
    val parsed: io.theficos.usuals.parse.ParsedItem,
    val rawText: String,
    val addedBy: io.theficos.usuals.model.MemberId? = null,
    val gtin: io.theficos.usuals.model.Gtin? = null,
    val fromSuggestion: Boolean = false,
    val store: String? = null,
    val expectedScope: String? = null,
)
