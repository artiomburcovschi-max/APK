package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundSyncPolicyTest {

    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute

    /** Всё в порядке: день, вход есть, уведомления разрешены, HTTP работает, давно не обновляли. */
    private fun ok() = BackgroundSyncInput(
        hasCredentials = true,
        credentialsRejected = false,
        alertsEnabled = true,
        canPostNotifications = true,
        hasProfile = true,
        httpConfigEnabled = true,
        httpState = HttpModeState(),
        hourOfDay = 14,
        lastDataSyncAt = now - 3 * hour,
        nowMs = now
    )

    // ---------- когда запускаемся ----------

    @Test
    fun runsWhenEverythingIsInOrder() {
        assertNull(BackgroundSyncPolicy.skipReason(ok()))
    }

    @Test
    fun runsOnTheVeryFirstCheckWhenNothingWasSyncedBefore() {
        assertNull(BackgroundSyncPolicy.skipReason(ok().copy(lastDataSyncAt = 0L)))
    }

    // ---------- ночь ----------

    @Test
    fun nightIsFrom23To07() {
        assertTrue(BackgroundSyncPolicy.isNight(23))
        assertTrue(BackgroundSyncPolicy.isNight(0))
        assertTrue(BackgroundSyncPolicy.isNight(3))
        assertTrue(BackgroundSyncPolicy.isNight(6))
        assertFalse(BackgroundSyncPolicy.isNight(7))
        assertFalse(BackgroundSyncPolicy.isNight(12))
        assertFalse(BackgroundSyncPolicy.isNight(22))
    }

    @Test
    fun skipsAtNightAndRunsAtTheEdgesOfTheDay() {
        assertEquals(SyncSkip.NIGHT, BackgroundSyncPolicy.skipReason(ok().copy(hourOfDay = 23)))
        assertEquals(SyncSkip.NIGHT, BackgroundSyncPolicy.skipReason(ok().copy(hourOfDay = 2)))
        assertEquals(SyncSkip.NIGHT, BackgroundSyncPolicy.skipReason(ok().copy(hourOfDay = 6)))
        assertNull(BackgroundSyncPolicy.skipReason(ok().copy(hourOfDay = 7)))
        assertNull(BackgroundSyncPolicy.skipReason(ok().copy(hourOfDay = 22)))
    }

    // ---------- не чаще, чем раз в ~2 часа ----------

    @Test
    fun skipsWhenTheDataWasRefreshedJustNow() {
        assertEquals(SyncSkip.TOO_SOON, BackgroundSyncPolicy.skipReason(ok().copy(lastDataSyncAt = now - 10 * minute)))
        assertEquals(SyncSkip.TOO_SOON, BackgroundSyncPolicy.skipReason(ok().copy(lastDataSyncAt = now - 79 * minute)))
    }

    @Test
    fun aRegularRunWithSmallTimingJitterIsNotDropped() {
        // Две проверки подряд отстоят минимум на 90 минут (период 120, окно 30): их защита не должна отбрасывать
        assertTrue(BackgroundSyncPolicy.MIN_GAP_MS < (BackgroundSyncPolicy.INTERVAL_MINUTES - BackgroundSyncPolicy.FLEX_MINUTES) * minute)
        assertNull(BackgroundSyncPolicy.skipReason(ok().copy(lastDataSyncAt = now - 90 * minute)))
        assertNull(BackgroundSyncPolicy.skipReason(ok().copy(lastDataSyncAt = now - 80 * minute)))
    }

    @Test
    fun aClockMovedBackwardDoesNotBlockTheChecksForever() {
        assertFalse(BackgroundSyncPolicy.isTooSoon(now + 5 * hour, now))
        assertNull(BackgroundSyncPolicy.skipReason(ok().copy(lastDataSyncAt = now + 5 * hour)))
    }

    @Test
    fun theScheduleIsEveryTwoHoursWithASmallFlexWindow() {
        assertEquals(120L, BackgroundSyncPolicy.INTERVAL_MINUTES)
        assertTrue(BackgroundSyncPolicy.FLEX_MINUTES in 1 until BackgroundSyncPolicy.INTERVAL_MINUTES)
        assertTrue(BackgroundSyncPolicy.INTERVAL_MINUTES >= 15) // меньше системного минимума WorkManager нельзя
    }

    // ---------- когда не запускаемся ----------

    @Test
    fun skipsWithoutSavedCredentials() {
        assertEquals(SyncSkip.NO_CREDENTIALS, BackgroundSyncPolicy.skipReason(ok().copy(hasCredentials = false)))
    }

    @Test
    fun skipsWhenThePortalAlreadyRejectedThePassword() {
        assertEquals(SyncSkip.CREDENTIALS_REJECTED, BackgroundSyncPolicy.skipReason(ok().copy(credentialsRejected = true)))
    }

    @Test
    fun skipsWhenGradeAlertsAreOff() {
        assertEquals(SyncSkip.ALERTS_OFF, BackgroundSyncPolicy.skipReason(ok().copy(alertsEnabled = false)))
    }

    @Test
    fun skipsWhenTheSystemDoesNotAllowNotifications() {
        assertEquals(SyncSkip.NO_PERMISSION, BackgroundSyncPolicy.skipReason(ok().copy(canPostNotifications = false)))
    }

    @Test
    fun skipsBeforeTheAppEverLoadedAnyData() {
        assertEquals(SyncSkip.NO_PROFILE, BackgroundSyncPolicy.skipReason(ok().copy(hasProfile = false)))
    }

    @Test
    fun skipsWhenTheHttpPathIsSwitchedOffInTheBuild() {
        assertEquals(SyncSkip.HTTP_OFF, BackgroundSyncPolicy.skipReason(ok().copy(httpConfigEnabled = false)))
    }

    @Test
    fun skipsWhileTheHttpPathIsPausedAfterFailuresAndResumesAfterThePause() {
        val paused = HttpModeState(failures = 0, disabledUntil = now + hour)
        assertEquals(SyncSkip.HTTP_PAUSED, BackgroundSyncPolicy.skipReason(ok().copy(httpState = paused)))

        val over = HttpModeState(failures = 0, disabledUntil = now - 1)
        assertNull(BackgroundSyncPolicy.skipReason(ok().copy(httpState = over)))
    }

    @Test
    fun aSingleStructureFailureDoesNotPauseTheBackgroundChecks() {
        val once = HttpModePolicy.afterStructureFailure(HttpModeState(), now)
        assertNull(BackgroundSyncPolicy.skipReason(ok().copy(httpState = once)))
        val twice = HttpModePolicy.afterStructureFailure(once, now)
        assertEquals(SyncSkip.HTTP_PAUSED, BackgroundSyncPolicy.skipReason(ok().copy(httpState = twice)))
    }

    @Test
    fun theReasonsAreCheckedInTheDocumentedOrder() {
        val everythingWrong = ok().copy(
            hasCredentials = false, credentialsRejected = true, alertsEnabled = false, canPostNotifications = false,
            hasProfile = false, hourOfDay = 3, lastDataSyncAt = now - minute, httpConfigEnabled = false,
            httpState = HttpModeState(disabledUntil = now + hour)
        )
        val order = listOf(
            SyncSkip.NO_CREDENTIALS, SyncSkip.CREDENTIALS_REJECTED, SyncSkip.ALERTS_OFF, SyncSkip.NO_PERMISSION,
            SyncSkip.NO_PROFILE, SyncSkip.NIGHT, SyncSkip.TOO_SOON, SyncSkip.HTTP_OFF, SyncSkip.HTTP_PAUSED
        )
        assertEquals(order, SyncSkip.values().toList())
        var input = everythingWrong
        for (expected in order) {
            assertEquals(expected, BackgroundSyncPolicy.skipReason(input))
            input = when (expected) {
                SyncSkip.NO_CREDENTIALS -> input.copy(hasCredentials = true)
                SyncSkip.CREDENTIALS_REJECTED -> input.copy(credentialsRejected = false)
                SyncSkip.ALERTS_OFF -> input.copy(alertsEnabled = true)
                SyncSkip.NO_PERMISSION -> input.copy(canPostNotifications = true)
                SyncSkip.NO_PROFILE -> input.copy(hasProfile = true)
                SyncSkip.NIGHT -> input.copy(hourOfDay = 14)
                SyncSkip.TOO_SOON -> input.copy(lastDataSyncAt = 0L)
                SyncSkip.HTTP_OFF -> input.copy(httpConfigEnabled = true)
                SyncSkip.HTTP_PAUSED -> input.copy(httpState = HttpModeState())
            }
        }
        assertNull(BackgroundSyncPolicy.skipReason(input))
    }

    // ---------- проверка новой версии ----------

    @Test
    fun updatesAreCheckedWhenRunningOrWhenOnlyTheHttpPathIsDown() {
        assertTrue(BackgroundSyncPolicy.allowsUpdateCheck(null))
        assertTrue(BackgroundSyncPolicy.allowsUpdateCheck(SyncSkip.HTTP_OFF))
        assertTrue(BackgroundSyncPolicy.allowsUpdateCheck(SyncSkip.HTTP_PAUSED))
    }

    @Test
    fun updatesAreNotCheckedAtNightWithoutLoginOrWithoutPermission() {
        for (r in listOf(SyncSkip.NO_CREDENTIALS, SyncSkip.CREDENTIALS_REJECTED, SyncSkip.ALERTS_OFF, SyncSkip.NO_PERMISSION, SyncSkip.NO_PROFILE, SyncSkip.NIGHT, SyncSkip.TOO_SOON)) {
            assertFalse(r.name, BackgroundSyncPolicy.allowsUpdateCheck(r))
        }
    }

    @Test
    fun theUpdateIsCheckedOncePerDay() {
        assertTrue(BackgroundSyncPolicy.shouldCheckUpdate(0L, now))
        assertFalse(BackgroundSyncPolicy.shouldCheckUpdate(now - 23 * hour, now))
        assertTrue(BackgroundSyncPolicy.shouldCheckUpdate(now - 24 * hour, now))
        assertTrue(BackgroundSyncPolicy.shouldCheckUpdate(now + hour, now)) // часы перевели назад
    }

    @Test
    fun eachVersionIsAnnouncedOnlyOnce() {
        assertTrue(BackgroundSyncPolicy.shouldNotifyUpdate(1300, 0))
        assertFalse(BackgroundSyncPolicy.shouldNotifyUpdate(1300, 1300))
        assertFalse(BackgroundSyncPolicy.shouldNotifyUpdate(1300, 1400))
        assertTrue(BackgroundSyncPolicy.shouldNotifyUpdate(1400, 1300))
    }

    @Test
    fun theBackgroundCalendarIsShortButCoversTheMonthBoundary() {
        assertEquals(1, BackgroundSyncPolicy.CALENDAR_MONTHS_BACK)
        // 1 декабря: хвост ноября ещё нужен (оценки за последние уроки месяца ставят с опозданием)
        val (start, end) = ApexProtocol.calendarRange("2026-12-01", null, BackgroundSyncPolicy.CALENDAR_MONTHS_BACK)
        assertEquals("2026-11-01", start)
        assertEquals("2027-02-01", end)
    }
}
