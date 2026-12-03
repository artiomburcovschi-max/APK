package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Оценка за сессию (тезу) в итоге, цели и «А что если». */
class ThesisMathTest {

    private val eps = 0.0001
    private fun s(name: String, vararg scores: Int) = SubjectScores(name, scores.toList())

    // ---------- итог ----------

    @Test
    fun finalIsTheMeanOfAverageAndThesis() {
        assertEquals(9.0, ThesisMath.finalGrade(8.0, 10), eps)
        assertEquals(7.25, ThesisMath.finalGrade(8.5, 6), eps)
    }

    @Test
    fun noThesisOrNonsenseThesisLeavesTheAverage() {
        assertEquals(8.5, ThesisMath.finalGrade(8.5, null), eps)
        assertEquals(8.5, ThesisMath.finalGrade(8.5, 0), eps)
        assertEquals(8.5, ThesisMath.finalGrade(8.5, 11), eps)
    }

    @Test
    fun thesisTextIsAWholeGradeFromOneToTen() {
        assertEquals(9, ThesisMath.parse(" 9 "))
        assertEquals(10, ThesisMath.parse("10"))
        assertNull(ThesisMath.parse(""))
        assertNull(ThesisMath.parse(null))
        assertNull(ThesisMath.parse("9.5"))
        assertNull(ThesisMath.parse("0"))
        assertNull(ThesisMath.parse("11"))
        assertNull(ThesisMath.parse("abc"))
    }

    @Test
    fun requiredAverageIsTwiceTheTargetMinusThesis() {
        assertEquals(800L, ThesisMath.requiredAverage100(900, 10)) // цель 9, теза 10: средний 8
        assertEquals(1000L, ThesisMath.requiredAverage100(900, 8)) // нужен 10
        assertEquals(1100L, ThesisMath.requiredAverage100(950, 8)) // выше десяти: недостижимо
        assertEquals(-100L, ThesisMath.requiredAverage100(450, 10)) // хватит любого среднего
    }

    // ---------- цель ----------

    @Test
    fun withoutThesisThePlanIsTheOldOne() {
        val a = GoalPlanner.plan(listOf(8, 9, 7), 8.5)
        val b = GoalPlanner.plan(listOf(8, 9, 7), 8.5, null)
        assertEquals(a, b)
        assertEquals(8.5, a.requiredAverage, eps)
        assertNull(a.thesis)
    }

    @Test
    fun aHighThesisLowersWhatTheAverageMustBe() {
        // средний 8, теза 10: итог уже 9, то есть цель 9 достигнута
        val plan = GoalPlanner.plan(listOf(8, 8), 9.0, 10)
        assertEquals(GoalStatus.ACHIEVED, plan.status)
        assertEquals(8.0, plan.requiredAverage, eps)
        assertEquals(9.0, plan.finalNow, eps)
        assertEquals(10, plan.thesis)
    }

    @Test
    fun targetNeedsExtraGradesAndTheyReallyReachTheFinalTarget() {
        // средний 8, теза 9, цель итога 9: нужен средний 9, две десятки: (8+8+10+10)/4 = 9, итог (9+9)/2 = 9
        val plan = GoalPlanner.plan(listOf(8, 8), 9.0, 9)
        assertEquals(GoalStatus.REACHABLE, plan.status)
        assertEquals(listOf(GradeCount(10, 2)), plan.options)
        assertEquals(9.0, plan.requiredAverage, eps)
        val after = listOf(8, 8, 10, 10).average()
        assertEquals(9.0, ThesisMath.finalGrade(after, 9), eps)
    }

    @Test
    fun theSameGradesWithoutThesisNeedMoreOrLess() {
        val without = GoalPlanner.plan(listOf(8, 8), 9.0)
        val strong = GoalPlanner.plan(listOf(8, 8), 9.0, 10)
        val weak = GoalPlanner.plan(listOf(8, 8), 9.0, 7)
        assertEquals(GoalStatus.REACHABLE, without.status)
        assertEquals(GoalStatus.ACHIEVED, strong.status)
        assertEquals(GoalStatus.UNREACHABLE, weak.status) // нужен средний 11
    }

    @Test
    fun whenEvenAllTensCannotHelpItIsUnreachable() {
        val plan = GoalPlanner.plan(listOf(9, 9), 9.5, 9) // нужен средний 10
        assertEquals(GoalStatus.UNREACHABLE, plan.status)
        assertEquals(10.0, plan.requiredAverage, eps)
        val worse = GoalPlanner.plan(listOf(9, 9), 9.5, 8) // нужен 11
        assertEquals(GoalStatus.UNREACHABLE, worse.status)
        assertEquals(11.0, worse.requiredAverage, eps)
    }

    @Test
    fun aThesisSoStrongAnyGradesDo() {
        val plan = GoalPlanner.plan(listOf(2, 3), 4.5, 10) // нужен средний -1
        assertEquals(GoalStatus.ACHIEVED, plan.status)
        assertTrue(plan.options.isEmpty())
        assertTrue(GoalText.sections(plan).single().title.contains("Любые оценки"))
    }

    @Test
    fun badThesisIsIgnoredLikeNoThesis() {
        assertEquals(GoalPlanner.plan(listOf(8, 9), 9.0), GoalPlanner.plan(listOf(8, 9), 9.0, 0).copy(thesis = null))
        assertNull(GoalPlanner.plan(listOf(8, 9), 9.0, 11).thesis)
    }

