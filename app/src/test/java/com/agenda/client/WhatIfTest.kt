package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhatIfTest {

    private fun s(name: String, vararg scores: Int) = SubjectScores(name, scores.toList())

    @Test
    fun subjectAndOverallChangeAfterAGrade() {
        // A: (8+9)/2 = 8.5, B: 10, общий 9.25. Добавляем в A десятку: A = 9.0, общий (9 + 10)/2 = 9.5
        val lines = WhatIf.compute(listOf(s("A", 8, 9), s("B", 10)), "A", listOf(10))!!

        assertEquals("Предмет: 8.50 → 9.00", lines[0].text)
        assertEquals("+0.50", lines[0].deltaText)
        assertEquals(Tone.GOOD, lines[0].tone)
        assertEquals("Общий средний: 9.25 → 9.50", lines[1].text)
        assertEquals("+0.25", lines[1].deltaText)
    }

    @Test
    fun overallWeightsEverySubjectEquallyNotByGradeCount() {
        // у A четыре оценки, у B одна: общий всё равно среднее из двух средних
        val lines = WhatIf.compute(listOf(s("A", 8, 8, 8, 8), s("B", 10)), "B", listOf(6))!!

        assertEquals(9.0, lines[1].before, 0.0001) // (8 + 10)/2
        assertEquals(8.0, lines[1].after, 0.0001)  // B стал 8, общий (8 + 8)/2
    }

    @Test
    fun lowGradeIsBadAndNoChangeIsNeutral() {
        val down = WhatIf.compute(listOf(s("A", 9, 9)), "A", listOf(5))!![0]
        assertEquals(Tone.BAD, down.tone)
        assertEquals("-1.33", down.deltaText) // (9 + 9 + 5) / 3 = 7.67 против 9.00

        val same = WhatIf.compute(listOf(s("A", 8, 8)), "A", listOf(8))!![0]
        assertEquals(Tone.NEUTRAL, same.tone)
        assertEquals("без изменений", same.deltaText)
    }

    @Test
    fun noGradesAddedMeansNoChange() {
        val lines = WhatIf.compute(listOf(s("A", 7, 8)), "A", emptyList())!!

        assertEquals(Tone.NEUTRAL, lines[0].tone)
        assertEquals(Tone.NEUTRAL, lines[1].tone)
    }

    @Test
    fun unknownSubjectGivesNull() {
        assertNull(WhatIf.compute(listOf(s("A", 8)), "Z", listOf(10)))
    }

    @Test
    fun addedTextListsGrades() {
        assertEquals("Если получить: 10, 9", WhatIf.addedText(listOf(10, 9)))
        assertEquals("", WhatIf.addedText(emptyList()))
    }

    // ---------- вместе с тезой: один сценарий «оценки + теза» ----------

    private val eps = 0.0001

    // A: 8, 8 (средний 8), B: 10. Сейчас общий (8 + 10) / 2 = 9
    private val subjects = listOf(s("A", 8, 8), s("B", 10))

    @Test
    fun withoutAThesisTheTwoLinesStayAsBefore() {
        val lines = WhatIf.compute(subjects, "A", listOf(10), thesis = null)!!
        assertEquals(listOf("Предмет", "Общий средний"), lines.map { it.label })
    }

    @Test
    fun thesisAloneShowsWhatItDoesToTheFinalAndToTheOverall() {
        // теза 9: итог A = (8 + 9) / 2 = 8.5; общий (10 + 8.5) / 2 = 9.25 против 9.0
        val lines = WhatIf.compute(subjects, "A", emptyList(), thesis = 9)!!
        assertEquals(listOf("Итог с тезой 9", "Общий средний с тезами"), lines.map { it.label })
        assertEquals(8.0, lines[0].before, eps)
        assertEquals(8.5, lines[0].after, eps)
        assertEquals(9.0, lines[1].before, eps)
        assertEquals(9.25, lines[1].after, eps)
        assertEquals(Tone.GOOD, lines[1].tone)
    }

    @Test
    fun gradesAndThesisTogetherAreOneScenario() {
        // «если получу 10 и по тезе 9»: средний A = (8 + 8 + 10) / 3 = 8.6667, итог (8.6667 + 9) / 2 = 8.8333,
        // общий (10 + 8.8333) / 2 = 9.4167 против 9.0
        val lines = WhatIf.compute(subjects, "A", listOf(10), thesis = 9)!!
        assertEquals(listOf("Итог с тезой 9", "Средний без тезы", "Общий средний с тезами"), lines.map { it.label })
        assertEquals(8.0, lines[0].before, eps)
        assertEquals((26.0 / 3 + 9) / 2, lines[0].after, eps)
        assertEquals(8.0, lines[1].before, eps)
        assertEquals(26.0 / 3, lines[1].after, eps)
        assertEquals(9.0, lines[2].before, eps)
        assertEquals((10 + (26.0 / 3 + 9) / 2) / 2, lines[2].after, eps)
    }

    @Test
    fun aWeakThesisPullsTheFinalDownEvenWithGoodGrades() {
        // две десятки поднимают средний до 9, но теза 3 тянет итог вниз: (9 + 3) / 2 = 6
        val lines = WhatIf.compute(listOf(s("A", 8, 8)), "A", listOf(10, 10), thesis = 3)!!
        assertEquals(6.0, lines[0].after, eps)
        assertEquals(Tone.BAD, lines[0].tone)
        assertEquals(Tone.GOOD, lines[1].tone) // сами оценки средний подняли
    }

    @Test
    fun noThesisChosenMeansNoThesisEvenIfOthersHaveOne() {
        val lines = WhatIf.compute(subjects, "A", listOf(10), thesis = null, theses = mapOf("A" to 3))!!
        assertEquals("Предмет", lines[0].label) // запись самого предмета в theses игнорируется
        assertEquals(26.0 / 3, lines[0].after, eps)
        assertEquals("Общий средний", lines.last().label)
    }

    @Test
    fun theThesisOfAnotherSubjectCountsInBothBeforeAndAfter() {
        // B: (6 + 10) / 2 = 8 в «сейчас» и в «потом». A: 8 -> 9 (добавили 10), общий до (8 + 8)/2 = 8, после (9 + 8)/2 = 8.5
        val lines = WhatIf.compute(listOf(s("A", 8), s("B", 6)), "A", listOf(10), theses = mapOf("B" to 10))!!
        assertEquals("Общий средний с тезами", lines.last().label)
        assertEquals(8.0, lines.last().before, eps)
        assertEquals(8.5, lines.last().after, eps)
    }

    @Test
    fun anotherSubjectsThesisAndTheScenarioThesisWorkTogether() {
        // B с тезой 10: (6 + 10)/2 = 8. A: 8 -> тезой 10 итог 9. Общий до (8 + 8)/2 = 8, после (9 + 8)/2 = 8.5
        val lines = WhatIf.compute(listOf(s("A", 8), s("B", 6)), "A", emptyList(), thesis = 10, theses = mapOf("B" to 10))!!
        assertEquals(8.0, lines.last().before, eps)
        assertEquals(8.5, lines.last().after, eps)
    }

    @Test
    fun nonsenseThesisIsTreatedAsNoThesis() {
        for (bad in listOf(0, 11, -3)) {
            val lines = WhatIf.compute(subjects, "A", listOf(10), thesis = bad)!!
            assertEquals(listOf("Предмет", "Общий средний"), lines.map { it.label })
        }
    }

    @Test
    fun everyThesisAndGradeCombinationAddsUp() {
        val scenarios = listOf(emptyList(), listOf(10), listOf(5, 6), listOf(9, 9, 9))
        for (added in scenarios) {
            for (thesis in listOf<Int?>(null) + (1..10)) {
                val lines = WhatIf.compute(subjects, "A", added, thesis)!!
                val avg = (listOf(8, 8) + added).average()
                val expectedSubject = ThesisMath.finalGrade(avg, thesis)
                val expectedOverall = (10.0 + expectedSubject) / 2
                assertEquals("subject $added/$thesis", expectedSubject, lines.first().after, eps)
                assertEquals("overall $added/$thesis", expectedOverall, lines.last().after, eps)
                assertEquals("overall before $added/$thesis", 9.0, lines.last().before, eps)
            }
        }
    }

    @Test
    fun theLinesCountDependsOnWhatWasChosen() {
        assertEquals(2, WhatIf.compute(subjects, "A", listOf(10), null)!!.size)
        assertEquals(2, WhatIf.compute(subjects, "A", emptyList(), 9)!!.size)
        assertEquals(3, WhatIf.compute(subjects, "A", listOf(10), 9)!!.size)
    }

    @Test
    fun subjectWithoutGradesIsNotInTheScenario() {
        assertNull(WhatIf.compute(listOf(s("A"), s("B", 9)), "A", emptyList(), 9))
    }

    @Test
    fun scenarioTextTellsGradesAndThesisTogether() {
        assertEquals("", WhatIf.scenarioText(emptyList(), null))
        assertEquals("Если получить: 10, 9", WhatIf.scenarioText(listOf(10, 9), null))
        assertEquals("Если по тезе 9", WhatIf.scenarioText(emptyList(), 9))
        assertEquals("Если получить: 10 и по тезе 9", WhatIf.scenarioText(listOf(10), 9))
        assertEquals("Если получить: 10", WhatIf.scenarioText(listOf(10), 0)) // мусорная теза не в счёт
    }
}

