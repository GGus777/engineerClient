package com.engineerclient.roomeditor

import com.adm.clickgui.settings.impl.ListSetting
import com.adm.config.DungeonWaypointConfig
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.utils.Colors
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WaypointRulesTest {
    private fun wp(x: Int, type: WaypointType? = null) = DungeonWaypoint(BlockPos(x, 70, 0), Colors.MINECRAFT_GREEN, false, false, AABB(BlockPos.ZERO), type = type)
    // x = place in the list from 1
    private fun route(vararg types: WaypointType) = ArrayList<DungeonWaypoint>().also { l -> types.forEachIndexed { i, t -> RouteRules.add(l, wp(i + 1, t), "A") } }
    private fun numbers(l: List<DungeonWaypoint>) = WaypointRules.numbers(l).let { n -> l.map { n[it] } }
    private fun xs(l: List<DungeonWaypoint>) = l.map { it.blockPos.x }
    private fun legs(l: List<DungeonWaypoint>) = WaypointRules.legs(l).map { Triple(it.from.blockPos.x, it.to.blockPos.x, if (it.walk) "dashed" else "full") }

    @Test fun walkAndUnnumberedStepsTakeNoNumber() {
        val l = route(WaypointType.ETHERWARP, WaypointType.WALK, WaypointType.PRINCE, WaypointType.SECRET)
        assertEquals(listOf(1, null, null, 2), numbers(l))
        assertEquals(listOf(1, 2, null, 3), l.map { it.order }, "a walk point has a place, a Prince has none")
        RouteRules.setNumbered(l, l[2], true)
        assertEquals(listOf(1, null, 3, 2), numbers(l))
        RouteRules.move(l, l[1], 1)
        assertEquals(listOf(1, null, 3, 2), numbers(l), "moving a walk point changes no number")
    }

    @Test fun linesAreFullOnlyWhereYouWarp() {
        val l = route(WaypointType.SECRET, WaypointType.WALK, WaypointType.ETHERWARP, WaypointType.TP, WaypointType.BREAKWARP, WaypointType.BREAK, WaypointType.SUPERBOOM, WaypointType.PRINCE, WaypointType.CRYPT)
        assertEquals(
            listOf(Triple(1, 2, "dashed"), Triple(2, 3, "full"), Triple(3, 4, "full"), Triple(4, 5, "full"), Triple(5, 6, "dashed"), Triple(6, 7, "dashed"), Triple(7, 9, "dashed")),
            legs(l),
        )
    }

    @Test fun linesToDoneStepsGo() {
        val l = route(WaypointType.ETHERWARP, WaypointType.WALK, WaypointType.WALK, WaypointType.SECRET, WaypointType.CRYPT, WaypointType.WALK)
        l[3].isClicked = true
        assertEquals(listOf(Triple(4, 5, "dashed"), Triple(5, 6, "dashed")), legs(l), "the walk points on the way there too")
        l[4].isClicked = true
        assertEquals(listOf(Triple(5, 6, "dashed")), legs(l))
    }

    @Test fun longSecretsTakeTheirOwnAlong() {
        val l = route(WaypointType.ETHERWARP, WaypointType.WALK, WaypointType.BAT_KILL, WaypointType.WALK, WaypointType.SECRET, WaypointType.WALK, WaypointType.CRYPT)
        l[2] = l[2].copy(link = l[4].blockPos)
        assertSame(l, WaypointRules.withoutLong(listOf(l)).single())
        l[4] = l[4].copy(long = true)
        val left = WaypointRules.withoutLong(listOf(l)).single()
        assertEquals(listOf(1, 6, 7), xs(left))
        assertEquals(listOf(1, null, 2), numbers(left))
    }

    @Test fun linksReachOtherPacksAndGoOn() {
        val secret = wp(1, WaypointType.SECRET).copy(long = true)
        val second = wp(2, WaypointType.SECRET).copy(link = secret.blockPos)
        val third = wp(3, WaypointType.BREAK).copy(link = second.blockPos)
        val packs = listOf(listOf(secret, wp(9)), listOf(second, third, wp(8)))
        assertEquals(listOf(listOf(9), listOf(8)), WaypointRules.withoutLong(packs).map(::xs))
        assertEquals(listOf(2, 3), xs(WaypointRules.linked(packs.flatten(), secret)))
    }

    @Test fun linksInACircleEnd() {
        val a = wp(1, WaypointType.SECRET).copy(link = BlockPos(2, 70, 0))
        val b = wp(2, WaypointType.SECRET).copy(link = a.blockPos)
        assertEquals(listOf(2), xs(WaypointRules.linked(listOf(a, b), a)))
    }

    @Test fun onlySecretsTakeLinkedOnesAlong() {
        val l = listOf(wp(1, WaypointType.CRYPT).copy(long = true), wp(2, WaypointType.BREAK).copy(link = BlockPos(1, 70, 0)))
        assertEquals(listOf(2), xs(WaypointRules.withoutLong(listOf(l)).single()))
    }

    @Test fun aSecretGoesWithItsKind() {
        val pickups = listOf(SecretKind.CLICKED, SecretKind.ITEMS, SecretKind.BATS)
        for (k in SecretKind.entries) assertEquals(1, pickups.count { WaypointRules.takes(wp(1, WaypointType.SECRET).copy(secretKind = k), it) }, k.name)
        assertTrue(pickups.all { WaypointRules.takes(wp(1, WaypointType.SECRET), it) }, "no kind: any")
        assertTrue(pickups.none { WaypointRules.takes(wp(1, WaypointType.CRYPT).copy(secretKind = SecretKind.BAT), it) })
    }

    @Test fun labels() {
        fun label(w: DungeonWaypoint, n: Int? = null) = WaypointRules.label(w, n)
        assertEquals("Break", label(wp(1, WaypointType.BREAK)))
        assertEquals("§b3 §rSuperboom", label(wp(1, WaypointType.SUPERBOOM), 3))
        assertEquals("§b3 §rhere", label(wp(1, WaypointType.BREAK).copy(title = "here"), 3))
        assertEquals("§b3", label(wp(1, WaypointType.BREAK).copy(title = "here", hideText = true), 3))
        assertNull(label(wp(1, WaypointType.BREAK).copy(title = "here", hideText = true)))
        assertEquals("Mine", label(wp(1).copy(custom = "Mine")))
        for (t in listOf(null, WaypointType.NORMAL, WaypointType.SECRET, WaypointType.ETHERWARP)) assertNull(label(wp(1, t)), "unlabelled as before: $t")
    }

    @Test fun breakAndSuperboomAreOrdinarySteps() {
        for (t in listOf(WaypointType.BREAK, WaypointType.SUPERBOOM)) {
            assertEquals(listOf(1, 2), numbers(route(WaypointType.SECRET, t)))
            assertFalse(t.warps)
        }
    }

    private val type = object : TypeToken<MutableMap<String, MutableList<DungeonWaypoint>>>() {}.type
    private fun read(json: String): Map<String, List<DungeonWaypoint>> = DungeonWaypointConfig.gson.fromJson(json, type)
    private fun write(l: List<DungeonWaypoint>): String = DungeonWaypointConfig.gson.toJson(mapOf("Admin" to l))

    @Test fun newFieldsSurviveSaving() {
        val l = WaypointType.entries.map { wp(it.ordinal, it) } + SecretKind.entries.map { wp(20, WaypointType.SECRET).copy(secretKind = it) } +
            wp(30).copy(custom = "Mine", hideText = true, link = BlockPos(-4, 71, 12))
        assertEquals(l, read(write(l)).getValue("Admin"))
    }

    @Test fun oldPacksAreWrittenAsTheyWere() {
        val old = """{"Admin":[{"blockPos":{"x":1,"y":70,"z":0},"color":"#${Colors.MINECRAFT_GREEN.hex()}","filled":false,"depth":true,
            "aabb":{"minX":0.0,"minY":0.0,"minZ":0.0,"maxX":1.0,"maxY":1.0,"maxZ":1.0},"title":" a ","type":"SECRET"}]}"""
        assertEquals(JsonParser.parseString(old), JsonParser.parseString(write(read(old).getValue("Admin"))))
    }

    @Test fun unknownNamesReadAsNone() {
        val w = read(write(listOf(wp(1, WaypointType.SECRET).copy(secretKind = SecretKind.BAT))).replace("SECRET", "LATER").replace("BAT", "LATER")).getValue("Admin").single()
        assertNull(w.type)
        assertNull(w.secretKind)
    }

    @Test fun customTypesSurviveSaving() {
        val mine = CustomType("Mine", 0x8055FF55.toInt(), filled = true, numbered = false)
        val saved = ListSetting("Custom Waypoint Types", mutableListOf(mine)).write(Gson())
        val back = ListSetting("Custom Waypoint Types", mutableListOf<CustomType>()).also { it.read(saved, Gson()) }
        assertEquals(listOf(mine), back.value.toList())
    }

    @Test fun movedSecretsKeepTheirLinks() {
        val l = route(WaypointType.SECRET, WaypointType.BAT_KILL, WaypointType.SECRET)
        val old = l[0]
        l[1] = l[1].copy(link = old.blockPos, title = "here")
        RouteRules.add(l, wp(8, WaypointType.CRYPT).copy(link = old.blockPos), "B")
        assertTrue(WaypointRules.move(l, old, old.copy(blockPos = BlockPos(50, 70, 0))))
        assertEquals(listOf(50, 2, 3, 8), xs(l))
        assertEquals(listOf(1, 2, 3, 1), l.map { it.order })
        assertEquals(BlockPos(50, 70, 0), l[1].link)
        assertEquals(old.blockPos, l[3].link, "another route's own link")
        assertFalse(WaypointRules.move(l, old, old), "no longer in the list")
    }

    @Test fun linkStaysWithTheSecretLeftThere() {
        val l = route(WaypointType.SECRET, WaypointType.BAT_KILL)
        l[1] = l[1].copy(link = l[0].blockPos)
        l += wp(1, WaypointType.SECRET)
        WaypointRules.move(l, l[0], l[0].copy(blockPos = BlockPos(50, 70, 0)))
        assertEquals(1, l[1].link?.x)
    }

    @Test fun linkStaysWithAnotherPacksSecret() {
        val l = route(WaypointType.SECRET, WaypointType.BAT_KILL)
        l[1] = l[1].copy(link = l[0].blockPos)
        val to = l[0].copy(blockPos = BlockPos(50, 70, 0))
        assertTrue(WaypointRules.move(l, l[0], to, others = listOf(wp(1, WaypointType.SECRET))))
        assertEquals(listOf(50, 2), xs(l))
        assertEquals(1, l[1].link?.x)
    }

    @Test fun nextNumberLeavesWalkPointsOut() {
        val l = route(WaypointType.ETHERWARP, WaypointType.WALK, WaypointType.SECRET)
        assertEquals(3, WaypointRules.numberAt(l, "A", null))
        assertEquals(listOf(1, 2, 2, 3), (1..4).map { WaypointRules.numberAt(l, "A", it) })
        assertEquals(1, WaypointRules.numberAt(l, "B", null))
    }

    @Test fun editsAreNamed() {
        val l = route(WaypointType.ETHERWARP, WaypointType.SECRET)
        fun name(edit: (MutableList<DungeonWaypoint>) -> Unit) = WaypointRules.edit(l, ArrayList(l).also(edit))
        assertEquals("a waypoint added", name { RouteRules.add(it, wp(9), "A") })
        assertEquals("a waypoint removed", name { RouteRules.remove(it, it[0]) })
        assertEquals("2 waypoints removed", name { it.clear() })
        assertEquals("a waypoint moved", name { WaypointRules.move(it, it[0], it[0].copy(blockPos = BlockPos(5, 5, 5))) })
        assertEquals("the order of the steps", name { RouteRules.move(it, it[0], 1) })
        assertEquals("a waypoint changed", name { it[0] = it[0].copy(title = "x") })
        assertEquals("the doors of a route", name { RouteRules.assign(it, "0,0,N", "A") })
    }
}
