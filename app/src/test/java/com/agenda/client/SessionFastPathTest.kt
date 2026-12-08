package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionFastPathTest {

    private val url = "https://agenda.sime.md/ords/f?p=100:1:123456789"
    private val minute = 60_000L

    @Test
    fun aRecentGoodPageIsReused() {
        assertEquals(url, SessionFastPath.urlToTry(url, lastGoodAt = 1_000L, now = 1_000L + 5 * minute))
    }

    @Test
    fun anOldSessionIsNotReused() {
        val window = SessionFastPath.WINDOW_MS
        assertEquals(url, SessionFastPath.urlToTry(url, 1_000L, 1_000L + window)) // ровно на границе ещё годится
        assertNull(SessionFastPath.urlToTry(url, 1_000L, 1_000L + window + 1))
    }

    @Test
    fun noPreviousReadMeansTheUsualPath() {
        assertNull(SessionFastPath.urlToTry(null, 1_000L, 2_000L))
        assertNull(SessionFastPath.urlToTry(url, 0L, 2_000L))
    }

    @Test
    fun aClockGoingBackwardsIsNotTrusted() {
        assertNull(SessionFastPath.urlToTry(url, 10_000L, 5_000L))
    }

    @Test
    fun onlyHttpsPortalPagesAreSafe() {
        assertTrue(SessionFastPath.isSafeUrl(url))
        assertTrue(SessionFastPath.isSafeUrl("https://agenda.sime.md/"))
        assertFalse(SessionFastPath.isSafeUrl("http://agenda.sime.md/ords/f?p=100:1:1"))
        assertFalse(SessionFastPath.isSafeUrl("https://evil.example.com/?agenda.sime.md"))
        assertFalse(SessionFastPath.isSafeUrl("https://agenda.sime.md.evil.com/"))
        assertFalse(SessionFastPath.isSafeUrl("about:blank"))
        assertFalse(SessionFastPath.isSafeUrl(""))
        assertFalse(SessionFastPath.isSafeUrl(null))
        assertFalse(SessionFastPath.isSafeUrl("не адрес"))
    }

    @Test
    fun anUnsafeStoredUrlFallsBackToTheUsualPath() {
        assertNull(SessionFastPath.urlToTry("https://evil.example.com/", 1_000L, 2_000L))
    }
}
