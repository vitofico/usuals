package io.theficos.usuals.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import io.theficos.usuals.di.ServiceLocator
import kotlinx.coroutines.*

const val EXTRA_OPEN_LIST = "io.theficos.usuals.OPEN_LIST"
/** The list to select on opening; without it the app shows the one that was last open. */
const val EXTRA_LIST_ID = "io.theficos.usuals.LIST_ID"

class ShoppingListWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ServiceLocator.init(context)
                ServiceLocator.widgetUpdater.start()
                ServiceLocator.widgetUpdater.refresh()
            } catch (_: Exception) {
                // Keep the last rendered list if local storage cannot be read.
            } finally { pending?.finish() }
        }
    }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        onUpdate(context, manager, intArrayOf(id))
    }
    override fun onDisabled(context: Context) {
        ServiceLocator.init(context)
        ServiceLocator.widgetUpdater.stop()
    }
}
