package com.lectra.app.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogSyncTest {
    private val now = 10_000_000_000L
    private val min = 60_000L

    @Test fun `a never read catalog is read when online`() {
        assertEquals(CatalogSync.Decision(true, CatalogSync.Reason.NEVER_READ), CatalogSync.courses(null, null, now, online = true))
    }

    @Test fun `a recent module list is shown from the cache without reading`() {
        val d = CatalogSync.courses(now - 30 * min, null, now, online = true)
        assertFalse(d.read)
        assertEquals(CatalogSync.Reason.FRESH, d.reason)
    }

    @Test fun `an old module list is read again in the background`() {
        assertTrue(CatalogSync.courses(now - 7 * 60 * min, null, now, online = true).read)
    }

    @Test fun `offline never reads and keeps the cache`() {
        assertEquals(CatalogSync.Reason.OFFLINE, CatalogSync.courses(null, null, now, online = false).reason)
        assertFalse(CatalogSync.module(now - 90 * min, null, now, online = false).read)
    }

    @Test fun `a failed attempt is not retried in a loop`() {
        val d = CatalogSync.courses(now - 7 * 60 * min, lastAttemptAt = now - 2 * min, now = now, online = true)
        assertFalse(d.read)
        assertEquals(CatalogSync.Reason.RECENT_ATTEMPT, d.reason)
        assertTrue(CatalogSync.courses(now - 7 * 60 * min, lastAttemptAt = now - 6 * min, now = now, online = true).read)
    }

    @Test fun `modules are refreshed after 30 minutes, not on every opening`() {
        assertFalse(CatalogSync.module(now - 10 * min, null, now, online = true).read)
        assertTrue(CatalogSync.module(now - 31 * min, null, now, online = true).read)
        // An empty module (never counted as scanned) is not re-read on every opening.
        assertFalse(CatalogSync.module(null, now - min, now, online = true).read)
        assertTrue(CatalogSync.module(null, null, now, online = true).read)
    }

    @Test fun `a clock moved backwards forces a read`() {
        assertTrue(CatalogSync.courses(now + 60 * min, null, now, online = true).read)
    }
}
