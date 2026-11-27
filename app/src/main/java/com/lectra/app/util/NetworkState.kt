package com.lectra.app.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Connection state for offline behaviour (ACCESS_NETWORK_STATE, already declared in Phase 5.5). */
object NetworkState {
    /** True when the active network reaches the internet (validated by Android). */
    fun isOnline(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)
}
