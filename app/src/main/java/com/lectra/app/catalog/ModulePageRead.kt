package com.lectra.app.catalog

import com.lectra.app.web.CollaborateLaunch.PageKind

/**
 * One read of a module's recordings by the hidden Courses page (Phase 7.5).
 *
 * The page goes Learn launch page → (LTI hops) → Collaborate list. Onward
 * hops do not always report `onPageFinished`, so the screen polls the page
 * about once a second and asks this class what to do next. Rules:
 *
 * - The list is read only after this read's own Learn page was seen
 *   ([sawLaunch]): until then, a Collaborate list on screen is the previous
 *   module's, and reading it would file its recordings under the wrong module.
 * - An empty list is accepted only after [maxEmptyReads] reads (Collaborate
 *   renders its table after its own fetch).
 * - After [timeoutMs] the read gives up, so a module never stays "Reading…".
 *
 * Pure logic (no Android type), unit-tested on the JVM.
 */
class ModulePageRead(
    val courseId: String,
    private val startedAt: Long,
    private val timeoutMs: Long = TIMEOUT_MS,
    private val maxEmptyReads: Int = MAX_EMPTY_READS,
) {
    enum class Next { WAIT, PROMOTE_FRAME, READ_LIST, GIVE_UP }

    var sawLaunch = false
        private set
    private var emptyReads = 0
    var finished = false
        private set

    /** The page is at [kind]; [launchCourse] is the course of a Learn launch page. */
    fun onPage(kind: PageKind, launchCourse: String?, now: Long): Next {
        if (finished) return Next.WAIT
        if (now - startedAt > timeoutMs) {
            finished = true
            return Next.GIVE_UP
        }
        return when (kind) {
            PageKind.LEARN_LAUNCH -> if (launchCourse == courseId) {
                sawLaunch = true
                Next.PROMOTE_FRAME
            } else {
                Next.WAIT
            }
            PageKind.RECORDING_LIST -> if (sawLaunch) Next.READ_LIST else Next.WAIT
            PageKind.OTHER -> Next.WAIT
        }
    }

    /** A navigation of the page started or finished on [url]'s Learn launch page of this course. */
    fun onLaunchSeen(launchCourse: String?) {
        if (launchCourse == courseId) sawLaunch = true
    }

    /** The list showed [count] recordings. True when the result is final (then the read is finished). */
    fun onListRead(count: Int): Boolean {
        if (finished) return false
        if (count == 0 && ++emptyReads < maxEmptyReads) return false
        finished = true
        return true
    }

    companion object {
        const val TIMEOUT_MS = 45_000L
        const val MAX_EMPTY_READS = 8
        const val POLL_MS = 1_000L
    }
}
