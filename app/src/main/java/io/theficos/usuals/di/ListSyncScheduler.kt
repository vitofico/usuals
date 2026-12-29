package io.theficos.usuals.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.work.*
import io.theficos.usuals.ui.list.SyncStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import java.util.concurrent.TimeUnit

/**
 * When [ListSync] runs while signed in: 2 s after a local change, in a waiting loop while the app is
 * visible, and every 15 minutes in the background. Failures back off, until the connection comes back, and keep the outbox.
 */
class ListSyncScheduler(private val context: Context, private val sync: ListSync, private val outgoing: Flow<List<String>>) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private var started = false
    private var foreground: Job? = null

    @OptIn(FlowPreview::class)
    @Synchronized fun start() {
        if (started) return
        started = true
        // Work queued by the household relay names a worker that no longer exists.
        WorkManager.getInstance(context).run { cancelUniqueWork("shared-periodic"); cancelUniqueWork("shared-outbox") }
        scope.launch { outgoing.newOutgoingChanges().debounce(2000).collect { if (sync.account.value != null) request() } }
        scope.launch { sync.account.map { it != null }.distinctUntilChanged().collect { signedIn ->
            val work = WorkManager.getInstance(context)
            if (signedIn) work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ListSyncWorker>(15, TimeUnit.MINUTES).setConstraints(network).build())
            else { work.cancelUniqueWork(PERIODIC); work.cancelUniqueWork(NOW) }
        } }
    }
    /** Keeps one network-constrained drain. Replacing also covers an edit arriving as a drain finishes. */
    fun request() {
        enqueueListSync(WorkManager.getInstance(context), network)
    }
    @Synchronized fun foreground(visible: Boolean) {
        start()
        if (!visible) { foreground?.cancel(); foreground = null; return }
        if (foreground?.isActive == true) return
        foreground = scope.launch {
            sync.account.map { it?.token }.distinctUntilChanged().collectLatest { token ->
                if (token == null) return@collectLatest
                coroutineScope {
                    val connections = networkConnections(context).stateIn(this, SharingStarted.Eagerly, 0)
                    sync.push()
                    pullWhileVisible(connections) { sync.pull(wait = 25) }
                    coroutineContext.cancelChildren()
                }
            }
        }
    }
    override fun close() { scope.cancel() }

    private companion object {
        const val NOW = "lists-sync"
        const val PERIODIC = "lists-periodic"
    }
}

class ListSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        ServiceLocator.init(applicationContext)
        if (ServiceLocator.listSync.sync() == SyncStatus.OFFLINE) return Result.retry()
        // Nothing else redraws the widget in a process that WorkManager started.
        try { ServiceLocator.widgetUpdater.refresh() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }
        return Result.success()
    }
}

/** Repeats [pull] until the server wants the person to act. A failure waits longer each time, or until [connections] changes. */
internal suspend fun pullWhileVisible(connections: StateFlow<Int>, pull: suspend () -> SyncStatus) {
    var wait = 1000L
    while (true) {
        // Read before the attempt, so a connection that returns while it fails is not missed.
        val seen = connections.value
        when (pull()) {
            SyncStatus.SYNCED, SyncStatus.CAPACITY -> wait = 1000
            SyncStatus.SIGN_IN, SyncStatus.UPGRADE -> return
            SyncStatus.OFFLINE -> {
                val connected = withTimeoutOrNull(wait + kotlin.random.Random.nextLong(wait / 4 + 1)) { connections.first { it != seen } }
                wait = if (connected != null) 1000 else (wait * 2).coerceAtMost(60_000)
            }
        }
    }
}

/** Counts how often the phone got a working default network; the one it already has counts once. */
internal fun networkConnections(context: Context): Flow<Int> = callbackFlow {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val callback = object : ConnectivityManager.NetworkCallback() {
        private var working: Network? = null
        private var count = 0
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) onLost(network)
            else if (network != working) { working = network; trySend(++count) }
        }
        override fun onLost(network: Network) { if (network == working) working = null }
    }
    // Android refuses callbacks past a limit per app; the timed attempts still run then.
    val registered = runCatching { manager.registerDefaultNetworkCallback(callback) }.isSuccess
    awaitClose { if (registered) manager.unregisterNetworkCallback(callback) }
}

/** Acknowledgements remove queue entries; only newly queued identities schedule another drain. */
internal fun Flow<List<String>>.newOutgoingChanges(): Flow<Unit> = flow {
    var previous = emptySet<String>()
    collect { values ->
        val current = values.toSet()
        val added = current.any { it !in previous }
        previous = current
        if (added) emit(Unit)
    }
}

internal fun enqueueListSync(work: WorkManager, network: Constraints): Operation =
    work.enqueueUniqueWork("lists-sync", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ListSyncWorker>()
        .setConstraints(network).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
