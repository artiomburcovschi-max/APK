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
    fun longLinesAreCutAndTheListIsCapped() {
        val long = "x".repeat(500)
        val one = WhatsNewText.items(long).single()
        assertEquals(WhatsNewText.MAX_LENGTH, one.length)
        assertTrue(one.endsWith("…"))

        val many = (1..20).joinToString("\n") { "Пункт $it" }
        assertEquals(WhatsNewText.MAX_ITEMS, WhatsNewText.items(many).size)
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
}
