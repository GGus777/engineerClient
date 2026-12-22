package com.engineerclient.roomeditor

import com.adm.config.DungeonWaypointConfig
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.utils.Colors
import com.google.gson.reflect.TypeToken
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteRulesTest {
    private fun wp(x: Int) = DungeonWaypoint(BlockPos(x, 70, 0), Colors.MINECRAFT_GREEN, false, false, AABB(BlockPos.ZERO))
    private fun room() = ArrayList<DungeonWaypoint>().also { l ->
        RouteRules.add(l, wp(0), null)
        for (i in 1..3) RouteRules.add(l, wp(i), "A")
        for (i in 4..5) RouteRules.add(l, wp(i), "B")
    }

    @Test fun twoRoutesOverEveryVariant() {
        val l = room()
        for (v in listOf("0,0,N", "0,0,S")) RouteRules.assign(l, v, "A")
        RouteRules.assign(l, "0,0,E", "B")
        assertEquals(listOf("A", "A", "B"), listOf("0,0,N", "0,0,S", "0,0,E").map { RouteRules.pick(l, it) })
        RouteRules.assign(l, "0,0,S", "B")
        assertEquals("B", RouteRules.pick(l, "0,0,S"))
        assertEquals("A", RouteRules.pick(l, "0,0,N"))
    }

    @Test fun othersGetTheDefault() {
        val l = room()
        assertEquals("A", RouteRules.pick(l, "0,0,W"), "first route until one is chosen")
        RouteRules.setFallback(l, "B")
        assertEquals("B", RouteRules.pick(l, "0,0,W"))
        assertEquals("B", RouteRules.pick(l, null))
        RouteRules.assign(l, "0,0,W", "A")
        RouteRules.assign(l, "0,0,W", null)
        assertEquals("B", RouteRules.pick(l, "0,0,W"))
        assertNull(RouteRules.pick(listOf(wp(0)), "0,0,W"))
    }

    @Test fun unknownBuildTakesAnyOfThatDoor() {
        val l = room()
        RouteRules.assign(l, "0,0,N@Layers/v1", "B")
        assertEquals("B", RouteRules.pick(l, "0,0,N"))
        assertEquals("A", RouteRules.pick(l, "0,0,N@Layers"))
    }

    @Test fun buildFollowsItsDoorUnlessGivenItsOwn() {
        val l = room()
        RouteRules.assign(l, "0,0,N", "B")
        assertEquals("B", RouteRules.pick(l, "0,0,N@Layers/v1"))
        RouteRules.assign(l, "0,0,N@Layers/v1", "A")
        assertEquals("A", RouteRules.pick(l, "0,0,N@Layers/v1"))
        assertEquals("B", RouteRules.pick(l, "0,0,N@Layers"))
    }

    @Test fun oldWaypointsBecomeARoute() {
        val l = arrayListOf(wp(3), wp(1), wp(2))
        RouteRules.adopt(l, "Main")
        assertEquals(listOf(3 to 1, 1 to 2, 2 to 3), l.map { it.blockPos.x to it.order })
        assertTrue(l.all { it.route == "Main" })
    }

    @Test fun adoptedOnesKeepTheirTypesNumbering() {
        val l = arrayListOf(wp(1), wp(2).copy(custom = "Aside"), wp(3))
        RouteRules.adopt(l, "Main") { it.custom != "Aside" }
        assertEquals(listOf(1 to 1, 2 to null, 3 to 2), l.map { it.blockPos.x to it.order })
    }

    @Test fun stepsStayNumbered() {
        val l = room()
        RouteRules.assign(l, "0,0,N", "A")
        assertTrue(RouteRules.remove(l, l.first { it.route == "A" && it.order == 1 }))
        assertEquals(listOf(2 to 1, 3 to 2), l.filter { it.route == "A" }.map { it.blockPos.x to it.order })
        assertTrue(RouteRules.move(l, l.first { it.blockPos.x == 3 }, -1))
        assertEquals(listOf(2 to 2, 3 to 1), l.filter { it.route == "A" }.map { it.blockPos.x to it.order })
        assertFalse(RouteRules.move(l, l.first { it.blockPos.x == 3 }, -1))
        RouteRules.add(l, wp(9), "A")
        assertEquals(3, l.last().order)
        assertEquals(listOf("0,0,N"), l.last().entries, "a new step is for the route's variants too")
        assertTrue(RouteRules.shows(l.first(), "B") && !RouteRules.shows(l.last(), "B"))
    }

    @Test fun unnumberedStepsStayOutOfTheOrder() {
        val l = room()
        fun a() = l.filter { it.route == "A" }.map { it.blockPos.x to it.order }
        fun at(x: Int) = l.first { it.blockPos.x == x }
        assertTrue(RouteRules.setNumbered(l, at(2), false))
        assertFalse(RouteRules.setNumbered(l, at(2), false))
        assertEquals(listOf(1 to 1, 2 to null, 3 to 2), a())
        assertFalse(RouteRules.move(l, at(2), 1))
        assertTrue(RouteRules.move(l, at(1), 1))
        assertEquals(listOf(1 to 2, 2 to null, 3 to 1), a())
        assertTrue(RouteRules.remove(l, at(3)))
        assertEquals(listOf(1 to 1, 2 to null), a())
        assertTrue(RouteRules.remove(l, at(2)))
        assertEquals(listOf(1 to 1), a())
        assertEquals(listOf(4 to 1, 5 to 2), l.filter { it.route == "B" }.map { it.blockPos.x to it.order }, "other routes untouched")
    }

    @Test fun numberedAgainAtItsPlaceOrLast() {
        for ((at, want) in listOf(2 to listOf(1, 2, 3), null to listOf(1, 3, 2), 99 to listOf(1, 3, 2))) {
            val l = room()
            RouteRules.setNumbered(l, l.first { it.blockPos.x == 2 }, false)
            assertTrue(RouteRules.setNumbered(l, l.first { it.blockPos.x == 2 }, true, at))
            assertEquals(want, l.filter { it.route == "A" }.map { it.order })
        }
        val l = room()
        assertFalse(RouteRules.setNumbered(l, l.first(), true), "no route, no number")
        assertFalse(RouteRules.move(l, wp(1).copy(route = "A", order = 1), 1), "not in the list")
    }

    private fun order(l: List<DungeonWaypoint>, route: String = "A") = RouteRules.steps(l, route).map { it.blockPos.x }

    @Test fun insertedStepsGoInOneAfterTheOther() {
        val l = room()
        RouteRules.assign(l, "0,0,N", "A")
        val tail = RouteRules.stepsAfter(l, l.first { it.blockPos.x == 1 })!!
        for (x in 10..11) RouteRules.add(l, wp(x), "A", at = RouteRules.placeBefore(l, "A", tail))
        assertEquals(listOf(1, 10, 11, 2, 3), order(l))
        assertEquals((1..5).toList(), RouteRules.steps(l, "A").map { it.order })
        assertEquals(listOf(4, 5), order(l, "B"))
        assertTrue(RouteRules.steps(l, "A").all { it.entries == listOf("0,0,N") })
        RouteRules.add(l, wp(12), "A", numbered = false, at = 2)
        assertEquals(listOf(1, 10, 11, 2, 3), order(l), "one without a number moves nothing")
        assertNull(RouteRules.stepsAfter(l, l.last()))
        assertNull(RouteRules.stepsAfter(l, l.first()))
    }

    @Test fun insertPlaceStaysPutThroughOtherEdits() {
        fun after(inserted: Boolean = false, edit: (MutableList<DungeonWaypoint>) -> Unit): Int {
            val l = ArrayList<DungeonWaypoint>()
            for (i in 1..5) RouteRules.add(l, wp(i), "A")
            val before = ArrayList(l)
            edit(l)
            return RouteRules.stepsAfterEdit(before, l, "A", 3, inserted)
        }
        fun gone(x: Int) = after { l -> RouteRules.remove(l, l.first { it.blockPos.x == x }) }
        assertEquals(listOf(3, 3, 2, 2, 2), (1..5).map(::gone), "steps gone before it, right after it, further on")
        assertEquals(3, after(inserted = true) { RouteRules.add(it, wp(9), "A", at = 3) }, "inserted there")
        assertEquals(4, after { RouteRules.add(it, wp(9), "A", at = 3) }, "the step right after it brought back")
        assertEquals(1, RouteRules.placeBefore(emptyList(), "A", 2), "steps gone behind its back")
        assertEquals(4, after { RouteRules.add(it, wp(9), "A") }, "added at the end")
        assertEquals(3, after { RouteRules.add(it, wp(9), "B") })
        assertEquals(0, after { it.clear() })
    }

    private val type = object : TypeToken<MutableMap<String, MutableList<DungeonWaypoint>>>() {}.type

    @Test fun packsWithoutRoutesAreWrittenAsBefore() {
        val json = DungeonWaypointConfig.gson.toJson(mapOf("Admin" to listOf(wp(1))))
        for (k in listOf("route", "order", "entries", "fallback", "long")) assertFalse("\"$k\"" in json, k)
    }

    @Test fun equalStepsKeepTheirOwnNumbers() {
        val l = ArrayList(listOf(1 to 1, 2 to 2, 2 to 2).map { (x, n) -> wp(x).copy(route = "A", order = n) })
        assertTrue(RouteRules.remove(l, l[0]))
        assertEquals(listOf(1, 2), l.map { it.order })
    }

    @Test fun routesSurviveSaving() {
        val l = room()
        RouteRules.assign(l, "0,0,N", "B"); RouteRules.setFallback(l, "A")
        l.replaceAll { if (it.blockPos.x == 5) it.copy(long = true) else it }
        val back: Map<String, List<DungeonWaypoint>> = DungeonWaypointConfig.gson.fromJson(DungeonWaypointConfig.gson.toJson(mapOf("Admin" to l)), type)
        fun key(w: DungeonWaypoint) = listOf(w.blockPos, w.route, w.order, w.entries, w.fallback, w.long)
        assertEquals(l.map(::key), back.getValue("Admin").map(::key))
    }
}
