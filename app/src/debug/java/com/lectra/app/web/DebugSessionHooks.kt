package com.lectra.app.web

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.lectra.app.institution.Institution
import com.lectra.app.institution.InstitutionActions
import com.lectra.app.institution.InstitutionManager
import java.io.File

/**
 * Debug builds only (src/release has a stub). Developer switches created over
 * ADB in Lectra Debug's private `files/` folder, never in a release build:
 *
 * - `debug_cookie_report`: logs the **metadata** of the WebView cookies of
 *   every profile (profile folder, host, name, persistent or session, expiry
 *   and last access relative to now). Cookie values are never selected, read
 *   or logged (Phase 7.3, extended to profiles).
 * - `debug_shared_webview`: behaves as a phone whose WebView has no profiles
 *   (one shared cookie jar), to test that fallback ([WebSessions.Mode.SHARED]).
 * - `debug_institution_fixtures`: adds two fictitious institutions on reserved
 *   `.test` domains (never real ones), once, without making them active.
 * - `debug_isolation_check`: writes a synthetic marker cookie (a fixed test
 *   value, never a real cookie) into each fictitious institution's own
 *   profile, then logs which profile can see which marker. Real WebView
 *   behaviour on the phone, no network needed. The markers are removed after.
 */
object DebugSessionHooks {
    private const val TAG = "LectraSession"
    private const val ISOLATION_TAG = "LectraIsolation"
    private const val CHROME_EPOCH_OFFSET_US = 11_644_473_600_000_000L
    private const val MARKER = "lectra_debug_marker"

    /** Fictitious institutions for configuration, switching and isolation tests. */
    private val FIXTURES = listOf(
        "Northwind University (fictitious)" to "https://learn.northwind-university.test/",
        "Contoso Institute (fictitious)" to "https://contoso-institute.blackboard.test/webapps/login/?ticket=SYNTHETIC",
    )

    /** At start, before Lectra creates a WebView. */
    suspend fun onStart(context: Context) {
        WebSessions.forceShared = File(context.filesDir, "debug_shared_webview").isFile
        Log.i(ISOLATION_TAG, "WebView session mode: ${WebSessions.mode()}")
        val fixtures = File(context.filesDir, "debug_institution_fixtures")
        if (fixtures.isFile) {
            fixtures.delete()
            val actions = InstitutionActions(context)
            FIXTURES.forEach { (name, url) ->
                val outcome = actions.addOther(name, url, activate = false, allowTestDomains = true)
                Log.i(ISOLATION_TAG, "fixture added: ${outcome.javaClass.simpleName}")
            }
        }
        val check = File(context.filesDir, "debug_isolation_check")
        if (check.isFile) {
            check.delete()
            isolationCheck(InstitutionManager.ensureLoaded(context).institutions.filter { it.learnHost.endsWith(".test") })
        }
    }

    private fun isolationCheck(institutions: List<Institution>) {
        if (institutions.size < 2) {
            Log.i(ISOLATION_TAG, "isolation check needs two fictitious institutions (debug_institution_fixtures first)")
            return
        }
        val (a, b) = institutions
        Log.i(ISOLATION_TAG, "mode=${WebSessions.mode()} profileA=${WebSessions.profileName(a)} profileB=${WebSessions.profileName(b)}")
        WebSessions.cookies(a).setCookie("https://${a.learnHost}", "$MARKER=A; Secure; Path=/") {
            WebSessions.cookies(b).setCookie("https://${b.learnHost}", "$MARKER=B; Secure; Path=/") {
                fun sees(owner: Institution, host: String) = WebSessions.cookies(owner).getCookie("https://$host").orEmpty().contains(MARKER)
                Log.i(ISOLATION_TAG, "A sees its own marker=${sees(a, a.learnHost)}; B sees its own marker=${sees(b, b.learnHost)}")
                // The cross check: each profile asked for the other institution's host.
                Log.i(ISOLATION_TAG, "A's profile holds B's marker=${sees(a, b.learnHost)}; B's profile holds A's marker=${sees(b, a.learnHost)}")
                // Same host asked from the other profile: only possible to share in the shared mode.
                Log.i(ISOLATION_TAG, "B's profile sees A's host marker=${sees(b, a.learnHost)}")
                WebSessions.clear(a) { WebSessions.clear(b) { Log.i(ISOLATION_TAG, "markers removed") } }
            }
        }
    }

    fun reportIfRequested(context: Context) {
        val trigger = File(context.filesDir, "debug_cookie_report")
        if (!trigger.isFile) return
        trigger.delete()
        val root = File(context.dataDir, "app_webview")
        val stores = root.walkTopDown().maxDepth(5).filter { it.isFile && it.name == "Cookies" }.toList()
        if (stores.isEmpty()) { Log.i(TAG, "no cookie store"); return }
        val nowUs = System.currentTimeMillis() * 1000 + CHROME_EPOCH_OFFSET_US
        stores.forEach { db ->
            // Folder of the profile, relative to app_webview (for example "Default" or "Profiles/lectra-i-…").
            Log.i(TAG, "cookie store: ${db.parentFile?.relativeTo(root)?.path}")
            runCatching {
                SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READONLY).use { sql ->
                    sql.rawQuery(
                        "SELECT host_key, name, is_persistent, has_expires, expires_utc, last_access_utc, creation_utc FROM cookies ORDER BY host_key, name",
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
        }
        // Blackboard writes the session's own expiry time inside BbRouter. Only
        // that number is parsed here, in the app process; the value is never logged.
        runCatching {
            val active = InstitutionManager.state.value?.active ?: return@runCatching
            val all = WebSessions.cookies(active).getCookie("https://${active.learnHost}").orEmpty()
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
