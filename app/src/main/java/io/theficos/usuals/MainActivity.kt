package io.theficos.usuals

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.theficos.usuals.di.ServiceLocator
import io.theficos.usuals.widget.EXTRA_LIST_ID
import io.theficos.usuals.widget.EXTRA_OPEN_LIST
import io.theficos.usuals.ui.theme.BackgroundStyle
import io.theficos.usuals.ui.theme.UsualsTheme
import io.theficos.usuals.ui.theme.preparePaperGrain

/**
 * The only activity.
 *
 * It does three things: build the object graph once, hand the Compose tree the
 * theme, and turn a share-sheet intent into text the list can swallow. Anything
 * else that looks like it belongs here belongs in a composable or in the
 * service locator.
 */
class MainActivity : ComponentActivity() {

    /**
     * Text shared into the app, waiting to be turned into items.
     *
     * Held as state rather than read from the intent inside the composition,
     * because the same activity instance can be handed a second share while it
     * is already running. `onNewIntent` sets this again and the list picks it
     * up.
     */
    private var sharedText by mutableStateOf<String?>(null)
    private var openListRequest by mutableStateOf(0)
    private var sharedFile by mutableStateOf<String?>(null)
    private var requestTyping by mutableStateOf(false)

    private fun receive(intent: Intent, savedInstanceState: Bundle? = null) {
        sharedText = pendingShare(intent, savedInstanceState)
        sharedFile = sharedFileOf(intent)
        intent.getStringExtra(EXTRA_LIST_ID)?.let { list ->
            // A list that was removed or archived since keeps the current selection.
            lifecycleScope.launch(Dispatchers.IO) { runCatching { ServiceLocator.listRepository.select(list) } }
        }
        requestTyping = intent.action == ACTION_TYPE
        if (requestTyping || sharedFile != null || sharedText != null || intent.getBooleanExtra(EXTRA_OPEN_LIST, false)) openListRequest++
    }

    private fun installCaptureShortcut() {
        val manager = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
        val label = getString(R.string.capture_shortcut)
        if (manager.dynamicShortcuts.any { it.id == ACTION_TYPE && it.shortLabel == label }) return
        val shortcut = android.content.pm.ShortcutInfo.Builder(this, ACTION_TYPE)
            .setShortLabel(label)
            .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher))
            .setIntent(Intent(this, MainActivity::class.java).setAction(ACTION_TYPE))
            .build()
        manager.addDynamicShortcuts(listOf(shortcut))
    }

    /**
     * Whether the share currently attached to this activity has already become
     * items.
     *
     * This is the flag that stops a rotation from adding the same recipe twice,
     * and it has to be saved rather than merely remembered. `getIntent()` keeps
     * returning the `ACTION_SEND` intent for as long as the task lives, so
     * every recreation runs `onCreate` again with that same intent in hand: a
     * rotation, a dark-mode or locale or font-size change, a split-screen
     * resize, or a restore from Recents after the process was killed. Reading
     * it again re-parses it, and the repository merges by normalized name and
     * sums the quantities, so "2 litros de leche" quietly becomes four litres
     * and the wrong number is what the shopper reads at the shelf.
     *
     * Clearing the intent instead would fix the rotation and miss the process
     * death, because the system re-parcels its own copy and the local mutation
     * is lost. A flag in the saved state covers both, and it is carried rather
     * than assumed: a recreation that happens before the list has swallowed the
     * text still ingests it, exactly once.
     *
     * Reopening the finished app from Recents delivers the first intent again
     * without any saved state, so that share counts as consumed too.
     */
    private var shareConsumed: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ServiceLocator.init(applicationContext)
        if (ServiceLocator.themePreferences.backgroundStyle.value == BackgroundStyle.ARTWORK) lifecycleScope.launch(Dispatchers.Default) { preparePaperGrain() }
        ServiceLocator.widgetUpdater.start()
        lifecycleScope.launch(Dispatchers.IO) { runCatching { ServiceLocator.reminders.reconcile() } }
        shareConsumed = shareConsumedIn(intent, savedInstanceState)
        if (!shareConsumed && (savedInstanceState == null || intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_VIEW)) receive(intent, savedInstanceState)
        lifecycleScope.launch(Dispatchers.IO) { runCatching { installCaptureShortcut() } }
        setContent {
            val palette by ServiceLocator.themePreferences.palette.collectAsStateWithLifecycle()
            val backgroundStyle by ServiceLocator.themePreferences.backgroundStyle.collectAsStateWithLifecycle()
            val tutorialCompleted by ServiceLocator.tutorialPreferences.completed.collectAsStateWithLifecycle()
            UsualsTheme(palette = palette, backgroundStyle = backgroundStyle) {
                val background = MaterialTheme.colorScheme.background
                SideEffect { syncSystemBars(background) }
                UsualsApp(
                    palette = palette,
                    onPaletteChange = ServiceLocator.themePreferences::select,
                    backgroundStyle = backgroundStyle,
                    onBackgroundStyleChange = ServiceLocator.themePreferences::selectBackground,
                    rowFacts = ServiceLocator.rowFactsStore,
                    showTutorial = !tutorialCompleted && allowsTutorial(intent) && sharedText == null && openListRequest == 0,
                    onTutorialFinished = ServiceLocator.tutorialPreferences::complete,
                    sharedText = sharedText,
                    sharedFile = sharedFile,
                    requestTyping = requestTyping,
                    openListRequest = openListRequest,
                    onSharedTextConsumed = {
                        shareConsumed = true
                        sharedText = null
                        sharedFile = null
                        requestTyping = false
                    },
                )
            }
        }
    }

    /**
     * Draws behind the system bars on every Android version, as Android 15 and
     * later insist on, and lets each screen pad itself by their insets.
     *
     * The bars are scrims in the palette's background colour. Older versions
     * paint them; newer ones keep them transparent over the same colour. Icon
     * contrast follows the palette rather than the system night mode, because a
     * palette can be dark on a phone in light mode.
     */
    private fun syncSystemBars(background: Color) {
        val argb = background.toArgb()
        window.setBackgroundDrawable(ColorDrawable(argb))
        // Android 8.0 cannot draw dark navigation icons, so a light palette gets a black bar there.
        val style = if (background.luminance() > 0.5f) SystemBarStyle.light(argb, android.graphics.Color.BLACK) else SystemBarStyle.dark(argb)
        enableEdgeToEdge(style, style)
    }

    override fun onStart() {
        super.onStart()
        ServiceLocator.sharedNotifications.foreground(true)
        ServiceLocator.listSyncScheduler.foreground(true)
    }
    override fun onStop() {
        ServiceLocator.listSyncScheduler.foreground(false)
        ServiceLocator.sharedNotifications.foreground(false)
        super.onStop()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // A second share is a new one, whatever became of the first.
        shareConsumed = false
        receive(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHARE_CONSUMED, shareConsumed)
    }
}

