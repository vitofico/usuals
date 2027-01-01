package io.theficos.usuals

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import io.theficos.usuals.di.preferenceSharedNotifications
import io.theficos.usuals.sync.*
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only run on a disposable emulator with synthetic preferences. */
class NotificationPreviewDeviceTest {
    @Test fun postedNotificationShowsNamesAndKeepsThemOffTheLockScreen() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("notificationQa") == "synthetic")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val controller = preferenceSharedNotifications(context)
        val list = SharedList("synthetic-list", 1, "owner", Person("me", "Me"),
            listOf(Member("me", "Me", "owner"), Member("other", "Other", "editor")), Projection())
        val items = listOf("Milk", "Bread").associateWith { name ->
            Intent(name, list.id, "capture", buildJsonObject { put("name", name) })
        }
        try {
            controller.receive("synthetic", ListChanges("1", true, false, listOf(list), emptyList()), true)
            controller.configure(true)
            val at = System.currentTimeMillis() + 1000
            val update = list.copy(seq = 2, projection = Projection(seen = items), activity = items.keys.map {
                ListActivity(Wire.hash(it.toByteArray()), "items_added", 1, at)
            })
            controller.receive("synthetic", ListChanges("2", false, false, listOf(update), emptyList()), false)
            fun posted() = manager.activeNotifications.singleOrNull { it.tag == "shared-list:synthetic-list" }?.notification
            val deadline = android.os.SystemClock.elapsedRealtime() + 5000
            while (posted() == null && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(50)
            val notification = requireNotNull(posted())
            assertEquals(Notification.VISIBILITY_SECRET, notification.visibility)
            assertEquals(context.getString(R.string.notifications_added, "Milk, Bread"),
                notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        } finally { controller.bind(null) }
    }
}
