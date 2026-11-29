package com.lectra.app.web

import android.content.Context

/** Release builds: no session diagnostic, fixture or isolation test exists. */
object DebugSessionHooks {
    @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
    suspend fun onStart(context: Context) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun reportIfRequested(context: Context) = Unit
}
