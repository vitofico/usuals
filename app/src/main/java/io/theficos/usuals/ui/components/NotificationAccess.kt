package io.theficos.usuals.ui.components

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** True when the person silenced [channel] itself. A channel that was never created blocks nothing. */
internal fun Context.channelBlocked(channel: String): Boolean =
    getSystemService(NotificationManager::class.java).getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE

/** Whether Android would show a notification sent to [channel] now. */
internal fun Context.canNotify(channel: String): Boolean = NotificationManagerCompat.from(this).areNotificationsEnabled() &&
    (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
    !channelBlocked(channel)
