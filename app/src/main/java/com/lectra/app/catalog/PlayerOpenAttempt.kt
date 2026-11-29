package com.lectra.app.catalog

/**
 * "Open in player" for one recording (Phase 7.5). The screen checks the list
 * every [POLL_MS]; once Collaborate's *Watch now* has its playback link, the
 * screen arms the one-shot popup gate and clicks it. Collaborate then opens
 * the player with an asynchronous `window.open`. If no player appears within
 * [clickGraceMs], the click is tried again, up to [maxClicks] times, and the
 * attempt gives up after [timeoutMs] instead of leaving the student waiting.
 *
 * Pure logic (no Android type), unit-tested on the JVM.
 */
class PlayerOpenAttempt(
    val recordingId: String,
    private val startedAt: Long,
    private val timeoutMs: Long = TIMEOUT_MS,
    private val clickGraceMs: Long = CLICK_GRACE_MS,
    private val maxClicks: Int = MAX_CLICKS,
) {
    enum class Next {
        /** Ask the page whether Watch now is ready (and click it when it is). */
        CHECK,

        /** A click was just made: give Collaborate time to open the player. */
        WAIT,

        /** The player opened, or the attempt was given up: stop polling. */
        STOP,
        GIVE_UP,
    }

    var clicks = 0
        private set
    var opened = false
        private set
    private var lastClickAt: Long? = null
    private var gaveUp = false

    fun tick(now: Long): Next {
        if (opened || gaveUp) return Next.STOP
        val last = lastClickAt
        val waitingForPlayer = last != null && now - last < clickGraceMs
        if (now - startedAt > timeoutMs || (!waitingForPlayer && clicks >= maxClicks)) {
            gaveUp = true
            return Next.GIVE_UP
        }
        return if (waitingForPlayer) Next.WAIT else Next.CHECK
    }

    fun onClicked(now: Long) {
        clicks++
        lastClickAt = now
    }

    fun onOpened() {
        opened = true
    }

    companion object {
        const val POLL_MS = 250L
        const val CLICK_GRACE_MS = 8_000L
        const val MAX_CLICKS = 3
        const val TIMEOUT_MS = 30_000L
    }
}
