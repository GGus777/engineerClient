package com.engineerclient.roomeditor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoomHistoryTest {
    @Test fun backAndForth() {
        val h = RoomHistory(0)
        for (i in 1..3) assertTrue(h.edited(i))
        assertEquals(listOf(2, 1), listOf(h.undo(), h.undo()))
        assertEquals(2, h.redo())
        assertEquals(2, h.now)
        assertTrue(h.edited(9))
        assertNull(h.redo(), "a new edit drops what was undone")
        assertEquals(listOf(2, 1, 0, null), List(4) { h.undo() })
    }

    @Test fun whatChangesNothingIsNoStep() {
        val h = RoomHistory(0)
        h.edited(1)
        assertFalse(h.edited(1))
        h.undo()
        // the store reports the undone state as an edit too
        assertFalse(h.edited(0))
        assertEquals(1, h.redo())
    }

    @Test fun depthIsBounded() {
        val h = RoomHistory(0, depth = 2)
        for (i in 1..5) h.edited(i)
        assertEquals(listOf(4, 3, null), List(3) { h.undo() })
    }

    @Test fun routesWithoutStepsAreEditsToo() {
        val none = RoomState(emptyList(), emptyMap())
        val route = RoomState(emptyList(), mapOf("A" to RouteDraft()))
        val door = RoomState(emptyList(), mapOf("A" to RouteDraft(setOf("0,0,N"))))
        assertEquals(listOf("a route added", "the doors of a route", "a route removed"), listOf(none.editTo(route), route.editTo(door), door.editTo(none)))
        assertEquals("the name of a route", RoomState(emptyList(), mapOf("A" to RouteDraft())).editTo(RoomState(emptyList(), mapOf("B" to RouteDraft()))))
        val h = RoomHistory(none)
        for (s in listOf(route, door, none)) h.edited(s)
        assertEquals(door, h.undo(), "back with its door")
    }
}
