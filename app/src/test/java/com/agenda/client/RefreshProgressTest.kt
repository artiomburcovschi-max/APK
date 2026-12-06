package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshProgressTest {

    @Test
    fun startsAtTheStageBase() {
        val p = RefreshProgress.advance(null, RefreshStage.OPENING)

        assertEquals(RefreshStage.OPENING, p.stage)
        assertEquals(5, p.percent)
    }

    @Test
    fun waitingCreepsInsideTheStageButNeverPastIt() {
        assertEquals(15, RefreshStage.PAGE_LOADED.percent(0))
        assertEquals(20, RefreshStage.PAGE_LOADED.percent(5))
        assertEquals(24, RefreshStage.PAGE_LOADED.percent(100)) // следующий этап начинается с 25
        assertEquals(78, RefreshStage.WAITING_TABLE.percent(8))  // 8 секунд ожидания таблицы, шаг 1
        assertEquals(79, RefreshStage.WAITING_TABLE.percent(100)) // дальше начинается листание месяцев (80)
        assertEquals(99, RefreshStage.SAVING.cap)
    }

    @Test
    fun pagingBackHasItsOwnStretchBetweenTheTableAndReading() {
        // раньше полоска стояла на 76% всё время листания месяцев; теперь у листания свой участок 80..89
        val order = RefreshStage.entries
        assertEquals(order.indexOf(RefreshStage.WAITING_TABLE) + 1, order.indexOf(RefreshStage.PAGING_BACK))
        assertEquals(order.indexOf(RefreshStage.PAGING_BACK) + 1, order.indexOf(RefreshStage.READING))
        assertEquals(80, RefreshStage.PAGING_BACK.percent(0))
        assertEquals(83, RefreshStage.PAGING_BACK.percent(3))
        assertEquals(89, RefreshStage.PAGING_BACK.percent(100))
        assertEquals(RefreshStage.PAGING_BACK, RefreshStage.fromName("PAGING_BACK"))
    }

    @Test
    fun theBarKeepsMovingWhileMonthsArePagedBack() {
        var p = RefreshProgress.advance(null, RefreshStage.WAITING_TABLE, 3) // 73: таблица нашлась
        val seen = mutableListOf(p.percent)
        for (second in 0..8) { // листание: сигнал каждую секунду
            p = RefreshProgress.advance(p, RefreshStage.PAGING_BACK, second)
            seen.add(p.percent)
        }
        assertEquals(seen.sorted(), seen) // не назад
        assertTrue(seen.last() > 76)      // и не стоит на 76
        assertEquals(88, seen.last())
        p = RefreshProgress.advance(p, RefreshStage.READING)
        assertEquals(90, p.percent)
    }

    @Test
    fun aLateTableSignalAfterPagingStartedIsIgnored() {
        var p = RefreshProgress.advance(null, RefreshStage.PAGING_BACK, 2) // 82
        p = RefreshProgress.advance(p, RefreshStage.WAITING_TABLE, 9)      // запоздавший
        assertEquals(RefreshStage.PAGING_BACK, p.stage)
        assertEquals(82, p.percent)
    }

    @Test
    fun stagesHaveNoTextLabels() {
        // в интерфейсе только проценты: у этапа нет текстового описания
        assertTrue(RefreshStage::class.java.declaredFields.none { it.name == "label" })
    }

    @Test
    fun progressNeverGoesBackwards() {
        var p = RefreshProgress.advance(null, RefreshStage.WAITING_TABLE, 4) // 74
        p = RefreshProgress.advance(p, RefreshStage.WAITING_TABLE, 1)        // меньше: остаётся 74
        assertEquals(74, p.percent)

        val late = RefreshProgress.advance(p, RefreshStage.PAGE_LOADED, 3)   // запоздавший ранний этап
        assertEquals(RefreshStage.WAITING_TABLE, late.stage)
        assertEquals(74, late.percent)
    }

    @Test
    fun nextStageMovesForward() {
        var p = RefreshProgress.advance(null, RefreshStage.SUBMITTED, 14)    // 69
        p = RefreshProgress.advance(p, RefreshStage.WAITING_TABLE, 0)        // 70
        assertEquals(70, p.percent)
        p = RefreshProgress.advance(p, RefreshStage.READING)
        assertEquals(90, p.percent)
        assertEquals(RefreshStage.READING, p.stage)
    }

    @Test
    fun stagesAreOrderedByPercent() {
        val bases = RefreshStage.entries.map { it.base }
        assertEquals(bases.sorted(), bases)
        assertTrue(RefreshStage.entries.all { it.percent(1000) <= 99 })
    }

    @Test
    fun unknownStageNameFromScriptIsIgnored() {
        assertEquals(RefreshStage.LOGGING_IN, RefreshStage.fromName("LOGGING_IN"))
        assertNull(RefreshStage.fromName("SOMETHING_NEW"))
        assertNull(RefreshStage.fromName(null))
    }

    // ---------- плавное движение полоски ----------

    @Test
    fun theLongerTheJumpTheLongerTheRide() {
        assertEquals(ProgressAnimation.MIN_MS, ProgressAnimation.durationMs(40, 41))   // совсем маленький шаг
        assertEquals(450L, ProgressAnimation.durationMs(70, 80))
        assertEquals(ProgressAnimation.MAX_MS, ProgressAnimation.durationMs(5, 99))    // огромный прыжок
        assertTrue(ProgressAnimation.durationMs(10, 30) < ProgressAnimation.durationMs(10, 60))
    }

    @Test
    fun nothingToAnimateWhenThePercentDoesNotGrow() {
        assertEquals(0L, ProgressAnimation.durationMs(50, 50))
        assertEquals(0L, ProgressAnimation.durationMs(80, 5)) // новое обновление началось сначала: просто сбрасываем
    }

    @Test
    fun outOfRangeValuesAreClamped() {
        assertEquals(0, ProgressAnimation.clamp(-5))
        assertEquals(100, ProgressAnimation.clamp(130))
        assertEquals(0L, ProgressAnimation.durationMs(150, 200))
    }

    // ---------- строка статуса без двойного процента ----------

    @Test
    fun statusNeverRepeatsThePercentWhileThePanelIsVisible() {
        assertEquals(RefreshStatusText.LOADING, RefreshStatusText.line(RefreshStatusText.LOADING, 76, panelHidden = false))
    }

    @Test
    fun statusCarriesThePercentOnlyWhenThePanelIsHidden() {
        assertEquals("Обновление… 76%", RefreshStatusText.line(RefreshStatusText.LOADING, 76, panelHidden = true))
    }

    @Test
    fun statusIsUntouchedWhenNothingIsLoading() {
        assertEquals("Данные от 05.12 10:00", RefreshStatusText.line("Данные от 05.12 10:00", null, panelHidden = true))
        assertEquals("Данные от 05.12 10:00", RefreshStatusText.line("Данные от 05.12 10:00", null, panelHidden = false))
    }

    @Test
    fun theLoadingTextHasNoDigitsSoThePanelIsTheOnlyPercent() {
        assertTrue(RefreshStatusText.LOADING.none { it.isDigit() || it == '%' })
    }
}
