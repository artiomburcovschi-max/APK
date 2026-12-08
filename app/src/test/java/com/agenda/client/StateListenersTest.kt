package com.agenda.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateListenersTest {

    @Test
    fun everyListenerGetsTheNotification() {
        val hub = StateListeners()
        val log = mutableListOf<String>()
        hub.add { log.add("a") }
        hub.add { log.add("b") }
        hub.publish()
        assertEquals(listOf("a", "b"), log)
    }

    @Test
    fun aLaterListenerDoesNotReplaceAnEarlierOne() {
        // раньше слушатель в MainActivity был один: экран, подписавшийся позже, перетирал подписку другого
        val hub = StateListeners()
        var screen = 0
        var sheet = 0
        hub.add { screen++ }
        hub.add { sheet++ }
        hub.publish()
        assertEquals(1, screen)
        assertEquals(1, sheet)
    }

    @Test
    fun unsubscribeRemovesOnlyThatListener() {
        val hub = StateListeners()
        var a = 0
        var b = 0
        val removeA = hub.add { a++ }
        hub.add { b++ }
        removeA()
        hub.publish()
        assertEquals(0, a)
        assertEquals(1, b)
        assertEquals(1, hub.size)
    }

    @Test
    fun unsubscribingTwiceIsHarmless() {
        val hub = StateListeners()
        val remove = hub.add { }
        remove()
        remove()
        assertEquals(0, hub.size)
    }

    @Test
    fun theSameLambdaAddedTwiceIsTwoSubscriptions() {
        val hub = StateListeners()
        var n = 0
        val l: () -> Unit = { n++ }
        val r1 = hub.add(l)
        hub.add(l)
        r1()
        hub.publish()
        assertEquals(1, n)
    }

    @Test
    fun aListenerMayUnsubscribeItselfDuringTheNotification() {
        val hub = StateListeners()
        var calls = 0
        var remove: () -> Unit = {}
        remove = hub.add { calls++; remove() }
        var other = 0
        hub.add { other++ }
        hub.publish()
        hub.publish()
        assertEquals(1, calls)
        assertEquals(2, other)
    }

    @Test
    fun aListenerAddedDuringTheNotificationWaitsForTheNextOne() {
        val hub = StateListeners()
        var late = 0
        hub.add { hub.add { late++ } }
        hub.publish()
        assertEquals(0, late)
        hub.publish()
        assertEquals(1, late)
    }

    @Test
    fun aListenerRemovedByAnEarlierOneIsSkipped() {
        val hub = StateListeners()
        var second = 0
        var removeSecond: () -> Unit = {}
        hub.add { removeSecond() }
        removeSecond = hub.add { second++ }
        hub.publish()
        assertEquals(0, second)
    }

    @Test
    fun aFailingListenerDoesNotStopTheOthers() {
        val hub = StateListeners()
        var ok = 0
        assertNull(hub.lastError)
        hub.add { throw IllegalStateException("boom") }
        hub.add { ok++ }
        hub.publish()
        assertEquals(1, ok)
        assertTrue(hub.lastError is IllegalStateException)
    }
}
