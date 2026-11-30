package com.lectra.app.ui.notifications

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.lectra.app.notifications.Notifier

/**
 * Whether Android lets Lectra show notifications, and the action that asks
 * for it (POST_NOTIFICATIONS, Android 13+). Asked only when the student taps
 * Allow, never at launch; when Android no longer shows its prompt, Lectra's
 * page of the system settings opens instead.
 */
@Composable
fun rememberNotificationPermission(): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(Notifier.canNotify(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        // Checked again when the student comes back from Android's settings.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { allowed = Notifier.canNotify(context) }
    }
    var askedAt by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        // Refused at once: Android did not show its prompt (refused twice before), so its settings page opens.
        if (!granted && android.os.SystemClock.elapsedRealtime() - askedAt < 600) {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
    return allowed to {
        if (Build.VERSION.SDK_INT >= 33) {
            askedAt = android.os.SystemClock.elapsedRealtime()
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
}
