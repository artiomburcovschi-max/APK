package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshWatchdogTest {

    private val start = 1_000_000L

    @Test
    fun aRefreshThatKeepsReportingIsFine() {
        assertEquals(WatchdogVerdict.OK, RefreshWatchdog.verdict(start, start + 20_000, start + 25_000))
    }

    @Test
    fun silenceLongerThanTheStallLimitMeansTheWebViewIsFrozen() {
        val v = RefreshWatchdog.verdict(start, start + 5_000, start + 5_000 + RefreshWatchdog.STALL_MS + 1)
        assertEquals(WatchdogVerdict.STALLED, v)
    }

    @Test
    fun theBoundaryIsStillFine() {
        assertEquals(
            WatchdogVerdict.OK,
            RefreshWatchdog.verdict(start, start, start + RefreshWatchdog.STALL_MS)
        )
    }

    @Test
    fun aRefreshThatNeverEndsIsCutEvenIfSignalsKeepComing() {
        val now = start + RefreshWatchdog.OVERALL_MS + 1
        assertEquals(WatchdogVerdict.TOO_LONG, RefreshWatchdog.verdict(start, now - 1_000, now))
    }

    @Test
    fun overallLimitIsCheckedBeforeStall() {
        val now = start + RefreshWatchdog.OVERALL_MS + 60_000
        assertEquals(WatchdogVerdict.TOO_LONG, RefreshWatchdog.verdict(start, start, now))
    }

    @Test
    fun theClockGoingBackwardsNeverTriggersIt() {
        assertEquals(WatchdogVerdict.OK, RefreshWatchdog.verdict(start, start, start - 60_000))
        assertEquals(WatchdogVerdict.OK, RefreshWatchdog.verdict(start, start + 50_000, start + 10_000))
    }

    @Test
    fun theStallLimitIsLongerThanOneCheckAndShorterThanTheWholeRefresh() {
        assertTrue(RefreshWatchdog.STALL_MS > RefreshWatchdog.CHECK_INTERVAL_MS * 2)
        assertTrue(RefreshWatchdog.STALL_MS < RefreshWatchdog.OVERALL_MS)
    }

    @Test
    fun messagesSayWhatToDoAndWhichDataIsShown() {
        assertEquals(
            "Портал не отвечает. Нажми «Обновить» ещё раз. Показаны данные от 12.11 09:30",
            RefreshWatchdog.message(WatchdogVerdict.STALLED, "12.11 09:30")
        )
        assertEquals(
            "Обновление заняло слишком много времени. Нажми «Обновить» ещё раз",
            RefreshWatchdog.message(WatchdogVerdict.TOO_LONG, null)
        )
        assertEquals("", RefreshWatchdog.message(WatchdogVerdict.OK, "x"))
    }
}
