package io.theficos.usuals.ui.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.theficos.usuals.sync.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

/** What the account screen needs from the sync engine, so it can be replaced in tests. */
interface AccountSession {
    /** True when lists on this phone belong to an account whose server stopped accepting this phone. */
    suspend fun expired(): Boolean
    /** The signed-in person's own account label, including accounts without lists. */
    suspend fun name(): String?
    suspend fun refresh() {}
    fun needsUploadApproval(): Boolean = false
    suspend fun uploadSummary() = UploadSummary(0, 0)
    suspend fun receiptPhotos(): Int = 0
    suspend fun failedChanges(): List<FailedChange> = emptyList()
    suspend fun retryChange(list: String, id: String, name: String?) {}
    suspend fun discardChange(list: String, id: String) {}
    suspend fun cancelUpload() {}
    suspend fun connected()
    suspend fun signOut(force: Boolean): Int
}

class AccountViewModel(private val connection: ConnectionClient, private val session: AccountSession, private val worker: CoroutineDispatcher = Dispatchers.IO) : ViewModel() {
    private val mutable = MutableStateFlow(AccountState())
    val state = mutable.asStateFlow()
    private var identityRefresh: Job? = null

    fun load() = work { reload() }
    fun field(value: String) = mutable.update { it.copy(origin = value.take(512), problem = null) }

    /** A scanned code or an opened link. Reading it never contacts a server. */
    fun scanned(text: String) = mutable.update { when (val scan = ConnectScan.read(text)) {
        is ConnectScan.Offer -> if (it.connection != null) it.copy(problem = AccountProblem.ALREADY) else it.copy(offer = scan, problem = null)
        is ConnectScan.Server -> if (it.connection != null) it.copy(problem = AccountProblem.ALREADY) else it.copy(origin = scan.origin, problem = null)
        ConnectScan.Outdated -> it.copy(problem = AccountProblem.OUTDATED)
        ConnectScan.Unknown -> it.copy(problem = AccountProblem.NOT_USUALS)
    } }
    fun dismissOffer() = mutable.update { it.copy(offer = null) }

    /** The web app already approved this offer, so the first poll completes the connection. */
    fun connectOffer() {
        val offer = state.value.offer ?: return
        work {
            connection.begin(offer.link)
            mutable.update { it.copy(offer = null) }
            complete()
        }
    }
    fun signInInBrowser() {
        val link = typedServer(state.value.origin)
        if (link == null) mutable.update { it.copy(problem = AccountProblem.ADDRESS) }
        else work { connection.begin(link); reload() }
    }
    /** Polled while a sign-in is waiting; quiet when nothing changed. */
    fun check() = work(quiet = true) { complete() }
    /** Also while another action runs: it may be the one the person wants to stop. */
    fun cancel() {
        mutable.update { it.copy(problem = null) }
        attempt { connection.cancel(); reload() }
    }

    fun prepareSignOut() = work {
        mutable.update { it.copy(receiptPhotos = session.receiptPhotos(), signOutReview = true) }
    }
    fun approveUpload() = work { session.connected(); mutable.update { it.copy(done = true) }; reload() }
    fun cancelUpload() = work { session.cancelUpload(); reload() }
    fun retryChange(change: FailedChange, name: String? = null) = work { session.retryChange(change.list, change.id, name); reload() }
    fun discardChange(change: FailedChange) = work { session.discardChange(change.list, change.id); reload() }
    fun signOut(force: Boolean) = work {
        val unsent = session.signOut(force)
        mutable.update { it.copy(unsent = unsent.takeIf { count -> count > 0 }, done = false, signOutReview = false) }
        reload()
    }
    fun keepSignedIn() = mutable.update { it.copy(unsent = null, signOutReview = false) }

    fun loadAi() = work(quiet = true) { mutable.update { it.copy(ai = connection.request<AiSettings>("GET", "/v1/ai/settings")) } }
    /** Also while another action runs, so switching the AI off is never ignored. */
    fun enableAi(enabled: Boolean) {
        val revision = state.value.ai?.revision
        attempt { connection.enableAi(enabled, revision); reload() }
    }