internal const val ACTION_TYPE = "io.theficos.usuals.ADD_ITEM"

internal fun sharedFileOf(intent: Intent): String? {
    if (intent.action != Intent.ACTION_SEND || intent.type !in setOf("text/plain", "text/markdown", "text/x-markdown") ||
        sharedTextOf(intent) != null || intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return null
    val uri = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java)
        ?: intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
    return uri?.takeIf { it.scheme == "content" }?.toString()
}

internal const val STATE_SHARE_CONSUMED = "share_consumed"

// The original entry intent survives recreation even after its text is consumed.
internal fun allowsTutorial(intent: Intent?): Boolean =
    intent?.action != Intent.ACTION_SEND && intent?.action != Intent.ACTION_VIEW && intent?.action != ACTION_TYPE &&
        intent?.getBooleanExtra(EXTRA_OPEN_LIST, false) != true

/**
 * What a fresh `onCreate` should hand to the list.
 *
 * The whole share-once rule in one expression, kept out of the activity so it
 * can be read and tested without one: a recreation that carries "already
 * consumed" ingests nothing, and everything else reads the intent.
 */
internal fun pendingShare(intent: Intent?, savedInstanceState: Bundle?): String? =
    if (shareConsumedIn(intent, savedInstanceState)) null else sharedTextOf(intent)

/** True for a recreation after the list swallowed the share, and for a new activity that Recents gave the task's first intent. */
internal fun shareConsumedIn(intent: Intent?, savedInstanceState: Bundle?): Boolean =
    if (savedInstanceState != null) savedInstanceState.getBoolean(STATE_SHARE_CONSUMED)
    else intent != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0

/**
 * Text shared in, or null. Plain text and Markdown enter import review.
 */
internal fun sharedTextOf(intent: Intent?): String? =
    if (intent?.action == Intent.ACTION_SEND && intent.type in setOf("text/plain", "text/markdown", "text/x-markdown")) {
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
    } else if (intent?.action == Intent.ACTION_VIEW && intent.data?.scheme == "usuals" && intent.data?.host in setOf("connect", "connected")) {
        intent.dataString
    } else {
        null
    }