    @Test
    fun targetOutsideTheRangeIsStillInvalidWithAThesis() {
        assertEquals(GoalStatus.INVALID_TARGET, GoalPlanner.plan(listOf(8, 9), 11.0, 9).status)
        assertEquals(GoalStatus.NO_DATA, GoalPlanner.plan(emptyList(), 9.0, 9).status)
    }

    @Test
    fun seriesWithThesisStayConsistent() {
        // каждая серия из k оценок с суммой не меньше minSum действительно доводит итог до цели
        val scores = listOf(7, 8, 8)
        val plan = GoalPlanner.plan(scores, 8.5, 9)
        assertEquals(GoalStatus.REACHABLE, plan.status)
        for (option in plan.series) {
            val avg = (scores.sum() + option.minSum).toDouble() / (scores.size + option.count)
            assertTrue("k=${option.count}", ThesisMath.finalGrade(avg, 9) >= 8.5 - eps)
            val one = (scores.sum() + option.minSum - 1).toDouble() / (scores.size + option.count)
            assertTrue("k=${option.count} на единицу меньше уже не хватает", ThesisMath.finalGrade(one, 9) < 8.5 - eps)
        }
    }

    // ---------- «А что если» ----------

    @Test
    fun whatIfWithoutThesisHasTheTwoOldLines() {
        val lines = WhatIf.compute(listOf(s("A", 8, 9), s("B", 10)), "A", listOf(10))!!
        assertEquals(listOf("Предмет", "Общий средний"), lines.map { it.label })
    }

    @Test
    fun whatIfShowsTheFinalWithAThesisTheTeacherHasNotGivenYet() {
        // A: (8+9)/2 = 8.5; теза 10 даёт итог 9.25; B = 10, общий (9.25 + 10)/2 = 9.625
        val lines = WhatIf.compute(listOf(s("A", 8, 9), s("B", 10)), "A", emptyList(), thesis = 10)!!
        assertEquals(listOf("Предмет", "Итог с тезой 10", "Общий средний с тезами"), lines.map { it.label })
        assertEquals(8.5, lines[0].after, eps)
        assertEquals(9.25, lines[1].after, eps)
        assertEquals(9.625, lines[2].after, eps)
    }

    @Test
    fun whatIfAddedGradesMoveTheFinalToo() {
        val lines = WhatIf.compute(listOf(s("A", 8, 8)), "A", listOf(10, 10), thesis = 8)!!
        assertEquals(8.0, lines[1].before, eps)   // (8+8)/2
        assertEquals(8.5, lines[1].after, eps)    // средний 9, итог (9+8)/2
    }

    @Test
    fun otherSubjectsUseTheirSavedThesisInTheOverall() {
        val subjects = listOf(s("A", 8), s("B", 6))
        val lines = WhatIf.compute(subjects, "A", listOf(10), theses = mapOf("B" to 10))!!
        // B: (6+10)/2 = 8; A: 8 -> 9; общий до (8+8)/2 = 8, после (9+8)/2 = 8.5
        assertEquals("Общий средний с тезами", lines.last().label)
        assertEquals(8.0, lines.last().before, eps)
        assertEquals(8.5, lines.last().after, eps)
    }

    @Test
    fun theThesisTypedNowWinsOverTheSavedOneForThisSubject() {
        val lines = WhatIf.compute(listOf(s("A", 8)), "A", emptyList(), thesis = 10, theses = mapOf("A" to 6))!!
        assertEquals(9.0, lines[1].after, eps)
    }

    // ---------- тексты ----------

    @Test
    fun currentLineMentionsTheFinalWithAThesis() {
        assertEquals("Сейчас: 8.50 · 2 оценки", GoalText.current(listOf(8, 9)))
        assertEquals("Сейчас: 8.50 · 2 оценки · с тезой 10: 9.25", GoalText.current(listOf(8, 9), 10))
    }

    @Test
    fun noteExplainsTheThesisOnlyWhenOneIsUsed() {
        assertEquals(GoalText.NOTE, GoalText.noteFor(false))
        assertTrue(GoalText.noteFor(false, thesis = true).contains("среднее между средним баллом и оценкой за тезу"))
    }

    @Test
    fun thesisVerdictsAndSections() {
        val reachable = GoalPlanner.plan(listOf(8, 8), 9.0, 9)
        val sections = GoalText.sections(reachable)
        assertTrue(sections.first().title.startsWith("С тезой 9 нужен средний не ниже 9.00"))
        assertEquals(3, sections.size) // про тезу, одной оценкой, серией

        val unreachable = GoalPlanner.plan(listOf(9, 9), 9.5, 8)
        assertTrue(GoalText.verdict(unreachable).text.contains("выше 10"))
        val exactlyTen = GoalPlanner.plan(listOf(9, 9), 9.5, 9)
        assertTrue(GoalText.verdict(exactlyTen).text.contains("10.00"))
        assertEquals(Tone.BAD, GoalText.verdict(exactlyTen).tone)
    }

    @Test
    fun equalGradeRowTalksAboutTheRequiredAverageNotTheTarget() {
        // цель итога 9, теза 9: нужен средний 9, одни девятки его не поднимут
        val rows = GoalText.sections(GoalPlanner.plan(listOf(8, 8), 9.0, 9))[1].rows
        assertTrue(rows.last().hint.contains("9.00"))
    }
}
