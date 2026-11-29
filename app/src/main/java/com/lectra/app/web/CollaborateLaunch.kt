package com.lectra.app.web

import java.net.URI

/**
 * How Blackboard Learn shows a course's Collaborate recordings: Learn's page
 * `…/ultra/courses/<course>/outline/collab/launchRecordings` holds Collaborate
 * in an iframe, which Lectra promotes to the page so that the list can be read
 * and its menus used. The iframe's signed LTI address never leaves the WebView.
 * Plain JVM code (java.net.URI) so it is unit-tested.
 */
object CollaborateLaunch {
    const val LEARN_SUFFIX = "/outline/collab/launchRecordings"
    private const val LIST_PATH = "/collab/ui/scheduler/recording"
    private val COURSE_IN_PATH = Regex("^/ultra/courses/(_[0-9]+_1)$LEARN_SUFFIX$")

    enum class PageKind { LEARN_LAUNCH, RECORDING_LIST, OTHER }

    /** Learn's page holding the course's Collaborate recordings, on [policy]'s Learn host. */
    fun learnLaunchUrl(policy: BlackboardWebPolicy, courseId: String): String {
        require(courseId.matches(Regex("_[0-9]+_1")))
        return "https://${policy.learnHost}/ultra/courses/$courseId$LEARN_SUFFIX"
    }

    fun kind(url: String?, policy: BlackboardWebPolicy): PageKind {
        val uri = url?.let { runCatching { URI(it) }.getOrNull() } ?: return PageKind.OTHER
        if (!uri.scheme.equals("https", true)) return PageKind.OTHER
        val host = uri.host?.lowercase() ?: return PageKind.OTHER
        return when {
            host == policy.learnHost && uri.path?.endsWith(LEARN_SUFFIX) == true -> PageKind.LEARN_LAUNCH
            host in policy.ltiHosts && uri.path == LIST_PATH -> PageKind.RECORDING_LIST
            else -> PageKind.OTHER
        }
    }

    /** The course of a Learn launch page of [policy]'s institution, or null. */
    fun launchCourse(url: String?, policy: BlackboardWebPolicy): String? = runCatching {
        val uri = URI(url)
        if (uri.host?.lowercase() != policy.learnHost) null else COURSE_IN_PATH.find(uri.path.orEmpty())?.groupValues?.get(1)
    }.getOrNull()

    fun isRecordingList(url: String?, policy: BlackboardWebPolicy): Boolean = kind(url, policy) == PageKind.RECORDING_LIST

    /**
     * Promotes Learn's Collaborate iframe to the page once it exists. Safe to
     * run repeatedly: it navigates at most once per page. Returns 'go', 'going'
     * or 'wait'. Reads only the iframe's presence, never prints its address.
     */
    const val PROMOTE_FRAME_SCRIPT = """(() => {
  if (window.__lectraPromoted) return 'going';
  const f = document.querySelector('iframe[name="collab-iframe"]');
  if (f && f.src) { window.__lectraPromoted = true; location.assign(f.src); return 'go'; }
  return 'wait'; })()"""

    private val PLAYER_LOAD = Regex("^/collab/ui/session/playback/load/([a-fA-F0-9]{32})$")

    /** Recording ID of a player address (`<region>.bbcollab.com/collab/ui/session/playback/load/<id>`) of [policy]'s regions, or null. Its token is never read. */
    fun playerRecordingId(url: String?, policy: BlackboardWebPolicy): String? = runCatching {
        val uri = URI(url)
        if (!uri.scheme.equals("https", true) || uri.host?.lowercase() !in policy.playerHosts) null
        else PLAYER_LOAD.find(uri.path.orEmpty())?.groupValues?.get(1)?.lowercase()
    }.getOrNull()

    /** Collaborate's player page (after its load address), in one of [policy]'s regions. */
    fun isPlayerPage(url: String?, policy: BlackboardWebPolicy): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme.equals("https", true) && uri.host?.lowercase() in policy.playerHosts && uri.path.orEmpty().startsWith("/collab/ui/session/playback")
    }.getOrDefault(false)

    /**
     * Collaborate's own "Watch now" for one recording. Opens the recording's menu
     * (again after 3 s if it closed), then reports whether Watch now is ready:
     * Collaborate fetches the playback link when the menu opens (measured 100 to
     * 400 ms, class `loading-button--not-allowed` meanwhile); clicking earlier
     * opens an empty window. With [click], clicks it once ready. Only the presence
     * of the link is checked, never its value. Returns 'missing', 'opening',
     * 'loading', 'ready' or 'clicked'.
     */
    fun watchNowScript(id: String, click: Boolean): String {
        require(id.matches(Regex("[a-f0-9]{32}", RegexOption.IGNORE_CASE)))
        return """
            (() => { const toggle = document.querySelector('#recording-$id-launch-dropdown-toggle');
              if (!toggle) return 'missing';
              const row = toggle.closest('tr') || document;
              const holder = row.querySelector('.launch-button') || document.querySelector('.launch-button');
              const button = holder && holder.querySelector('button');
              const shown = !!(button && button.getClientRects().length > 0 && getComputedStyle(holder).display !== 'none');
              if (!shown || window.__lectraMenu !== '$id') {
                const now = Date.now();
                if (window.__lectraMenu !== '$id' || now - (window.__lectraMenuAt || 0) > 3000) {
                  toggle.click(); window.__lectraMenu = '$id'; window.__lectraMenuAt = now;
                }
                return 'opening';
              }
              if ((button.className || '').includes('not-allowed') || button.disabled) return 'loading';
              try {
                const ctrl = window.angular && angular.element(holder).scope()?.launchRecordingButton;
                if (ctrl && typeof ctrl.launchLink === 'string' && (ctrl.launchLink.length === 0 || ctrl.loading)) return 'loading';
              } catch (e) { }
              if (!$click) return 'ready';
              button.click();
              return 'clicked'; })()
        """.trimIndent()
    }
}
