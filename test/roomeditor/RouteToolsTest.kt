package com.engineerclient.roomeditor

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType.*
import com.adm.features.impl.dungeon.dungeonwaypoints.NextStep
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.utils.Colors
import com.google.gson.Gson
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RouteToolsTest {
    private fun wp(x: Int, type: WaypointType? = null, kind: SecretKind? = null) =
        DungeonWaypoint(BlockPos(x, 70, 0), Colors.MINECRAFT_GREEN, false, false, AABB(BlockPos.ZERO), type = type, secretKind = kind)
    private fun route(vararg types: WaypointType) = ArrayList<DungeonWaypoint>().also { l -> types.forEachIndexed { i, t -> RouteRules.add(l, wp(i + 1, t), "A") } }
    private fun site(x: Int, kind: SecretKind) = RouteCover.Site(kind, BlockPos(x, 70, 0))

    @AfterTest fun clear() = NextStep.clear()

    @Test fun aCopyHasTheStepsButNoDoors() {
        val l = route(ETHERWARP, SECRET)
        RouteRules.assign(l, "0,0,N", "A")
        RouteRules.setFallback(l, "A")
        l[1].isClicked = true
        RouteRules.duplicate(l, "A", "B")
        assertEquals(listOf(1, 2), RouteRules.steps(l, "B").map { it.blockPos.x })
        assertFalse(l.last().isClicked)
        assertEquals("A", RouteRules.pick(l, "0,0,N"))
        RouteRules.assign(l, "0,0,S", "B")
        assertEquals(listOf("A", "B", "A"), listOf("0,0,N", "0,0,S", "0,0,E").map { RouteRules.pick(l, it) })
        RouteRules.remove(l, RouteRules.steps(l, "B")[0])
        assertEquals(2, RouteRules.steps(l, "A").size, "changing the copy leaves the first one alone")
        assertEquals("A 3", RouteRules.freeName(listOf("A", "A 2"), "A"))
    }

    @Test fun aRenamedRouteKeepsItsDoors() {
        val l = route(ETHERWARP, SECRET)
        RouteRules.assign(l, "0,0,N", "A")
        val before = l.toList()
        RouteRules.rename(l, "A", "B")
        assertEquals("B", RouteRules.assigned(l, "0,0,N"))
        assertEquals("the name of a route", WaypointRules.edit(before, l))
        assertEquals("a waypoint removed", WaypointRules.edit(before, before.drop(1)))
    }

    @Test fun aSecretTakenOnTheOtherRouteIsTakenHereToo() {
        val l = route(ETHERWARP, SECRET, BAT_KILL)
        l[2] = l[2].copy(link = l[1].blockPos)
        RouteRules.duplicate(l, "A", "B")
        l[0].isClicked = true
        l[1].isClicked = true
        RouteRules.carryTaken(l, "B")
        assertEquals(listOf(false, true, true), RouteRules.steps(l, "B").map { it.isClicked }, "with what is linked to it, warps stay")
    }

    // else the refused click on a locked chest would come back at once
    @Test fun aSharedSecretOnTheSameBlockDoesNotTakeItAgain() {
        val l = route(SECRET)
        l += wp(1, SECRET).also { it.isClicked = true }
        RouteRules.carryTaken(l, "A")
        assertFalse(l[0].isClicked)
    }

    @Test fun aRouteChosenByHandGoesOnFromSharedSteps() {
        val l = route(CRYPT, ETHERWARP, CRYPT)
        RouteRules.duplicate(l, "A", "B")
        val b = RouteRules.steps(l, "B")
        NextStep.way("Admin", "a", "A")
        NextStep.reached("Admin", l[1])
        NextStep.follow("Admin", "a", "B")
        assertSame(b[2], NextStep.way("Admin", "a", "B").next(b))
    }

    @Test fun aTryStartsWhereYouStandForSure() {
        val l = route(ETHERWARP, BREAK, SECRET, WALK, CRYPT)
        assertSame(l[0], RouteRules.standBefore(l, l[0]))
        assertSame(l[0], RouteRules.standBefore(l, l[2]))
        assertSame(l[3], RouteRules.standBefore(l, l[4]))
        val chest = route(SECRET, ETHERWARP)
        assertNull(RouteRules.standBefore(chest, chest[0]), "from the door then")
    }

    @Test fun aTryFromAStepHasTheOnesBeforeDone() {
        val l = route(SECRET, BAT_KILL, CRYPT, ETHERWARP, SECRET, CRYPT)
        l[1] = l[1].copy(link = l[4].blockPos)
        NextStep.startAt("Admin", l, l[3])
        val way = NextStep.way("Admin", "a", "A")
        assertSame(l[4], way.next(l))
        assertEquals(listOf(l[4], l[5]), way.undone(l), "the secret before it doesn't come back at the end")
    }

    @Test fun aTryFromAWalkPointLeavesNothingBehind() {
        val l = route(ETHERWARP, BREAK, SECRET, WALK, CRYPT)
        NextStep.startAt("Admin", l, l[3])
        assertSame(l[4], NextStep.way("Admin", "a", "A").next(l))
        NextStep.clear()
        val first = route(WALK, CRYPT)
        NextStep.startAt("Admin", first, first[0])
        assertSame(first[1], NextStep.way("Admin", "a", "A").next(first))
    }

    @Test fun aLockedChestIsGivenBackOnTheRoutePickedSince() {
        val l = route(SECRET, SECRET, CRYPT)
        l[2] = l[2].copy(link = l[0].blockPos)
        RouteRules.duplicate(l, "A", "B")
        l[0].isClicked = true
        l[1].isClicked = true
        RouteRules.carryTaken(l, "B")
        RouteRules.giveBack(l, l[0])
        assertEquals(listOf(false, true, false), RouteRules.steps(l, "B").map { it.isClicked }, "the other chest stays taken")
        assertTrue(l[0].isClicked, "its own route is the caller's")
    }

    @Test fun coverCountsEachSecretOnce() {
        val l = route(SECRET, ETHERWARP)
        l += wp(20)
        val sites = listOf(site(1, SecretKind.CHEST), site(2, SecretKind.CHEST), site(20, SecretKind.ESSENCE), site(40, SecretKind.BAT))
        val c = RouteCover.cover(l, "A", 4, sites)
        assertEquals(2, c.covered, "an old waypoint without a type counts, an etherwarp on a chest doesn't")
        assertEquals(listOf(2, 40), c.missing!!.map { it.pos.x })
        RouteRules.add(l, wp(48, BAT_KILL), "A")
        assertEquals(3, RouteCover.cover(l, "A", 4, sites).covered)
        assertEquals(1, RouteCover.cover(l, "B", 4, sites).covered, "another route has only the shared ones")
        assertEquals(0, RouteCover.cover(listOf(wp(1, SECRET, SecretKind.BAT)), null, 1, sites.take(1)).covered, "the wrong kind")
    }

    @Test fun coverWithoutKnownPlacesCountsSecretWaypoints() {
        val c = RouteCover.cover(route(SECRET, SECRET, SECRET, CRYPT), "A", 2, null)
        assertEquals(2 to null, c.covered to c.missing)
        val lever = route(SECRET, CRYPT).also { it += wp(9, SECRET, SecretKind.LEVER) }
        assertEquals(1, RouteCover.cover(lever, "A", 2, null).covered, "a lever is no secret")
    }

    @Test fun placesAreOnlyUsedWhereAllAreKnown() {
        assertNotNull(RouteCover.sitesOf("Atlas", 6))
        assertNull(RouteCover.sitesOf("Boulder", 3))
        assertNull(RouteCover.sitesOf("no such room", 1))
        for ((room, n) in listOf("Lava_Pit" to 3, "Mini_Rail_Track" to 3, "Rare_Overgrown" to 3, "Three_Floors" to 1, "Redstone_Key" to 3)) assertNotNull(RouteCover.sitesOf(room, n), room)
    }

    @Test fun aSecondPressTakesTheMarkBack() {
        val l = ArrayList<RoomMark>()
        assertTrue(RoomMarks.toggle(l, RoomMark("Atlas", "0,0,N", "A", "step 3 Crypt")))
        assertTrue(RoomMarks.toggle(l, RoomMark("Atlas", "0,0,S")))
        assertFalse(RoomMarks.toggle(l, RoomMark("Atlas", "0,0,N", "A", "step 5 Tp")))
        assertEquals(listOf(RoomMark("Atlas", "0,0,S")), l)
        assertEquals(l[0], Gson().fromJson(Gson().toJson(l[0]), RoomMark::class.java))
    }

    // the third argument says whether it can be switched off, not whether it starts on
    @Test fun theRouteHudIsOffUntilSwitchedOn() {
        val src = File("src/adm/features/impl/dungeon/dungeonwaypoints/DungeonWaypoints.kt").readText()
        assertTrue(Regex("""HUD\("Route HUD", "[^"]*"\) \{""").containsMatchIn(src))
    }
}
