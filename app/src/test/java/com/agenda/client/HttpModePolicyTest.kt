package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpModePolicyTest {

    private val now = 1_800_000_000_000L

    @Test
    fun aFreshStateTriesHttp() {
        assertTrue(HttpModePolicy.canTry(HttpModeState(), now))
    }

    @Test
    fun oneStructureFailureStillTriesAgain() {
        val s = HttpModePolicy.afterStructureFailure(HttpModeState(), now)
        assertEquals(1, s.failures)
        assertTrue(HttpModePolicy.canTry(s, now))
    }

    @Test
    fun twoFailuresInARowDisableHttpForADay() {
        var s = HttpModePolicy.afterStructureFailure(HttpModeState(), now)
        s = HttpModePolicy.afterStructureFailure(s, now)

        assertFalse(HttpModePolicy.canTry(s, now + HttpModePolicy.DISABLE_MS - 1))
        assertTrue(HttpModePolicy.canTry(s, now + HttpModePolicy.DISABLE_MS))
        assertEquals(0, s.failures) // после суток снова две попытки
    }

    @Test
    fun aSuccessResetsTheFailures() {
        val s = HttpModePolicy.afterSuccess(HttpModeState(failures = 1))
        assertEquals(0, s.failures)
    }

    @Test
    fun aMissingTableThatTheWebViewFoundDisablesHttpForAWeek() {
        val s = HttpModePolicy.afterMissingTableCheck(HttpModeState(), webViewHadTable = true, nowMs = now)

        assertFalse(s.tableOptional)
        assertFalse(HttpModePolicy.canTry(s, now + HttpModePolicy.TABLE_DISABLE_MS - 1))
        assertTrue(HttpModePolicy.canTry(s, now + HttpModePolicy.TABLE_DISABLE_MS))
    }

    @Test
    fun aMissingTableThatTheWebViewDidNotFindEitherMakesTheTableOptional() {
        val s = HttpModePolicy.afterMissingTableCheck(HttpModeState(failures = 1, disabledUntil = now + 5), webViewHadTable = false, nowMs = now)

        assertTrue(s.tableOptional)
        assertTrue(HttpModePolicy.canTry(s, now))
        assertEquals(0, s.failures)
    }

    // ---------- причина пропуска и сброс паузы ----------

    @Test
    fun theSkipReasonIsFoundBeforeThePasswordIsRead() {
        assertEquals(null, HttpModePolicy.blockReason(true, HttpModeState(), now))
        assertEquals(HttpSkip.CONFIG_OFF, HttpModePolicy.blockReason(false, HttpModeState(), now))
        assertEquals(HttpSkip.PAUSED, HttpModePolicy.blockReason(true, HttpModeState(disabledUntil = now + 1), now))
        // выключено в конфиге важнее паузы
        assertEquals(HttpSkip.CONFIG_OFF, HttpModePolicy.blockReason(false, HttpModeState(disabledUntil = now + 1), now))
        // пауза закончилась ровно сейчас
        assertEquals(null, HttpModePolicy.blockReason(true, HttpModeState(disabledUntil = now), now))
    }

    @Test
    fun everySkipReasonHasOneReadableLogLine() {
        val paused = HttpModeState(disabledUntil = now + (23 * 60 + 10) * 60_000L)
        val config = HttpModePolicy.skipText(HttpSkip.CONFIG_OFF, HttpModeState(), now)
        val pause = HttpModePolicy.skipText(HttpSkip.PAUSED, paused, now)
        val login = HttpModePolicy.skipText(HttpSkip.NO_CREDENTIALS, HttpModeState(), now)

        assertTrue(config, config.startsWith("HTTP пропущен:") && config.contains("PortalHttpConfig.ENABLED"))
        assertTrue(pause, pause.startsWith("HTTP пропущен:") && pause.contains("23 ч 10 мин") && pause.contains("Полным обновлением"))
        assertTrue(login, login.startsWith("HTTP пропущен:") && login.contains("нет сохранённого входа"))
        for (line in listOf(config, pause, login)) assertTrue(line, !line.contains('\n'))
    }

    @Test
    fun thePauseLeftIsRoundedUpAndReadable() {
        assertEquals("меньше минуты", HttpModePolicy.pauseLeftText(0))
        assertEquals("меньше минуты", HttpModePolicy.pauseLeftText(-5))
        assertEquals("1 мин", HttpModePolicy.pauseLeftText(1_000))
        assertEquals("45 мин", HttpModePolicy.pauseLeftText(45 * 60_000L))
        assertEquals("2 ч", HttpModePolicy.pauseLeftText(2 * 3_600_000L))
        assertEquals("23 ч 10 мин", HttpModePolicy.pauseLeftText((23 * 60 + 10) * 60_000L))
        assertEquals("168 ч", HttpModePolicy.pauseLeftText(HttpModePolicy.TABLE_DISABLE_MS))
    }

    @Test
    fun clearingThePauseLetsHttpRunAtOnceAndKeepsWhatWeKnowAboutTheTable() {
        val twoFailures = HttpModePolicy.afterStructureFailure(HttpModePolicy.afterStructureFailure(HttpModeState(tableOptional = true), now), now)
        assertTrue(!HttpModePolicy.canTry(twoFailures, now + 1))

        val cleared = HttpModePolicy.clearPause(twoFailures)

        assertTrue(HttpModePolicy.canTry(cleared, now + 1))
        assertEquals(0, cleared.failures)
        assertEquals(0L, cleared.disabledUntil)
        assertTrue(cleared.tableOptional)
    }

    @Test
    fun theWeekLongTablePauseIsClearedToo() {
        val paused = HttpModePolicy.afterMissingTableCheck(HttpModeState(), webViewHadTable = true, nowMs = now)
        assertTrue(!HttpModePolicy.canTry(paused, now + 1))
        assertTrue(HttpModePolicy.canTry(HttpModePolicy.clearPause(paused), now + 1))
    }

    @Test
    fun theAppUpdateResetsThePauseOnlyWhenTheVersionChanged() {
        assertTrue(HttpModePolicy.shouldResetOnAppUpdate(storedVersionCode = 0, currentVersionCode = 1400))   // первый запуск этой логики
        assertTrue(HttpModePolicy.shouldResetOnAppUpdate(storedVersionCode = 1399, currentVersionCode = 1400)) // обновили
        assertTrue(!HttpModePolicy.shouldResetOnAppUpdate(storedVersionCode = 1400, currentVersionCode = 1400)) // обычный запуск
        assertTrue(!HttpModePolicy.shouldResetOnAppUpdate(storedVersionCode = 1399, currentVersionCode = 0))    // версию узнать не удалось
    }
}
