package io.theficos.usuals.di

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.R
import io.theficos.usuals.parse.ParsedItem
import io.theficos.usuals.testing.FakeAndroidKeyStore
import io.theficos.usuals.widget.ShoppingListWidget
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en")
class ListSyncWorkerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun start() { FakeAndroidKeyStore.setup(); ServiceLocator.reset(); ServiceLocator.init(context) }
    @After fun stop() = ServiceLocator.reset()

    /** WorkManager starts a process in which no screen and no watcher runs. */
    @Test fun aBackgroundSyncRedrawsTheWidget() {
        val widgets = AppWidgetManager.getInstance(context)
        val id = 12
        shadowOf(widgets).apply { setAllowedToBindAppWidgets(true); setAlwaysRecreateViewsDuringUpdate(true) }
        assertThat(widgets.bindAppWidgetIdIfAllowed(id, ComponentName(context, ShoppingListWidget::class.java))).isTrue()
        runBlocking { ServiceLocator.itemRepository.add(ParsedItem("Oat milk")) }
        val manager = try { WorkManager.getInstance(context) } catch (_: IllegalStateException) {
            WorkManager.initialize(context, Configuration.Builder().build()); WorkManager.getInstance(context)
        }
        val request = OneTimeWorkRequestBuilder<ListSyncWorker>().build()
        manager.enqueue(request).result.get(10, TimeUnit.SECONDS)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!manager.getWorkInfoById(request.id).get(10, TimeUnit.SECONDS)!!.state.isFinished && System.nanoTime() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20)
        }
        assertThat(shadowOf(widgets).getViewFor(id).findViewById<TextView>(R.id.widget_items).text.toString()).contains("Oat milk")
    }
}
