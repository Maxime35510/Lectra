package com.lectra.app.drive

import android.content.Context

/** Release builds: no simulated Google Drive exists, so this is always null. */
object DebugDriveHooks {
    @Suppress("UNUSED_PARAMETER")
    fun simulated(context: Context): SimulatedDrive? = null
}
