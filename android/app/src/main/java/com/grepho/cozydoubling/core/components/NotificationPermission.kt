package com.grepho.cozydoubling.core.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * Whether the phone lets Cozy Doubling show notifications at all. Re-checked on every resume, so
 * coming back from the phone's settings updates any "notifications are off" banner at once.
 */
@Composable
fun NotificationsEnabledEffect(onChanged: (Boolean) -> Unit) {
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        onChanged(NotificationManagerCompat.from(context).areNotificationsEnabled())
        onPauseOrDispose { }
    }
}

/** A permission result faster than this means no prompt was shown (a person can't answer that fast). */
private const val PROMPT_SKIPPED_WITHIN_MS = 600L

/** Opens the phone's notification settings for this app (its channels, sound, vibration). */
fun openAppNotificationSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
    }
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        e.printStackTrace()
    }
}

/**
 * The "Turn on" action shared by the home banner and Settings. On Android 13+ it asks for the
 * permission. Android skips its prompt once notifications were refused for good and answers "no"
 * at once: only then does it open the app's notification settings, so a "no" typed into the
 * prompt is respected. Older Android has no prompt, so it opens the settings directly.
 */
@Composable
fun rememberTurnOnNotifications(onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    var askedAtMs by remember { mutableLongStateOf(0L) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onResult(granted)
        val promptWasSkipped = System.currentTimeMillis() - askedAtMs < PROMPT_SKIPPED_WITHIN_MS
        if (!granted && promptWasSkipped) openAppNotificationSettings(context)
    }
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askedAtMs = System.currentTimeMillis()
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openAppNotificationSettings(context)
        }
    }
}
