package com.agenda.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostPolicyTest {

    @Test
    fun blocksYoutubeAndSubdomains() {
        assertTrue(HostPolicy.isBlocked("youtube.com"))
        assertTrue(HostPolicy.isBlocked("www.youtube.com"))
        assertTrue(HostPolicy.isBlocked("i.ytimg.com"))
        assertTrue(HostPolicy.isBlocked("img.icons8.com"))
        assertTrue(HostPolicy.isBlocked("WWW.YouTube.com"))
        assertTrue(HostPolicy.isBlocked("youtube.com."))
    }

    @Test
    fun neverBlocksThePortal() {
        assertFalse(HostPolicy.isBlocked("agenda.sime.md"))
        assertFalse(HostPolicy.isBlocked("sime.md"))
        assertFalse(HostPolicy.isBlocked("static.agenda.sime.md"))
    }

    @Test
    fun doesNotBlockLookalikes() {
        assertFalse(HostPolicy.isBlocked("notyoutube.com"))
        assertFalse(HostPolicy.isBlocked("youtube.com.example.org"))
        assertFalse(HostPolicy.isBlocked(""))
    }

    // ---------- тяжёлые файлы скрытого WebView ----------

    @Test
    fun imagesFontsAndMediaAreHeavy() {
        for (path in listOf(
            "/i/themes/logo.png", "/photo.JPG", "/a/b/c.jpeg", "/x.gif", "/x.webp", "/icon.svg", "/favicon.ico",
            "/fonts/app-icons.woff2", "/fonts/a.ttf", "/f.otf", "/f.eot", "/v/intro.mp4", "/s/ding.mp3"
        )) {
            assertTrue(path, HostPolicy.isHeavyAsset(path))
        }
    }

    @Test
    fun queryAndFragmentDoNotHideTheExtension() {
        assertTrue(HostPolicy.isHeavyAsset("/i/logo.png?v=2.1"))
        assertTrue(HostPolicy.isHeavyAsset("/fonts/a.woff2#iefix"))
    }

    @Test
    fun scriptsStylesAndPortalPagesAreNeverBlocked() {
        for (path in listOf(
            "/", "/ords/r/agenda/main/home", "/ords/r/agenda/main/calendar-info?p19_lesson_date=20.10.2026",
            "/i/libraries/apex/js/apex.min.js", "/i/themes/theme_42/css/Core.min.css", "/ords/wwv_flow.ajax",
            "/i/app.js?x=logo.png", "/png", "/dir.png/page", null, ""
        )) {
            assertFalse(path.toString(), HostPolicy.isHeavyAsset(path))
        }
    }

    @Test
    fun shouldBlockCombinesBothRules() {
        assertTrue(HostPolicy.shouldBlock("agenda.sime.md", "/i/logo.png"))
        assertTrue(HostPolicy.shouldBlock("www.youtube.com", "/embed/x"))
        assertFalse(HostPolicy.shouldBlock("agenda.sime.md", "/ords/r/agenda/main/home"))
    }

    @Test
    fun onlyThePortalItselfCountsAsThePortal() {
        assertTrue(HostPolicy.isPortalHost("agenda.sime.md"))
        assertTrue(HostPolicy.isPortalHost("AGENDA.SIME.MD."))
        assertTrue(HostPolicy.isPortalHost("api.agenda.sime.md"))
        assertFalse(HostPolicy.isPortalHost("evilagenda.sime.md"))
        assertFalse(HostPolicy.isPortalHost("agenda.sime.md.evil.com"))
        assertFalse(HostPolicy.isPortalHost("sime.md"))
        assertFalse(HostPolicy.isPortalHost(""))
        assertFalse(HostPolicy.isPortalHost(null))
    }
}

