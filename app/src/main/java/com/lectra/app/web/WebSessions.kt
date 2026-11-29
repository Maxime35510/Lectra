package com.lectra.app.web

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.lectra.app.institution.Institution
import com.lectra.app.institution.WebProfileNames

/**
 * Isolation of institution sessions in Android WebView.
 *
 * **Profiles** (AndroidX WebKit `MULTI_PROFILE`, WebView 123+): each
 * institution has its own WebView profile, which owns its own cookie jar, DOM
 * storage, HTTP cache and service workers, on disk in its own folder. A
 * WebView is attached to its institution's profile before it loads anything,
 * so the cookies of one institution (Blackboard, Collaborate and the
 * institution's Microsoft or other sign-in) are never sent from another
 * institution's WebView.
 *
 * **Shared** (older WebView without profiles): there is only one cookie jar,
 * and sign-in cookies (Microsoft Entra for example) would be shared between
 * institutions. Lectra then keeps exactly one institution signed in: switching
 * to another institution clears the shared storage first, so the student signs
 * in again ([InstitutionSwitch]). Lectra never claims isolation it does not have.
 *
 * Every WebView of Lectra (browser, Courses' hidden page, session check,
 * Collaborate download offer and player source) is created through
 * [create]. Main thread only.
 */
// Every ProfileStore/WebViewCompat profile call below runs only when mode() or realMode() is
// PROFILES, which is decided by WebViewFeature.isFeatureSupported(MULTI_PROFILE).
@SuppressLint("RequiresFeature")
object WebSessions {
    enum class Mode { PROFILES, SHARED }

    @Volatile
    private var cachedMode: Mode? = null

    /** Debug builds only: forces [Mode.SHARED] to test the fallback (see DebugSessionHooks). */
    @Volatile
    var forceShared: Boolean = false

    /** Whether this phone's WebView can keep separate profiles. Loads WebView once; main thread. */
    fun mode(): Mode = if (forceShared) Mode.SHARED else realMode()

    private fun realMode(): Mode =
        cachedMode ?: (if (runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)) Mode.PROFILES else Mode.SHARED)
            .also { cachedMode = it }

    fun profileName(institution: Institution): String =
        if (mode() == Mode.PROFILES) WebProfileNames.forInstitution(institution) else WebProfileNames.DEFAULT

    /**
     * A hardened WebView attached to [institution]'s profile: JavaScript (Blackboard
     * needs it), no file or content access, HTTPS content only, Safe Browsing,
     * no automatic windows, no JavaScript bridge. Callers add their own client
     * and keep the institution's navigation policy.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, institution: Institution): WebView {
        val web = WebView(context)
        // Must be the first call on the new WebView, before any setting or load.
        if (mode() == Mode.PROFILES) WebViewCompat.setProfile(web, WebProfileNames.forInstitution(institution))
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            safeBrowsingEnabled = true
            mediaPlaybackRequiresUserGesture = true
        }
        cookies(institution).setAcceptCookie(true)
        // Some institution-managed sign-in journeys use cross-site cookies; they stay in this institution's profile.
        cookies(institution).setAcceptThirdPartyCookies(web, true)
        return web
    }

    /**
     * A child window (Collaborate's Watch now) of [parent], in the same
     * profile, as Chromium requires for an opener. Null when the parent's
     * profile cannot be read: the window is then refused rather than opened
     * in another institution's profile.
     */
    fun createChild(context: Context, parent: WebView): WebView? {
        if (mode() != Mode.PROFILES) return WebView(context)
        val name = runCatching { WebViewCompat.getProfile(parent).name }.getOrNull() ?: return null
        return WebView(context).also { WebViewCompat.setProfile(it, name) }
    }

    fun cookies(institution: Institution): CookieManager =
        if (mode() == Mode.PROFILES) ProfileStore.getInstance().getOrCreateProfile(WebProfileNames.forInstitution(institution)).cookieManager
        else CookieManager.getInstance()

    private fun storage(institution: Institution): WebStorage =
        if (mode() == Mode.PROFILES) ProfileStore.getInstance().getOrCreateProfile(WebProfileNames.forInstitution(institution)).webStorage
        else WebStorage.getInstance()

    /**
     * True when [institution]'s profile holds a cookie for its Learn host
     * (values are never read or exported).
     */
    fun hasStoredSession(institution: Institution, sharedOwner: String?): Boolean = runCatching {
        val url = "https://${institution.learnHost}"
        if (mode() == Mode.PROFILES) {
            // getProfile() returns null for a profile on disk until the process has loaded it
            // (measured on the phone at cold start), so the profile is opened, never just looked up.
            // Opening an institution's own, empty profile creates nothing shared.
            !cookies(institution).getCookie(url).isNullOrBlank()
        } else {
            // Shared storage belongs to one institution at a time.
            sharedOwner == institution.id && !CookieManager.getInstance().getCookie(url).isNullOrBlank()
        }
    }.getOrDefault(false).also { stored ->
        if (com.lectra.app.BuildConfig.DEBUG) android.util.Log.i("LectraSession", "stored session in ${mode()} mode: $stored")
    }

    fun flush(institution: Institution) {
        runCatching { cookies(institution).flush() }
    }

    /** Signs [institution] out: removes every cookie and all DOM storage of its profile (or of the shared storage). */
    fun clear(institution: Institution, done: () -> Unit) {
        runCatching { storage(institution).deleteAllData() }
        val cookies = runCatching { cookies(institution) }.getOrNull() ?: return done()
        cookies.removeAllCookies {
            cookies.flush()
            done()
        }
    }

    /** Clears the single shared storage (fallback mode), whatever institution it belonged to. */
    fun clearShared(done: () -> Unit) {
        runCatching { WebStorage.getInstance().deleteAllData() }
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            done()
        }
    }

    /**
     * Deletes the named profiles in [names] (removed institutions). A profile
     * still used by a WebView cannot be deleted yet: those names are returned,
     * to be deleted at a later start. The Default profile is never deleted (it
     * is cleared instead).
     */
    fun deleteProfiles(names: Set<String>): Set<String> {
        // Named profiles can only exist where the WebView supports them (even while the debug switch forces the shared mode).
        if (names.isEmpty() || realMode() != Mode.PROFILES) return emptySet()
        val store = ProfileStore.getInstance()
        val existing = runCatching { store.allProfileNames.toSet() }.getOrDefault(emptySet())
        return names.filter { it != WebProfileNames.DEFAULT && it in existing }
            .filterNot { name -> runCatching { store.deleteProfile(name) }.getOrDefault(false) }
            .toSet()
    }
}
