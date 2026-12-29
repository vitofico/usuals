package io.theficos.usuals.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.theficos.usuals.R

private fun Context.cameraAllowed() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** Whether the camera may be used. Read again when the person returns, as they may have changed it in Android settings. */
@Composable
internal fun rememberCameraAllowed(): MutableState<Boolean> {
    val context = LocalContext.current
    val allowed = remember { mutableStateOf(context.cameraAllowed()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed.value = context.cameraAllowed() }
    return allowed
}

/** Shown after a refusal instead of asking again: a mistaken "no" can still be undone in Android settings. */
@Composable
internal fun CameraRefused() = AccessRefused(R.string.camera_refused)

/** What is refused, and the way to the app's settings. */
@Composable
internal fun AccessRefused(@StringRes message: Int) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = {
            failed = !opens { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
        }) { Text(stringResource(R.string.app_settings_open)) }
        if (failed) Text(stringResource(R.string.app_settings_failed), color = MaterialTheme.colorScheme.error)
    }
}
