package com.agenda.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionExpiryTest {

    @Test
    fun englishApexMessages() {
        assertTrue(SessionExpiry.looksExpired("Your session has ended. Click here to continue."))
        assertTrue(SessionExpiry.looksExpired("Session expired"))
        assertTrue(SessionExpiry.looksExpired("The session timed out."))
        assertTrue(SessionExpiry.looksExpired("Your session is no longer valid"))
    }

    @Test
    fun romanianMessagesWithAndWithoutDiacritics() {
        assertTrue(SessionExpiry.looksExpired("Sesiunea a expirat. Autentificați-vă din nou."))
        assertTrue(SessionExpiry.looksExpired("Sesiunea dvs. s-a încheiat"))
        assertTrue(SessionExpiry.looksExpired("Sesiune expirată"))
        assertTrue(SessionExpiry.looksExpired("SESIUNEA A EXPIRAT"))
    }

    @Test
    fun russianMessages() {
        assertTrue(SessionExpiry.looksExpired("Сессия завершена"))
        assertTrue(SessionExpiry.looksExpired("Время сеанса истекло"))
        assertTrue(SessionExpiry.looksExpired("Ваш сеанс недействителен"))
    }

    @Test
    fun textSpreadOverLinesAndSpacesStillMatches() {
        assertTrue(SessionExpiry.looksExpired("Your\n  session   has\nended"))
    }

    @Test
    fun ordinaryPortalPagesAreNotMistakenForAnExpiredSession() {
        assertFalse(SessionExpiry.looksExpired("Bine ați venit! Alegeți tipul de autentificare: Părinte Elev"))
        assertFalse(SessionExpiry.looksExpired("Note recente Matematică 9 Fizică 8"))
        assertFalse(SessionExpiry.looksExpired("Sesiunea de examene începe pe 5 iunie"))
        assertFalse(SessionExpiry.looksExpired("Сессия экзаменов начинается в июне"))
        assertFalse(SessionExpiry.looksExpired(""))
        assertFalse(SessionExpiry.looksExpired(null))
        assertFalse(SessionExpiry.looksExpired("   "))
    }

    @Test
    fun theSessionIsResetOnlyOncePerRefresh() {
        val expired = "Your session has ended"
        assertTrue(SessionExpiry.shouldReset(expired, resetsDone = 0))
        assertFalse(SessionExpiry.shouldReset(expired, resetsDone = SessionExpiry.MAX_RESETS))
        assertFalse(SessionExpiry.shouldReset("все хорошо", resetsDone = 0))
    }
}
