package com.engineerclient.roomeditor

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType.*
import com.adm.features.impl.dungeon.dungeonwaypoints.NextStep
import com.adm.features.impl.dungeon.dungeonwaypoints.NextStep.Look
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteProgress
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.utils.Colors
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NextStepTest {
    private fun wp(x: Int, type: WaypointType? = null) = DungeonWaypoint(BlockPos(x, 70, 0), Colors.MINECRAFT_GREEN, false, false, AABB(BlockPos.ZERO), type = type)
    // x = place in the list from 1
    private fun route(vararg types: WaypointType, name: String = "A") = ArrayList<DungeonWaypoint>().also { l -> types.forEachIndexed { i, t -> RouteRules.add(l, wp(i + 1, t), name) } }

    private val hits = ArrayList<NextStep.Hit>()
    private val way = RouteProgress("A", hits)

    // as SecretWaypoints does
    private fun reach(list: List<DungeonWaypoint>, w: DungeonWaypoint, into: (DungeonWaypoint) -> Unit = { hits += NextStep.Hit(it) }) {
        w.isClicked = true
        if (w.isSecret) for (l in WaypointRules.linked(list, w)) l.isClicked = true
        into(w)
    }
    private fun next(l: List<DungeonWaypoint>) = way.next(l)?.blockPos?.x
    private fun looks(l: List<DungeonWaypoint>, all: List<DungeonWaypoint> = l) = NextStep.looks(l, way.next(l), all).let { m -> l.map { m[it] } }

    @AfterTest fun clean() = NextStep.clear()

    @Test fun theFirstStepNotDoneIsNext() {
        val l = route(ETHERWARP, SECRET, CRYPT)
        assertEquals(1, next(l))
        reach(l, l[0])
        assertEquals(2, next(l))
        reach(l, l[1])
        assertEquals(3, next(l))
        assertEquals(listOf(Look.FADED, Look.FADED, Look.NEXT), looks(l))
    }

    @Test fun anotherPacksStepIsTheFirstOnThatBlock() {
        val l = arrayListOf<DungeonWaypoint>()
        for (x in listOf(1, 2, 3, 1)) RouteRules.add(l, wp(x, TP), "A")
        hits += NextStep.Hit(wp(1, TP))
        assertEquals(2, next(l))
    }

    @Test fun theOrderCountsNotTheList() {
        val l = route(ETHERWARP, CRYPT, SECRET)
        l.reverse()
        assertEquals(1, next(l))
    }

    @Test fun aLaterStepPassesMovesAndActionsBeforeIt() {
        val l = route(ETHERWARP, CRYPT, TP, BREAK, ETHERWARP, SUPERBOOM)
        reach(l, l[4])
        assertEquals(6, next(l))
        assertEquals(listOf(5), l.filter { it.isClicked }.map { it.blockPos.x }, "passed is not clicked")
    }

    @Test fun aSecretLeftBehindStaysInSightAndComesLast() {
        val l = route(CRYPT, SECRET, TP, ETHERWARP, SECRET, CRYPT)
        reach(l, l[3])
        assertEquals(5, next(l))
        assertEquals(listOf(Look.FADED, Look.PLAIN, Look.FADED, Look.FADED, Look.NEXT, Look.FADED), looks(l))
        reach(l, l[4])
        reach(l, l[5])
        assertEquals(2, next(l))
        reach(l, l[1])
        assertNull(way.next(l))
    }

    @Test fun aRefusedChestIsToTakeAgain() {
        val l = route(CRYPT, SECRET, TP)
        reach(l, l[1])
        assertEquals(3, next(l))
        l[1].isClicked = false
        hits.last().refused = true
        assertEquals(1, next(l))
        reach(l, l[1])
        assertEquals(3, next(l))
    }

    @Test fun whatATeammateDidPassesNothing() {
        val l = route(ETHERWARP, CRYPT, SUPERBOOM, TP)
        hits += NextStep.Hit(l[2], passes = false)
        assertEquals(1, next(l))
        reach(l, l[0])
        assertEquals(2, next(l))
        assertEquals(listOf(2, 4), way.undone(l).map { it.blockPos.x })
    }

    @Test fun noSecretToTakeEverFades() {
        val l = route(SECRET, ETHERWARP, SECRET, WALK, SECRET)
        repeat(4) {
            for ((w, look) in l.zip(looks(l))) if (w.isSecret) assertTrue(look != Look.FADED, "after $it steps by hand")
            way.forward(l)
        }
        assertNull(way.next(l))
        assertTrue(l.none { way.gone(it) })
    }

    @Test fun walkPointsAreNeverNextButTheOnesThereStay() {
        val l = route(WALK, WALK, CRYPT, WALK, ETHERWARP, WALK)
        assertEquals(3, next(l))
        assertEquals(listOf(Look.PLAIN, Look.PLAIN, Look.NEXT, Look.FADED, Look.FADED, Look.FADED), looks(l))
        way.forward(l)
        assertEquals(listOf(Look.FADED, Look.FADED, Look.FADED, Look.PLAIN, Look.NEXT, Look.FADED), looks(l))
        way.forward(l)
        assertEquals(Look.PLAIN, looks(l).last(), "the way on after the last step")
    }

    @Test fun whatIsLinkedToASecretToTakeStays() {
        val l = route(ETHERWARP, BAT_KILL, SECRET, BREAK)
        l[1] = l[1].copy(link = l[2].blockPos)
        val shared = wp(20, SECRET)
        l[3] = l[3].copy(link = shared.blockPos)
        assertEquals(listOf(Look.NEXT, Look.PLAIN, Look.PLAIN, Look.PLAIN), looks(l, l + shared), "another pack's or no route's secret too")
        shared.isClicked = true
        assertEquals(Look.FADED, looks(l, l + shared)[3])
    }

    @Test fun goingAwayWithASecretSaysNothingAboutWhereYouAre() {
        val l = route(SECRET, CRYPT, BREAK, TP)
        l[2] = l[2].copy(link = l[0].blockPos)
        reach(l, l[0])
        assertTrue(l[2].isClicked)
        assertEquals(2, next(l), "the crypt before the linked step is still to do")
        way.forward(l)
        assertEquals(4, next(l))
    }

    @Test fun forwardAndBackByHand() {
        val l = route(ETHERWARP, SECRET, CRYPT)
        assertFalse(way.back(l), "nothing before the first")
        assertTrue(way.forward(l))
        assertTrue(way.forward(l), "a secret can be passed by hand")
        assertEquals(3, next(l))
        assertEquals(Look.PLAIN, looks(l)[1])
        assertTrue(way.back(l))
        assertEquals(2, next(l))
        way.back(l)
        assertEquals(1, next(l))
        repeat(3) { way.forward(l) }
        assertNull(way.next(l))
        assertFalse(way.forward(l))
        way.back(l)
        assertEquals(3, next(l), "back from the end")
        assertTrue(l.none { it.isClicked })
    }

    @Test fun backBringsALandedStepBackUntilYouLandAgain() {
        val l = route(CRYPT, ETHERWARP, ETHERWARP, CRYPT)
        reach(l, l[1])
        reach(l, l[2])
        assertEquals(4, next(l))
        way.back(l); way.back(l)
        assertEquals(2, next(l))
        assertEquals(listOf(false, false, false, false), l.map(way::gone))
        assertTrue(l[1].isClicked, "the click itself stays")
        reach(l, l[1])
        assertEquals(3, next(l))
        assertTrue(way.gone(l[1]))
        way.back(l); way.back(l)
        assertEquals(1, next(l))
        reach(l, l[2])
        assertEquals(4, next(l), "a later step passes those gone back to")
    }

    @Test fun aTakenSecretIsNoPlaceToGoBackTo() {
        val l = route(CRYPT, SECRET, CRYPT)
        way.forward(l)
        reach(l, l[1])
        assertEquals(3, next(l))
        way.back(l)
        assertEquals(1, next(l))
        assertTrue(way.gone(l[1]))
    }

    @Test fun linesGoAlongWithAStepBroughtBack() {
        val l = route(CRYPT, ETHERWARP, CRYPT)
        reach(l, l[1])
        way.next(l)
        assertEquals(listOf(3), WaypointRules.legs(l, way::gone).map { it.to.blockPos.x })
        way.back(l)
        assertEquals(listOf(2, 3), WaypointRules.legs(l, way::gone).map { it.to.blockPos.x })
    }

    @Test fun legsKnowTheStepTheyLeadTo() {
        val l = route(CRYPT, WALK, WALK, ETHERWARP, WALK)
        assertEquals(listOf(4, 4, 4, null), WaypointRules.legs(l).map { it.target?.blockPos?.x })
    }

    @Test fun unnumberedAndRoutelessOnesHaveNoPart() {
        val l = route(PRINCE, ETHERWARP)
        l += wp(9, CRYPT)
        assertEquals(2, next(l))
        assertEquals(listOf(null, Look.NEXT, null), looks(l))
        assertNull(way.next(listOf(wp(1, ETHERWARP))))
    }

    @Test fun eachPackHasItsOwnProgress() {
        val a = route(ETHERWARP, CRYPT, TP)
        val b = route(CRYPT, SECRET, name = "B")
        fun wayA() = NextStep.way("Admin", "a", "A")
        fun wayB() = NextStep.way("Admin", "b", "B")
        wayA().forward(a)
        assertSame(a[1], wayA().next(a))
        assertSame(b[0], wayB().next(b))
        reach(a + b, a[0]) { NextStep.reached("Admin", it) }
        assertSame(b[0], wayB().next(b), "another type on the same block")
    }

    @Test fun aStepTwoPacksShareIsDoneInBoth() {
        val a = route(ETHERWARP, CRYPT)
        val b = route(ETHERWARP, TP, name = "B")
        reach(a + b, a[0]) { NextStep.reached("Admin", it) }
        assertSame(a[1], NextStep.way("Admin", "a", "A").next(a))
        assertSame(b[1], NextStep.way("Admin", "b", "B").next(b))
        assertFalse(b[0].isClicked)
    }

    @Test fun anotherRouteOrAClearedRoomStartsOver() {
        val a = route(CRYPT, ETHERWARP, CRYPT)
        val b = route(CRYPT, ETHERWARP, name = "B")
        val first = NextStep.way("Admin", "a", "A")
        assertSame(first, NextStep.way("Admin", "a", "A"))
        reach(a, a[1]) { NextStep.reached("Admin", it) }
        assertSame(a[2], first.next(a))
        assertSame(b[0], NextStep.way("Admin", "a", "B").next(b), "what was reached on the route before doesn't count")
        val again = NextStep.way("Admin", "a", "A")
        assertNotSame(first, again)
        assertSame(a[0], again.next(a))
        val other = NextStep.way("Other", "a", "A")
        again.forward(a)
        a[1].isClicked = false
        NextStep.clear("Admin")
        assertSame(a[0], NextStep.way("Admin", "a", "A").next(a))
        assertSame(other, NextStep.way("Other", "a", "A"))
        NextStep.clear()
        assertNotSame(other, NextStep.way("Other", "a", "A"))
    }
}
