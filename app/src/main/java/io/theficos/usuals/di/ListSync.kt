package io.theficos.usuals.di

import io.theficos.usuals.data.local.ListRepository
import io.theficos.usuals.data.local.LocalReplica
import io.theficos.usuals.sync.*
import io.theficos.usuals.ui.account.AccountSession
import io.theficos.usuals.ui.account.UploadSummary
import io.theficos.usuals.ui.account.FailedChange
import kotlinx.serialization.json.*
import io.theficos.usuals.ui.list.SyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The phone side of docs/sync/lists-v2.md ("Clients > Phone"). Signed in, every list on the phone is
 * an account list: pushing uploads lists the server has yet to create and sends pending intents,
 * pulling reads the change feed. Every write that follows a server answer first checks, under
 * [writes], that the answer belongs to the account still signed in, so a late answer can never
 * bring back lists that signing out removed.
 */
class ListSync(private val lists: ListRepository, private val replica: LocalReplica, private val service: ListsService,
    private val connections: ConnectionClient, private val store: SyncStateStore, private val unnamed: String, private val onForgotten: suspend () -> Unit = {},
    private val onActivity: (ServerConnection, ListChanges, Boolean) -> Unit = { _, _, _ -> },
    private val onAccountChanged: (ServerConnection?) -> Unit = {},
    private val onListRemapped: suspend (String, String) -> Unit = { _, _ -> },
    private val onListRemapCommitted: suspend (String, String) -> Unit = { _, _ -> },
    private val onListsDropped: suspend (Set<String>) -> Unit = {},
    private val receiptCount: suspend (Set<String>) -> Int = { 0 }) : AccountSession {
    private val pushing = Mutex()
    private val pulling = Mutex()
    private val writes = Mutex()
    private val reporting = Mutex()
    private val signedIn = MutableStateFlow(connections.current().takeUnless { store.read().requiresUploadApproval })
    private var uploadHealth = SyncStatus.SYNCED
    private var downloadHealth = SyncStatus.SYNCED
    private val mutable = MutableStateFlow(SyncStatus.SYNCED)
    /** The connected account, or null while signed out or after the server stopped accepting this phone. */
    val account: StateFlow<ServerConnection?> = signedIn.asStateFlow()
    val status: StateFlow<SyncStatus> = mutable.asStateFlow()
    private val voluntary = mutableSetOf<String>()
    /** Tells what keeps details per list which lists are left. Its failure never undoes a removal. */
    private suspend fun reportDropped() {
        try { onListsDropped(lists.all().mapTo(mutableSetOf()) { it.id }) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }
    }
    private val undelivered = MutableStateFlow(0)
    private fun reportRemoval(count: Int) { if (count > 0) undelivered.update { it + count } }
    val unconfirmedRemovals = undelivered.asStateFlow()
    fun dismissRemovalNotice() { undelivered.value = 0 }

    override suspend fun expired() = connections.current() == null && lists.all().any { it.synced }
    override suspend fun name(): String? = connections.current()?.let { saved -> saved.account?.takeIf { it.id == saved.userId }?.label }
    override suspend fun refresh() { connections.refreshAccount() }
    override fun needsUploadApproval() = store.read().requiresUploadApproval
    override suspend fun uploadSummary(): UploadSummary {
        val all = lists.all().filter { !replica.unused(it) }
        return UploadSummary(all.size, all.count { it.archived })
    }
    override suspend fun receiptPhotos() = receiptCount(lists.all().map { it.id }.toSet())
    override suspend fun failedChanges(): List<FailedChange> {
        val names = lists.all().associate { it.id to it.name }
        return replica.failures().map { failed ->
            val intent = Wire.json.decodeFromString<Intent>(failed.command)
            FailedChange(failed.listId, failed.intentId, names[failed.listId].orEmpty(),
                (intent.payload["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                intent.kind in setOf("capture", "reuse", "pack"))
        }
    }
    override suspend fun retryChange(list: String, id: String, name: String?) { replica.retryFailure(list, id, name); push() }
    override suspend fun discardChange(list: String, id: String) { replica.discardFailure(list, id); push() }
    override suspend fun cancelUpload() = writes.withLock {
        try { connections.disconnect() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }
        signedIn.value = null
        dismissRemovalNotice()
        onAccountChanged(null)
    }

    /** The connect flow approved this phone: every list on it is offered to the account, the feed starts over. */
    override suspend fun connected() {
        writes.withLock { replica.prepareSignIn(); store.update { it.copy(requiresUploadApproval = false) } }
        signedIn.value = connections.current()
        dismissRemovalNotice()
        onAccountChanged(signedIn.value)
        uploadHealth = SyncStatus.SYNCED; downloadHealth = SyncStatus.SYNCED
        mutable.value = SyncStatus.SYNCED
    }

    suspend fun push(): SyncStatus = pushing.withLock { attempt(upload = true, work = ::pushAll) }
    suspend fun pull(wait: Int = 0): SyncStatus = pulling.withLock { attempt(upload = false) { token -> pullAll(token, wait) } }

    /** Push, then pull unless a pull is already running: that one sees what this push changed. */
    suspend fun sync(): SyncStatus {
        val pushed = push()
        if (pushed == SyncStatus.SIGN_IN || pushed == SyncStatus.UPGRADE || pulling.isLocked) return pushed
        val pulled = pull()
        return if (pulled == SyncStatus.SYNCED) pushed else pulled
    }

    /**
     * Sends what is pending, then forgets the account and removes its lists from the phone. Unless
     * [force], nothing is removed while changes could not be sent: their count is returned instead.
     */
    override suspend fun signOut(force: Boolean): Int {
        if (connections.current() != null) push()
        writes.withLock {
            val unsent = replica.beginAccountExit(force, adoptLocal = connections.current() != null)
            if (unsent > 0 && !force) return unsent
            try {
                try { connections.disconnect() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { }
                replica.forgetAccount()
                onForgotten()
            } finally { withContext(NonCancellable) { replica.endAccountExit() } }
        }
        signedIn.value = null
        dismissRemovalNotice()
        onAccountChanged(null)
        mutable.value = SyncStatus.SYNCED
        return 0
    }

    /** Cross-store imports commit under the same barrier as account removal. */
    suspend fun accountMutation(block: suspend () -> Unit) = writes.withLock { block() }

    /** Deletes a list the account owns or leaves one it was added to. A list the server never had just goes. */
    suspend fun remove(list: String) = pushing.withLock {
        val entry = lists.find(list) ?: return@withLock
        if (!entry.synced || !entry.created) return@withLock writes.withLock { replica.drop(list); reportDropped() }
        online { token, saved ->
            voluntarilyRemove(token, list) {
                if (entry.role == "editor") service.removeMember(list, saved.userId) else service.delete(list)
            }
        }
    }

    /**
     * Archives or restores a list. On the server the owner does it for everyone and an editor only for
     * themself; only the owner restores what the owner archived. A list the server does not hold yet
     * changes only on the phone, under the push lock so an upload in flight cannot undo it; [create]
     * says what its upload carries.
     */
    suspend fun archive(list: String, archived: Boolean) = pushing.withLock {
        val entry = lists.find(list) ?: return@withLock
        require(archived || entry.role != "editor" || !entry.archivedByOwner)
        if (!entry.synced || !entry.created) return@withLock writes.withLock { replica.archive(list, archived) }
        online { token, _ ->
            val epoch = replica.feedEpoch()
            val shared = service.archive(list, archived)
            commit(token) { replica.acceptMutation(shared, epoch, restoring = !archived) }
        }
    }

    suspend fun people(query: String): List<Person> = online { _, _ -> service.people(query) }

    /** Adds someone to a list, uploading the list first if the server does not have it yet. */
    suspend fun addMember(list: String, user: String) {
        if (lists.find(list)?.created != true) push()
        online { token, _ ->
            val epoch = replica.feedEpoch()
            service.addMember(list, user).also { commit(token) { replica.acceptMutation(it, epoch) } }
        }
    }

    /** The owner removes an editor, or an editor leaves; the feed then brings the list's new members. */
    suspend fun removeMember(list: String, user: String) {
        val leaving = online { token, saved ->
            if (user == saved.userId) voluntarilyRemove(token, list) { service.removeMember(list, user) }
            else service.removeMember(list, user)
            user == saved.userId
        }
        if (!leaving) pull()
    }

    // A feed page can report our own departure before the request returns.
    private suspend fun voluntarilyRemove(token: String, list: String, request: suspend () -> Unit) {
        val before = commit(token) {
            voluntary.add(list)
            replica.feedEpoch() to lists.find(list)?.seq
        }
        try {
            try { request() }
            catch (problem: RelayProblem) { if (problem.status != 404) throw problem }
            commit(token) {
                val current = replica.feedEpoch() to lists.find(list)?.seq
                if (before == current) { replica.drop(list); reportDropped() }
            }
        } finally { withContext(NonCancellable) { writes.withLock { voluntary.remove(list) } } }
    }

    private suspend fun attempt(upload: Boolean, work: suspend (String) -> SyncStatus): SyncStatus {
        if (store.read().requiresUploadApproval) return mutable.value
        val token = connections.current()?.token
        val result = if (token == null) {
            if (lists.all().any { it.synced }) SyncStatus.SIGN_IN else SyncStatus.SYNCED
        } else try { work(token) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: AccountChanged) { return mutable.value }
        catch (problem: RelayProblem) { classify(problem, token) }
        catch (_: Exception) { SyncStatus.OFFLINE }
        reporting.withLock {
            if (upload) uploadHealth = result else downloadHealth = result
            val counts = replica.pendingCounts()
            val outstanding = counts.total > 0
            // Read success cannot clear an upload failure while local work still needs attention.
            mutable.value = when {
                result == SyncStatus.SIGN_IN -> result
                uploadHealth == SyncStatus.UPGRADE || downloadHealth == SyncStatus.UPGRADE -> SyncStatus.UPGRADE
                counts.failed > 0 -> SyncStatus.CAPACITY
                outstanding && uploadHealth != SyncStatus.SYNCED -> uploadHealth
                downloadHealth != SyncStatus.SYNCED -> downloadHealth
                else -> result
            }
        }
        return result
    }
    private suspend fun classify(problem: RelayProblem, token: String): SyncStatus = when {
        problem.status == 401 -> { expire(token); SyncStatus.SIGN_IN }
        problem.status == 426 -> SyncStatus.UPGRADE
        problem.code in FULL -> SyncStatus.CAPACITY
        else -> SyncStatus.OFFLINE
    }
    /** Runs a request the person is waiting for; a 401 still keeps every list on the phone. */
    private suspend fun <T> online(block: suspend (String, ServerConnection) -> T): T {
        val saved = connections.current() ?: throw RelayProblem("unauthenticated", 401)
        try { return block(saved.token, saved) }
        catch (problem: RelayProblem) { if (problem.status == 401) { expire(saved.token); mutable.value = SyncStatus.SIGN_IN }; throw problem }
    }
    private suspend fun expire(token: String) {
        writes.withLock { if (connections.current()?.token == token) store.update { it.copy(connection = null) } }
        signedIn.value = connections.current()
        dismissRemovalNotice()
        onAccountChanged(signedIn.value)
    }
    private suspend fun <T> commit(token: String, block: suspend () -> T): T = writes.withLock {
        if (connections.current()?.token != token) throw AccountChanged()
        block()
    }

    // A membership can disappear and be granted again while the old request is in flight.
    // Only the feed may remove an entry newer than the one the request observed.
    private suspend fun uploadToExisting(token: String, list: String, firstArchive: Boolean = false, request: suspend (String?) -> Unit): Boolean {
        val before = commit(token) {
            val current = lists.find(list) ?: return@commit null
            if (firstArchive && (!current.archived || current.seq != 0L)) return@commit null
            replica.feedEpoch() to current.seq
        } ?: return false
        try {
            request(before.first)
            return true
        } catch (problem: RelayProblem) {
            if (problem.status != 404) throw problem
            commit(token) {
                val current = replica.feedEpoch() to lists.find(list)?.seq
                if (before == current) { reportRemoval(replica.dropRemote(list, voluntary)); reportDropped() }
            }
            return false
        }
    }

    private suspend fun pushFirstArchive(token: String, list: String) = uploadToExisting(token, list, firstArchive = true) { epoch ->
        val archived = service.archive(list, true)
        commit(token) { replica.acceptMutation(archived, epoch) }
    }

    private suspend fun pushAll(token: String): SyncStatus {
        commit(token) { replica.adoptLocalLists() }
        var full = false
        for (list in replica.outgoing()) {
            var id = list.id
            try {
                if (!list.created) id = create(token, id)
                else if (list.archived && list.seq == 0L && !pushFirstArchive(token, id)) continue
                full = send(token, id) || full
            } catch (problem: RelayProblem) {
                // A list the server can never take waits without holding back the lists after it.
                if (problem.code !in FULL && problem.status != 400) throw problem
                full = true
            }
        }
        return if (full || replica.failures().isNotEmpty()) SyncStatus.CAPACITY else SyncStatus.SYNCED
    }
    /** PUT with the list's current state; an id the server gave to someone else continues once as a copy under a new id. */
    private suspend fun create(token: String, list: String): String {
        var id = list
        while (true) {
            try {
                val epoch = replica.feedEpoch()
                val archived = lists.find(id)?.let { it.archived && it.seq == 0L } == true
                val created = service.create(id, replica.creation(id).let { if (it.name.isBlank()) it.copy(name = unnamed) else it })
                commit(token) { replica.acceptMutation(created, epoch) }
                if (archived && !created.archived) pushFirstArchive(token, id)
                return id
            } catch (problem: RelayProblem) {
                if (problem.status != 409 || problem.code != "list_exists" || id != list) throw problem
                id = commit(token) {
                    replica.copyAsNew(list) { destination -> onListRemapped(list, destination) }.also { destination ->
                        onListRemapCommitted(list, destination)
                    }
                }
            }
        }
    }
    /** Sends pending intents oldest first. A refused batch is split so valid siblings continue; a refused singleton stays recoverable locally. */
    private suspend fun send(token: String, list: String): Boolean {
        var size = BATCH
        var full = false
        while (true) {
            val batch = replica.pendingIntents(list, size)
            if (batch.isEmpty()) return full
            try {
                val sent = uploadToExisting(token, list) { epoch ->
                    val result = service.intents(list, batch)
                    commit(token) { replica.acceptMutation(result.list, epoch, batch.map { it.id }) }
                }
                if (!sent) return full
                size = BATCH
            } catch (problem: RelayProblem) {
                if (problem.status != 400 && problem.status != 413) throw problem
                if (batch.size > 1) size = batch.size / 2
                else { commit(token) { replica.fail(list, batch.single(), problem.code) }; full = true }
            }
        }
    }
    private suspend fun pullAll(token: String, wait: Int): SyncStatus {
        var first = true
        var baseline = replica.cursor() == null || replica.resetting()
        do {
            val page = service.changes(replica.cursor(), if (first) wait else 0)
            baseline = baseline || page.reset
            commit(token) {
                reportRemoval(replica.applyPage(page, voluntary))
                if (page.removed.isNotEmpty() || baseline) reportDropped()
                // Activity failure must not turn a successfully committed list sync into an offline error.
                runCatching { onActivity(requireNotNull(connections.current()), page, baseline) }
            }
            first = false
        } while (page.hasMore)
        return SyncStatus.SYNCED
    }

    private class AccountChanged : Exception()
    override fun toString() = "ListSync([redacted])"
    private companion object {
        const val BATCH = 100
        val FULL = setOf("limit_reached", "too_large")
    }
}
