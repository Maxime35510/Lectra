package com.lectra.app.notifications

import android.content.Context

/** Release builds: no test trigger exists. */
object DebugNotificationHooks {
    @Suppress("UNUSED_PARAMETER")
    fun takeRecordingCheck(context: Context, institutionId: String) = Unit
}
