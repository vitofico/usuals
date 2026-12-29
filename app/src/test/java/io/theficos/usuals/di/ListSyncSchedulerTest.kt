package io.theficos.usuals.di

import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetwork
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.awaitCancellation
import io.theficos.usuals.ui.list.SyncStatus
import android.net.NetworkCapabilities
import android.content.Context
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.WorkManager
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ListSyncSchedulerTest {
    @Test fun aHundredOfflineBurstsKeepOnePendingDrainAndTheFinalBurstReplacesIt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        shadowOf(context.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        val manager = try { WorkManager.getInstance(context) } catch (_: IllegalStateException) {
            WorkManager.initialize(context, Configuration.Builder().build())
            WorkManager.getInstance(context)
        }
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        try {
            repeat(100) {
                enqueueListSync(manager, constraints).result.get(10, TimeUnit.SECONDS)
                val pending = manager.getWorkInfosForUniqueWork("lists-sync").get(10, TimeUnit.SECONDS).filter { !it.state.isFinished }
                assertThat(pending).hasSize(1)
            }
            val before = manager.getWorkInfosForUniqueWork("lists-sync").get().single { !it.state.isFinished }.id
            enqueueListSync(manager, constraints).result.get(10, TimeUnit.SECONDS)
            val after = manager.getWorkInfosForUniqueWork("lists-sync").get().filter { !it.state.isFinished }
            assertThat(after).hasSize(1)
            assertThat(after.single().id).isNotEqualTo(before)
        } finally { manager.cancelUniqueWork("lists-sync").result.get(10, TimeUnit.SECONDS) }
    }

    @Test fun acknowledgingOrRejectingRowsDoesNotCancelTheDrainAgain() = runTest {
        val changes = listOf(emptyList(), listOf("a"), listOf("a", "b"), listOf("b"), emptyList(), listOf("c"))
        assertThat(changes.asFlow().newOutgoingChanges().toList()).hasSize(3)
    }

    @Test fun aReturningConnectionPullsAtOnceInsteadOfWaitingOutTheBackoff() = runTest {
        val connections = MutableStateFlow(1)
        var online = false
        val pulls = mutableListOf<Long>()
        val loop = backgroundScope.launch {
            pullWhileVisible(connections) {
                pulls += testScheduler.currentTime
                if (online) awaitCancellation() else SyncStatus.OFFLINE
            }
        }
        advanceTimeBy(20_000); runCurrent()
        val failures = pulls.size
        // Backing off: about 1, 2, 4 and 8 seconds, never one attempt after the other.
        assertThat(failures).isIn(4..6)
        online = true
        connections.value++; runCurrent()
        assertThat(pulls).hasSize(failures + 1)
        assertThat(pulls.last()).isEqualTo(20_000)
        loop.cancel()
    }

    @Test fun pullingStopsWhenThePersonHasToSignIn() = runTest {
        var pulls = 0
        pullWhileVisible(MutableStateFlow(0)) { pulls++; SyncStatus.SIGN_IN }
        assertThat(pulls).isEqualTo(1)
    }

    @Test fun onlyANetworkThatStartsWorkingCountsAsAConnection() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = shadowOf(context.getSystemService(ConnectivityManager::class.java))
        val counts = mutableListOf<Int>()
        val watching = launch(UnconfinedTestDispatcher(testScheduler)) { networkConnections(context).collect { counts += it } }
        val callback = manager.networkCallbacks.single()
        val network = ShadowNetwork.newInstance(7)
        fun capabilities(works: Boolean) = ShadowNetworkCapabilities.newInstance().also {
            if (works) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        callback.onCapabilitiesChanged(network, capabilities(false))
        assertThat(counts).isEmpty()
        callback.onCapabilitiesChanged(network, capabilities(true))
        callback.onCapabilitiesChanged(network, capabilities(true))
        assertThat(counts).containsExactly(1)
        callback.onLost(network)
        callback.onCapabilitiesChanged(network, capabilities(true))
        assertThat(counts).containsExactly(1, 2).inOrder()
        watching.cancelAndJoin()
        assertThat(manager.networkCallbacks).isEmpty()
    }
}
