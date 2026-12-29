@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package io.theficos.usuals.ui.shopping

import android.Manifest
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.theficos.usuals.R
import io.theficos.usuals.di.REMINDER_CHANNEL
import io.theficos.usuals.ui.components.opens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.format.TextStyle

@Composable
fun ReminderSheet(controller: ReminderController, onDismiss: () -> Unit) {
    val settings by controller.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    var day by rememberSaveable(settings.day) { mutableIntStateOf(settings.day) }
    var hour by rememberSaveable(settings.hour) { mutableIntStateOf(settings.hour) }
    var minute by rememberSaveable(settings.minute) { mutableIntStateOf(settings.minute) }
    var chooseDay by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var settingsFailed by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    fun channelBlocked() = context.getSystemService(NotificationManager::class.java)
        .getNotificationChannel(REMINDER_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
    fun notificationAccess(): Boolean {
        return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) &&
            !channelBlocked()
    }
    var deliverable by remember { mutableStateOf(notificationAccess()) }
    DisposableEffect(owner, context) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) { deliverable = notificationAccess(); denied = !deliverable } }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    fun save(enabled: Boolean) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { controller.configure(enabled, day, hour, minute) }
                failed = false
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        deliverable = granted && notificationAccess()
        denied = !deliverable
        if (deliverable) save(true)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.reminder_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.reminder_help))
            if (settings.unavailable) Text(stringResource(R.string.shopping_preferences_unavailable))
            else {
                Text(stringResource(if (settings.enabled && !deliverable) R.string.reminder_blocked else if (settings.enabled) R.string.reminder_on else R.string.reminder_off), style = MaterialTheme.typography.titleMedium)
                Box {
                    OutlinedButton(onClick = { chooseDay = true }) { Text(DayOfWeek.of(day).getDisplayName(TextStyle.FULL, locale)) }
                    DropdownMenu(expanded = chooseDay, onDismissRequest = { chooseDay = false }) {
                        DayOfWeek.entries.forEach { value -> DropdownMenuItem(text = { Text(value.getDisplayName(TextStyle.FULL, locale)) },
                            onClick = { day = value.value; chooseDay = false }) }
                    }
                }
                OutlinedButton(onClick = { TimePickerDialog(context, { _, h, m -> hour = h; minute = m }, hour, minute,
                    android.text.format.DateFormat.is24HourFormat(context)).show() }) {
                    Text(android.text.format.DateFormat.getTimeFormat(context).format(java.util.Calendar.getInstance().apply {
                        set(java.util.Calendar.HOUR_OF_DAY, hour); set(java.util.Calendar.MINUTE, minute)
                    }.time))
                }
                Button(onClick = {
                    if (Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else if (!notificationAccess()) { deliverable = false; denied = true }
                    else save(true)
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(if (settings.enabled) R.string.reminder_save else R.string.reminder_enable)) }
                if (settings.enabled) {
                    val planned = settings
                    val next = java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM,
                        java.time.format.FormatStyle.SHORT).withLocale(locale).withZone(java.time.ZoneId.of(planned.zoneId))
                        .format(java.time.Instant.ofEpochMilli(planned.nextAt))
                    Text(stringResource(R.string.reminder_next_date, next))
                    TextButton(onClick = {
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { controller.skipNext(planned) }
                                failed = false
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (_: Exception) { failed = true }
                        }
                    }) { Text(stringResource(R.string.reminder_skip_one)) }
                    TextButton(onClick = { save(false) }) { Text(stringResource(R.string.reminder_disable)) }
                }
                if (denied || settings.enabled && !deliverable) {
                    Text(stringResource(R.string.reminder_permission))
                    TextButton(onClick = {
                        val action = if (channelBlocked()) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS
                        settingsFailed = !opens { context.startActivity(Intent(action)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, REMINDER_CHANNEL)) }
                    }) {
                        Text(stringResource(R.string.reminder_notification_settings))
                    }
                    if (settingsFailed) Text(stringResource(R.string.reminder_settings_failed), color = MaterialTheme.colorScheme.error)
                }
                if (failed) Text(stringResource(R.string.reminder_failed), color = MaterialTheme.colorScheme.error)
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.shopping_close)) }
        }
    }
}
