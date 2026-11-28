package com.lectra.app.catalog

import com.lectra.app.catalog.PlayerOpenAttempt.Next
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerOpenAttemptTest {
    private val id = "0123456789abcdef0123456789abcdef"

    @Test
    fun checksUntilClickedThenWaitsForThePlayer() {
        val open = PlayerOpenAttempt(id, startedAt = 0)
        assertEquals(Next.CHECK, open.tick(250))
        open.onClicked(500)
        assertEquals(Next.WAIT, open.tick(4_000))
        open.onOpened()
        assertEquals(Next.STOP, open.tick(4_250))
    }

    @Test
    fun clicksAgainWhenNoPlayerAppears() {
        val open = PlayerOpenAttempt(id, startedAt = 0, clickGraceMs = 8_000, maxClicks = 3)
        open.onClicked(1_000)
        assertEquals(Next.WAIT, open.tick(8_999))
        assertEquals(Next.CHECK, open.tick(9_001))
        open.onClicked(9_100)
        assertEquals(Next.CHECK, open.tick(17_200))
        open.onClicked(17_300)
        assertEquals(Next.WAIT, open.tick(20_000))
        // Third click without a player: give up once its grace time is over.
        assertEquals(Next.GIVE_UP, open.tick(25_400))
        assertEquals(Next.STOP, open.tick(25_650))
        assertEquals(3, open.clicks)
    }

    @Test
    fun givesUpWhenWatchNowNeverBecomesReady() {
        val open = PlayerOpenAttempt(id, startedAt = 0, timeoutMs = 30_000)
        assertEquals(Next.CHECK, open.tick(29_999))
        assertEquals(Next.GIVE_UP, open.tick(30_001))
    }

    @Test
    fun openedPlayerWinsOverTimeout() {
        val open = PlayerOpenAttempt(id, startedAt = 0, timeoutMs = 30_000)
        open.onClicked(1_000)
        open.onOpened()
        assertEquals(Next.STOP, open.tick(60_000))
    }
}