    private suspend fun complete() {
        val pending = connection.pending() ?: return
        if (!connection.expired(pending)) try { connection.finish() } catch (refused: RelayProblem) {
            // The server no longer knows this code. An answer that is not the server's own reads as unavailable.
            if (refused.status !in setOf(401, 404) || refused.code == "unavailable") throw refused
            giveUp(pending)
        }
        // The persisted grant stays inactive until this phone approves its initial upload.
        reload()
    }
    private fun giveUp(pending: PendingConnection) {
        if (connection.cancel(pending)) mutable.update { it.copy(problem = AccountProblem.EXPIRED_CODE) }
    }
    private suspend fun reload() {
        identityRefresh?.cancel()
        connection.pending()?.takeIf(connection::expired)?.let(::giveUp)
        publish()
        if (connection.current() != null) identityRefresh = viewModelScope.launch(worker) {
            try { session.refresh(); publish() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { }
        }
    }
    private suspend fun publish() {
        val saved = connection.current()
        val name = if (saved == null) null else session.name()
        val current = connection.current()
        val review = if (current != null && session.needsUploadApproval()) session.uploadSummary() else null
        val failures = session.failedChanges()
        mutable.update { it.copy(connection = current, connecting = connection.pending(), uploadReview = review, failedChanges = failures,
            expired = current == null && session.expired(),
            name = name.takeIf { current?.token == saved?.token && current?.origin == saved?.origin }) }
    }
    private fun work(quiet: Boolean = false, block: suspend () -> Unit) {
        if (state.value.busy) return
        if (!quiet) mutable.update { it.copy(busy = true, problem = null) }
        attempt(quiet) { try { block() } finally { if (!quiet) mutable.update { it.copy(busy = false) } } }
    }
    private fun attempt(quiet: Boolean = false, block: suspend () -> Unit) {
        viewModelScope.launch(worker) {
            try { block() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (problem: RelayProblem) { if (!quiet) mutable.update { it.copy(problem = when {
                problem.code == "offline" || problem.code == "unavailable" || problem.code == "rate_limited" -> AccountProblem.OFFLINE
                problem.status == 404 -> AccountProblem.EXPIRED_CODE
                problem.status == 426 -> AccountProblem.UPGRADE
                else -> AccountProblem.REFUSED
            }) } }
            catch (_: IllegalArgumentException) { if (!quiet) mutable.update { it.copy(problem = AccountProblem.NOT_USUALS) } }
            catch (_: Exception) { if (!quiet) mutable.update { it.copy(problem = AccountProblem.REFUSED) } }
        }
    }
}

/**
 * A server address as people type it: the scheme can be left out, and a keyboard may capitalise it. A pasted
 * connect code keeps everything after the server's name. Null when no server can have this address.
 */
internal fun typedServer(value: String): String? {
    val text = value.trim().let { if ("://" in it) it else "https://$it" }
    val end = text.indexOfAny(charArrayOf('/', '?', '#'), text.indexOf("://") + 3).takeIf { it >= 0 } ?: text.length
    val link = text.substring(0, end).lowercase(java.util.Locale.ROOT) + text.substring(end)
    return link.takeIf { ConnectCode.matches(it) || runCatching { serverOrigin(it) }.isSuccess }
}

/**
 * [expired] lists wait for the person to sign in again; [offer] waits for them to confirm the server it
 * names; [done] says a connection just completed; [unsent] is how many changes signing out would lose.
 */
data class AccountState(val origin: String = "", val connection: ServerConnection? = null, val connecting: PendingConnection? = null,
    val expired: Boolean = false, val name: String? = null, val offer: ConnectScan.Offer? = null, val done: Boolean = false, val unsent: Int? = null,
    val uploadReview: UploadSummary? = null, val receiptPhotos: Int = 0, val signOutReview: Boolean = false,
    val failedChanges: List<FailedChange> = emptyList(),
    val ai: AiSettings? = null, val busy: Boolean = false, val problem: AccountProblem? = null) {
    override fun toString() = "AccountState([redacted])"
}
enum class AccountProblem { NOT_USUALS, ADDRESS, OUTDATED, ALREADY, OFFLINE, EXPIRED_CODE, UPGRADE, REFUSED }

data class UploadSummary(val lists: Int, val archived: Int)
data class FailedChange(val list: String, val id: String, val listName: String, val name: String, val editable: Boolean)
