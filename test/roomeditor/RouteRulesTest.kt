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

    private val type = object : TypeToken<MutableMap<String, MutableList<DungeonWaypoint>>>() {}.type

    @Test fun packsWithoutRoutesAreWrittenAsBefore() {
        val json = DungeonWaypointConfig.gson.toJson(mapOf("Admin" to listOf(wp(1))))
        for (k in listOf("route", "order", "entries", "fallback", "long")) assertFalse("\"$k\"" in json, k)
    }

    @Test fun equalStepsKeepTheirOwnNumbers() {
        val l = ArrayList(listOf(wp(1), wp(2), wp(2)).map { it.copy(route = "A") })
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
