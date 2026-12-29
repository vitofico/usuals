package io.theficos.usuals.di

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import androidx.core.content.res.ResourcesCompat
import io.theficos.usuals.MainActivity
import io.theficos.usuals.R
import io.theficos.usuals.data.local.ItemRepository
import io.theficos.usuals.model.Item
import io.theficos.usuals.ui.list.ListDirectoryStore
import io.theficos.usuals.data.local.HistoryDao
import io.theficos.usuals.ui.shopping.ShoppingToolsStore
import io.theficos.usuals.ui.shopping.deferredItems
import io.theficos.usuals.ui.list.formatQuantity
import io.theficos.usuals.widget.ShoppingListWidget
import io.theficos.usuals.widget.EXTRA_OPEN_LIST
import io.theficos.usuals.ui.theme.AppPalette
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen

class WidgetUpdater(private val context: Context, private val items: ItemRepository, private val themes: ThemePreferences,
    private val directory: ListDirectoryStore, private val history: HistoryDao, private val tools: ShoppingToolsStore) {
    private suspend fun visibleRows(scope: String): List<Item> {
        val rows = if (scope.isBlank()) items.items() else items.items(scope)
        val saved = tools.state.value.deferred[scope] ?: return rows
        return rows.filterNot(deferredItems(saved, history.trips(scope).map { it.id }))
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watcher: Job? = null
    private fun ids(): IntArray = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, ShoppingListWidget::class.java))
    @Synchronized fun start() {
        if (watcher?.isActive == true || ids().isEmpty()) return
        watcher = scope.launch {
            val changes = history.observeShoppingInvalidations(androidx.sqlite.db.SimpleSQLiteQuery("SELECT 1"))
            combine(changes, directory.observe(), themes.palette, tools.state) { _, lists, palette, _ ->
                // Read the named scope explicitly so a selection change cannot label another list's rows.
                val rows = visibleRows(lists.selected)
                refresh(rows, palette, lists.lists.firstOrNull { it.id == lists.selected }?.name)
            }.retryWhen { failure, _ ->
                if (failure is CancellationException) throw failure
                refresh(null, themes.palette.value, null)
                delay(2_000)
                true
            }.collect { }
        }
    }
    @Synchronized fun stop() { watcher?.cancel(); watcher = null }
    fun close() { scope.cancel() }
    suspend fun refresh() {
        if (ids().isEmpty()) return
        try {
            val lists = directory.observe().first()
            val rows = visibleRows(lists.selected)
            refresh(rows, themes.palette.value, lists.lists.firstOrNull { it.id == lists.selected }?.name)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { refresh(null, themes.palette.value, null) }
    }
    private fun refresh(rows: List<Item>?, palette: AppPalette, name: String?) {
        val manager = AppWidgetManager.getInstance(context)
        val pending = rows?.filterNot { it.checked }
        val layout = when (palette) {
            AppPalette.AUBERGINE -> R.layout.shopping_widget_aubergine
            AppPalette.PLUM -> R.layout.shopping_widget
            AppPalette.GROVE -> R.layout.shopping_widget_grove
            AppPalette.TIDE -> R.layout.shopping_widget_tide
            AppPalette.AEGEAN -> R.layout.shopping_widget_aegean
        }
        val intent = Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_LIST, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        for (id in ids()) {
            val options = manager.getAppWidgetOptions(id)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 220)
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 180)
            val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
            val lineBudget = widgetLineBudget(height, fontScale)
            val lines = mutableListOf<String>()
            if (pending != null) {
                val available = pending.map { row -> context.getString(R.string.widget_item, row.name,
                    row.quantity?.let { formatQuantity(context, it) }.orEmpty()).trim() }
                val visible = widgetVisibleCount(available.size, lineBudget)
                val paint = TextPaint().apply {
                    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, context.resources.displayMetrics)
                    typeface = ResourcesCompat.getFont(context, R.font.manrope)
                }
                val lineWidth = ((width - 32) * context.resources.displayMetrics.density).coerceAtLeast(1f)
                lines += available.take(visible).map { TextUtils.ellipsize(it.replace('\n', ' '), paint, lineWidth, TextUtils.TruncateAt.END).toString() }
                if (pending.size > visible) lines += context.resources.getQuantityString(R.plurals.widget_more, pending.size - visible, pending.size - visible)
            }
            val views = RemoteViews(context.packageName, layout)
            views.setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, if (height < 200) 18f else 24f)
            views.setTextViewText(R.id.widget_title, name?.takeIf { it.isNotBlank() } ?: context.getString(R.string.household_fallback_name))
            views.setTextViewText(R.id.widget_items, when {
                pending == null -> context.getString(R.string.widget_unavailable)
                pending.isEmpty() -> context.getString(R.string.widget_empty)
                else -> lines.joinToString("\n")
            })
            views.setViewVisibility(R.id.widget_items, if (lineBudget == 0 && pending != null) View.GONE else View.VISIBLE)
            views.setTextViewText(R.id.widget_count, if (pending == null) context.getString(R.string.widget_unavailable) else
                context.resources.getQuantityString(R.plurals.widget_count, pending.size, pending.size))
            views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(id, views)
        }
    }
}

internal fun widgetLineBudget(height: Int, fontScale: Float): Int = ((height - 32 - 84 * fontScale) / (20 * fontScale)).toInt().coerceIn(0, 12)
internal fun widgetVisibleCount(total: Int, budget: Int): Int =
    if (total <= budget) total else (budget - 1).coerceAtLeast(0)
