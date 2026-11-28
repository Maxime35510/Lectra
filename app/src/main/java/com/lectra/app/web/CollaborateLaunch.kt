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

    fun learnLaunchUrl(courseId: String): String {
        require(courseId.matches(Regex("_[0-9]+_1")))
        return "https://${LectureLinks.BLACKBOARD_HOST}/ultra/courses/$courseId$LEARN_SUFFIX"
    }

    fun kind(url: String?): PageKind {
        val uri = url?.let { runCatching { URI(it) }.getOrNull() } ?: return PageKind.OTHER
        if (!uri.scheme.equals("https", true)) return PageKind.OTHER
        return when {
            uri.host == LectureLinks.BLACKBOARD_HOST && uri.path?.endsWith(LEARN_SUFFIX) == true -> PageKind.LEARN_LAUNCH
            uri.host == BlackboardWebPolicy.COLLABORATE_LTI_HOST && uri.path == LIST_PATH -> PageKind.RECORDING_LIST
            else -> PageKind.OTHER
        }
    }

    /** The course of a Learn launch page, or null. */
    fun launchCourse(url: String?): String? = runCatching {
        val uri = URI(url)
        if (uri.host != LectureLinks.BLACKBOARD_HOST) null else COURSE_IN_PATH.find(uri.path.orEmpty())?.groupValues?.get(1)
    }.getOrNull()

    fun isRecordingList(url: String?): Boolean = kind(url) == PageKind.RECORDING_LIST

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
}
