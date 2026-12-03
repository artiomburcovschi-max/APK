package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class LessonDetailsCacheTest {

    private val zone = TimeZone.getTimeZone("UTC")
    private val hour = 3600_000L
    private val day = 24 * hour

    private fun details(topic: String = "Тема", date: String = "2026-11-04") = LessonDetails(
        date, 3, "Istorie", topic, "Сообщение", "10", "стр. 60-62", "2026-11-06", "02.11.2026 18:23",
        "2026-11-02", false, true, "https://meet.example/abc"
    )

    // ---------- JSON ----------

    @Test
    fun everythingSurvivesAWriteAndRead() {
        val map = mapOf(
            "2026-11-04|3|Istorie" to CachedDetails(details(), 1_000L),
            "2026-11-05|1|Matematică" to CachedDetails(
                details("Строка с \"кавычками\", переносом\nи \\ слэшем", "2026-11-05").copy(
                    homeworkFor = null, homeworkPostedOn = null, meetingLink = null, isThesis = false, isSummative = true
                ),
                2_000L
            )
        )
        assertEquals(map, LessonDetailsJson.fromJson(LessonDetailsJson.toJson(map)))
    }

    @Test
    fun missingOptionalFieldsComeBackAsNullNotAsTheWordNull() {
        val back = LessonDetailsJson.fromJson(
            LessonDetailsJson.toJson(mapOf("k" to CachedDetails(details().copy(homeworkFor = null, meetingLink = null), 1L)))
        )["k"]!!.details
        assertNull(back.homeworkFor)
        assertNull(back.meetingLink)
    }

    @Test
    fun brokenFileOrUnknownVersionMeansEmpty() {
        assertTrue(LessonDetailsJson.fromJson("").isEmpty())
        assertTrue(LessonDetailsJson.fromJson("{not json").isEmpty())
        assertTrue(LessonDetailsJson.fromJson("""{"v":99,"items":[]}""").isEmpty())
        assertTrue(LessonDetailsJson.fromJson("""{"items":[]}""").isEmpty())
    }

    @Test
    fun oneBadRecordDoesNotKillTheOthers() {
        val good = LessonDetailsJson.toJson(mapOf("ok" to CachedDetails(details(), 5L)))
        val broken = good.replace("""{"k":"ok",""", """{"k":"bad","at":"not a number","d":"x"},{"k":"ok",""")
        val read = LessonDetailsJson.fromJson(broken)
        assertEquals(setOf("ok"), read.keys)
    }

    // ---------- сколько хранить ----------

    @Test
    fun oldRecordsAreDropped() {
        val now = 200 * day
        val map = mapOf(
            "old" to CachedDetails(details(), now - 121 * day),
            "fresh" to CachedDetails(details(), now - 5 * day)
        )
        assertEquals(setOf("fresh"), DetailsCachePolicy.trim(map, now).keys)
    }

    @Test
    fun onlyTheNewestRecordsStayWhenThereAreTooMany() {
        val now = 100 * day
        val map = (1..5).associate { "k$it" to CachedDetails(details(), now - it * hour) }
        assertEquals(setOf("k1", "k2", "k3"), DetailsCachePolicy.trim(map, now, maxEntries = 3).keys)
    }

    @Test
    fun aRecordFromTheFutureIsKeptBecauseTheClockMayHaveMoved() {
        val now = 100 * day
        val map = mapOf("k" to CachedDetails(details(), now + hour))
        assertEquals(setOf("k"), DetailsCachePolicy.trim(map, now).keys)
    }

    // ---------- подпись времени ----------

    @Test
    fun ageLabelsReadLikeAHuman() {
        val now = 10 * day + 15 * hour // 15:00
        assertEquals("только что", DetailsAge.label(now - 20_000, now, zone))
        assertEquals("5 мин назад", DetailsAge.label(now - 5 * 60_000, now, zone))
        assertEquals("сегодня в 12:00", DetailsAge.label(now - 3 * hour, now, zone))
        assertEquals("вчера в 18:00", DetailsAge.label(now - day + 3 * hour, now, zone)) // 18:00 накануне
        assertEquals("06.01 в 15:00", DetailsAge.label(now - 5 * day, now, zone))
    }

    @Test
    fun aTimeFromTheFutureShowsTheDateNotNonsense() {
        val now = 10 * day + 15 * hour
        assertEquals("12.01 в 15:00", DetailsAge.label(now + day, now, zone))
    }
}
