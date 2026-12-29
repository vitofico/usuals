package io.theficos.usuals.di

import io.theficos.usuals.data.local.ListEntity
import io.theficos.usuals.data.local.ListRepository
import io.theficos.usuals.data.local.LocalReplica
import io.theficos.usuals.sync.Member
import io.theficos.usuals.sync.Wire
import io.theficos.usuals.ui.list.*
import kotlinx.coroutines.flow.*

/** Without [sync] every list stays on the phone, as it does in tests. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class RepositoryListDirectory(private val repository: ListRepository, private val replica: LocalReplica, private val migratePrompts: (String) -> Unit = {},
    private val sync: ListSync? = null, private val requestSync: () -> Unit = {}) : ListDirectoryStore {
    override fun observe() = repository.observeSelected().flatMapLatest { selected ->
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { migratePrompts(selected) }
        combine(repository.observe(), replica.observeStatus(selected), sync?.account ?: flowOf(null), sync?.status ?: flowOf(SyncStatus.SYNCED),
            sync?.unconfirmedRemovals ?: flowOf(0)) { lists, status, account, synced, unconfirmed ->
            val current = lists.firstOrNull { it.id == selected }
            ListDirectory(selected, lists.map { list -> NamedList(list.id, list.name, people(list) > 1, list.archiveSource != null, list.role == "editor", list.archived, list.archivedByOwner, io.theficos.usuals.model.ListColor.fromId(list.color), list.colorRevision) }, status.pending,
                status.conflicts.map { conflict ->
                    ListConflict(conflict.id, conflict.itemId, conflict.current, conflict.incoming, conflict.kind, conflict.variant,
                        conflict.rows.map { ListConflict(it.id, it.itemId, it.current, it.incoming, it.kind) })
                },
                if (current?.synced != true) null else if (account == null) SyncStatus.SIGN_IN else synced, current?.let { replica.unused(it) } == true, unconfirmed)
        }
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)
    override fun dismissRemovalNotice() { sync?.dismissRemovalNotice() }
    override fun retrySync() = requestSync()
    override suspend fun addVariant(scope: String, id: String, name: String) = replica.addVariant(scope, id, name)
    override suspend fun dismissConflict(id: String) = replica.dismissConflict(id)
    override suspend fun select(id: String) = repository.select(id)
    override suspend fun create(name: String) { repository.create(name) }
    override suspend fun rename(id: String, name: String) { replica.rename(id, name) }
    override suspend fun setColor(id: String, color: io.theficos.usuals.model.ListColor?, expected: String?) {
        check(replica.setColor(id, color, expected).outcome == io.theficos.usuals.sync.Outcome.APPLIED)
    }
    override suspend fun remove(id: String) { sync?.remove(id) ?: replica.drop(id) }
    override suspend fun archive(id: String, archived: Boolean) { sync?.archive(id, archived) ?: replica.archive(id, archived) }

    private fun people(list: ListEntity) = list.members?.let { runCatching { Wire.json.decodeFromString<List<Member>>(it).size }.getOrNull() } ?: 0
}
