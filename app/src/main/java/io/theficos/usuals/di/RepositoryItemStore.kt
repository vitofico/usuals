package io.theficos.usuals.di

import io.theficos.usuals.data.local.ItemRepository
import io.theficos.usuals.data.local.NewItem
import io.theficos.usuals.model.Item
import io.theficos.usuals.model.ItemId
import io.theficos.usuals.ui.list.ItemStore
import kotlinx.coroutines.flow.Flow

/**
 * Room, behind the list screen's port.
 *
 * The whole point of this file is that it is the only one that knows both
 * shapes. If `:data:local` renames a method, this adapter changes and nothing
 * in `ui/list` does, which matters while the modules are being written in
 * parallel.
 */
class RepositoryItemStore(private val repository: ItemRepository, private val sync: suspend () -> Unit = {}) : ItemStore {

    override fun items(): Flow<List<Item>> = repository.observeItems()

    override suspend fun capture(drafts: List<io.theficos.usuals.ui.list.CapturedDraft>): List<Item> = repository.transaction {
        val scope = repository.currentListId()
        check(drafts.all { it.expectedScope == null || it.expectedScope == scope })
        val ids = repository.addAll(drafts.map { draft ->
            NewItem(draft.parsed, addedBy = draft.addedBy, gtin = draft.gtin,
                rawText = draft.rawText, fromSuggestion = draft.fromSuggestion, store = draft.store)
        })
        val saved = repository.items().associateBy { it.id }
        ids.map { requireNotNull(saved[it]) }
    }

    override suspend fun transfer(source: io.theficos.usuals.model.ItemVersion, destination: String, move: Boolean) =
        repository.transfer(source, destination, move, sync)

    override suspend fun setChecked(id: ItemId, checked: Boolean, version: io.theficos.usuals.model.ItemVersion?) = repository.setChecked(id, checked, version)
    override suspend fun remove(id: ItemId, version: io.theficos.usuals.model.ItemVersion?) = repository.delete(id, version)
    override suspend fun removeAll(rows: List<Pair<ItemId, io.theficos.usuals.model.ItemVersion?>>) = repository.deleteAll(rows)
}
