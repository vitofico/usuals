package io.theficos.usuals.ui.notifications

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import io.theficos.usuals.R
import io.theficos.usuals.ui.components.opens
import io.theficos.usuals.ui.components.SwitchRow
import io.theficos.usuals.ui.components.announced
import io.theficos.usuals.ui.components.canNotify
import io.theficos.usuals.ui.shopping.ReminderController
import io.theficos.usuals.ui.shopping.ReminderSheet
import io.theficos.usuals.di.SHARED_LIST_CHANNEL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun NotificationsPanel(controller: SharedNotifications, reminders: ReminderController?) {
    val settings by controller.state.collectAsStateWithLifecycle()
    val available by controller.available.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var denied by remember { mutableStateOf(false) }
    var deliverable by remember { mutableStateOf(context.canNotify(SHARED_LIST_CHANNEL)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        deliverable = context.canNotify(SHARED_LIST_CHANNEL)
        if (deliverable) denied = false
    }
    var failed by remember { mutableStateOf(false) }
    var settingsFailed by remember { mutableStateOf(false) }
    var reminderOpen by remember { mutableStateOf(false) }
    var permissionAccount by remember { mutableStateOf<String?>(null) }
    fun save(enabled: Boolean? = null, items: Boolean? = null, shops: Boolean? = null, account: String? = controller.account()) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { controller.configure(enabled, items, shops, account) }
                failed = false
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        deliverable = context.canNotify(SHARED_LIST_CHANNEL)
        if (granted) save(true, account = permissionAccount)
    }
    Text(stringResource(R.string.notifications_help))
    if (!available) Text(stringResource(R.string.notifications_sign_in))
    SwitchRow(stringResource(R.string.notifications_shared), settings.enabled, enabled = available, onChange = { enabled ->
        denied = false
        if (!enabled) save(false)
        else if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            { permissionAccount = controller.account(); permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        else if (!context.canNotify(SHARED_LIST_CHANNEL)) denied = true
        else save(true)
    })
    SwitchRow(stringResource(R.string.notifications_items), settings.itemsAdded, { save(items = it) }, available && settings.enabled)
    SwitchRow(stringResource(R.string.notifications_shops), settings.shopsFinished, { save(shops = it) }, available && settings.enabled)
    if (denied || settings.enabled && !deliverable) Text(stringResource(R.string.reminder_permission), Modifier.announced())
    TextButton(onClick = {
        settingsFailed = !opens { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
    }) {
        Text(stringResource(R.string.reminder_notification_settings))
    }
    if (settingsFailed) Text(stringResource(R.string.reminder_settings_failed), Modifier.announced(), color = MaterialTheme.colorScheme.error)
    if (failed) Text(stringResource(R.string.reminder_failed), Modifier.announced(), color = MaterialTheme.colorScheme.error)
    reminders?.let { TextButton(onClick = { reminderOpen = true }) { Text(stringResource(R.string.reminder_title)) } }
    if (reminderOpen) reminders?.let { ReminderSheet(it) { reminderOpen = false } }
}
