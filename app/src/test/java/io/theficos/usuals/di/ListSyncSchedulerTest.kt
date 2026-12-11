package io.theficos.usuals.di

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
}
