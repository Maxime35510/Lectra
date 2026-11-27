package com.lectra.app.web

import android.content.Context

/** Release builds: no session diagnostic exists. */
object DebugSessionHooks {
    @Suppress("UNUSED_PARAMETER")
    fun reportIfRequested(context: Context) = Unit
}
