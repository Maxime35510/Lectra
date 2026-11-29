package com.lectra.app.web

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.io.File

/**
 * Debug builds only. When `files/debug_cookie_report` exists (created over
 * ADB), logs the **metadata** of the WebView cookies of Blackboard,
 * Collaborate and Microsoft sign-in: host, name, persistent or session,
 * expiry and last access relative to now. Cookie values are never selected,
 * read or logged. Used to tell a normal session expiry from a Lectra
 * regression (Phase 7.3).
 */
object DebugSessionHooks {
    private const val TAG = "LectraSession"
    private const val CHROME_EPOCH_OFFSET_US = 11_644_473_600_000_000L

    fun reportIfRequested(context: Context) {
        val trigger = File(context.filesDir, "debug_cookie_report")
        if (!trigger.isFile) return
        trigger.delete()
        val db = File(context.dataDir, "app_webview/Default/Cookies")
        if (!db.isFile) { Log.i(TAG, "no cookie store"); return }
        val nowUs = System.currentTimeMillis() * 1000 + CHROME_EPOCH_OFFSET_US
        runCatching {
            SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY).use { sql ->
                sql.rawQuery(
                    "SELECT host_key, name, is_persistent, has_expires, expires_utc, last_access_utc, creation_utc FROM cookies " +
                        "WHERE host_key LIKE '%blackboard.com' OR host_key LIKE '%bbcollab.com' OR host_key LIKE '%microsoftonline.com' " +
                        "OR host_key LIKE '%login.live.com' OR host_key LIKE '%microsoft.com' ORDER BY host_key, name",
                    null,
                ).use { c ->
                    Log.i(TAG, "cookies (metadata only): ${c.count}")
                    while (c.moveToNext()) {
                        val expires = c.getLong(4)
                        val left = if (c.getInt(3) == 1 && expires > 0) "${(expires - nowUs) / 3_600_000_000.0}h" else "session"
                        val lastAccess = "${(nowUs - c.getLong(5)) / 3_600_000_000.0}h ago"
                        val created = "${(nowUs - c.getLong(6)) / 3_600_000_000.0}h ago"
                        Log.i(TAG, "${c.getString(0)} ${c.getString(1)} persistent=${c.getInt(2)} expiresIn=$left created=$created lastAccess=$lastAccess")
                    }
                }
            }
        }.onFailure { Log.i(TAG, "cookie store unreadable: ${it.javaClass.simpleName}") }
        // Blackboard writes the session's own expiry time inside BbRouter. Only
        // that number is parsed here, in the app process; the value is never logged.
        runCatching {
            val all = android.webkit.CookieManager.getInstance().getCookie("https://${LectureLinks.BLACKBOARD_HOST}").orEmpty()
            val router = all.split(';').map { it.trim() }.firstOrNull { it.startsWith("BbRouter=") }
            val expires = router?.let { Regex("expires:([0-9]{9,13})").find(it)?.groupValues?.get(1)?.toLongOrNull() }
            if (expires == null) {
                Log.i(TAG, "BbRouter: ${if (router == null) "absent" else "no expiry field"}")
            } else {
                val ms = if (expires < 10_000_000_000L) expires * 1000 else expires
                Log.i(TAG, "BbRouter session expiry in ${(ms - System.currentTimeMillis()) / 60_000.0} min")
            }
        }
    }
}
