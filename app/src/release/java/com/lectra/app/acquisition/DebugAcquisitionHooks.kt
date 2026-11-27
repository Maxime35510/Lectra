package com.lectra.app.acquisition

import android.content.Context

/** Release builds: no simulated provider and no diagnostic probe exist. */
object DebugAcquisitionHooks {
    @Suppress("UNUSED_PARAMETER")
    fun simulated(context: Context): SimulatedCollaborate? = null

    @Suppress("UNUSED_PARAMETER")
    fun takeProbe(context: Context): Pair<String, String>? = null
}
