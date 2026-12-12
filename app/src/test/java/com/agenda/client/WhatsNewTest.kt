package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewTest {

    private fun info(code: Int, notes: String) = UpdateInfo(code, "0.$code", "https://x/y.apk", notes)

    // ---------- текст ----------

    @Test
    fun oneLinePerItemAndBulletsAreStripped() {
        val notes = "- Уведомления об оценках\n• Теза в целях\n* Оффлайн-кэш урока\n1. Окно «Что нового»\n2) Ещё"
        assertEquals(
            listOf("Уведомления об оценках", "Теза в целях", "Оффлайн-кэш урока", "Окно «Что нового»", "Ещё"),
            WhatsNewText.items(notes)
        )
    }

    @Test
    fun aSinglePhraseIsOneItem() {
        assertEquals(listOf("Исправлен баг с дескрипторами"), WhatsNewText.items("Исправлен баг с дескрипторами"))
    }

    @Test
    fun blanksAndRepeatsAreDropped() {
        assertEquals(listOf("A", "B"), WhatsNewText.items("\nA\n\n a \nB\n  \n"))
    }

    @Test
    fun emptyNotesGiveNoItems() {
        assertTrue(WhatsNewText.items(null).isEmpty())
        assertTrue(WhatsNewText.items("").isEmpty())
        assertTrue(WhatsNewText.items(" \n - \n").isEmpty())
    }

    @Test
    fun longLinesAndLongListsAreKeptWhole() {
        val long = "слово ".repeat(200).trim() // около 1200 символов
        assertEquals(listOf(long), WhatsNewText.items(long))

        val many = (1..30).map { "Пункт $it" }
        assertEquals(many, WhatsNewText.items(many.joinToString("\n")))
    }

    @Test
    fun theTextOfAnItemIsNeverChanged() {
        val tricky = "Исправлено: пропуски «Nu» -> «Da» (в т.ч. 1.5–2 балла); см. https://example.com/a?b=1&c=2"
        assertEquals(listOf(tricky), WhatsNewText.items("- " + tricky))
    }

    // ---------- размеры окна ----------

    @Test
    fun bodyTakesAtMostAboutHalfOfTheScreen() {
        assertEquals(1100, WhatsNewLayout.maxBodyHeightPx(2000))
        assertEquals(594, WhatsNewLayout.maxBodyHeightPx(1080)) // ландшафт: меньше места, но текст прокручивается
        assertTrue(WhatsNewLayout.maxBodyHeightPx(0) >= 1)
    }

    // ---------- чьи это пункты ----------

    @Test
    fun notesBelongToTheInstalledVersionOnly() {
        assertEquals(listOf("Новое"), WhatsNewPolicy.itemsFor(1300, info(1300, "Новое")))
        assertTrue(WhatsNewPolicy.itemsFor(1300, info(1400, "Про следующую версию")).isEmpty())
        assertTrue(WhatsNewPolicy.itemsFor(1300, info(1200, "Про старую")).isEmpty())
        assertTrue(WhatsNewPolicy.itemsFor(1300, null).isEmpty())
    }

    // ---------- когда показывать ----------

    private val items = listOf("Новое")

    @Test
    fun shownOnTheFirstLaunchOfANewerVersion() {
        assertTrue(WhatsNewPolicy.shouldShow(1300, 1200, installedAsUpdate = true, items = items))
        assertTrue(WhatsNewPolicy.shouldShow(1300, 1200, installedAsUpdate = false, items = items))
    }

    @Test
    fun notShownAgainOnTheSameVersion() {
        assertFalse(WhatsNewPolicy.shouldShow(1300, 1300, installedAsUpdate = true, items = items))
    }

    @Test
    fun notShownAfterADowngrade() {
        assertFalse(WhatsNewPolicy.shouldShow(1200, 1300, installedAsUpdate = true, items = items))
    }

    @Test
    fun nothingRecordedYetMeansShowOnlyIfItIsAnUpdateNotAFreshInstall() {
        assertTrue(WhatsNewPolicy.shouldShow(1300, 0, installedAsUpdate = true, items = items))
        assertFalse(WhatsNewPolicy.shouldShow(1300, 0, installedAsUpdate = false, items = items))
    }

    @Test
    fun noItemsNoDialog() {
        assertFalse(WhatsNewPolicy.shouldShow(1300, 1200, installedAsUpdate = true, items = emptyList()))
    }

    @Test
    fun seenVersionNeverGoesDown() {
        assertEquals(1300, WhatsNewPolicy.nextSeen(1300, 1200))
        assertEquals(1300, WhatsNewPolicy.nextSeen(1200, 1300))
        assertEquals(1300, WhatsNewPolicy.nextSeen(1300, 0))
    }

    @Test
    fun theButtonCountsDownFromThreeAndThenReturnsToTheUsualText() {
        assertEquals(3, WhatsNewCountdown.DELAY_SECONDS)
        assertEquals("Понятно (3)", WhatsNewCountdown.buttonLabel(3))
        assertEquals("Понятно (2)", WhatsNewCountdown.buttonLabel(2))
        assertEquals("Понятно (1)", WhatsNewCountdown.buttonLabel(1))
        assertEquals("Понятно", WhatsNewCountdown.buttonLabel(0))
        assertEquals("Понятно", WhatsNewCountdown.buttonLabel(-1))
    }

    @Test
    fun secondsAreRoundedUpSoTheFirstTickStillShowsThree() {
        assertEquals(3, WhatsNewCountdown.secondsLeft(3000))
        assertEquals(3, WhatsNewCountdown.secondsLeft(2999))
        assertEquals(3, WhatsNewCountdown.secondsLeft(2001))
        assertEquals(2, WhatsNewCountdown.secondsLeft(2000))
        assertEquals(1, WhatsNewCountdown.secondsLeft(1))
        assertEquals(0, WhatsNewCountdown.secondsLeft(0))
        assertEquals(0, WhatsNewCountdown.secondsLeft(-50))
    }
}
