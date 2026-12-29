package io.theficos.usuals.di

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.testing.FakeAndroidKeyStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Refused matches are stored per list, so they have to follow what happens to the list. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PreferenceCaptureMatchMemoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stored get() = context.getSharedPreferences("capture_matches", Context.MODE_PRIVATE).all.keys

    @Before fun start() { FakeAndroidKeyStore.setup(); ServiceLocator.reset(); ServiceLocator.init(context) }
    @After fun stop() = ServiceLocator.reset()

    @Test fun signingOutForgetsRefusedMatches() = runTest {
        ServiceLocator.captureMatchMemory.decline("home", "milk", "oat milk")
        assertThat(stored).isNotEmpty()
        ServiceLocator.listSync.signOut(force = true)
        assertThat(stored).isEmpty()
    }

    @Test fun refusedMatchesFollowAListToItsNewIdAndEndWithIt() {
        ServiceLocator.captureMatchMemory.decline("home", "milk", "oat milk")
        val memory = ServiceLocator.captureMatchMemory
        memory.remap("home", "uploaded")
        assertThat(stored).containsExactly("uploaded")
        assertThat(memory.declined("uploaded", "milk", "oat milk")).isTrue()
        memory.retain(setOf("another"))
        assertThat(stored).isEmpty()
    }
}
