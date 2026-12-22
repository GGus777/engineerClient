package com.engineerclient.roomeditor

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType.*
import com.adm.features.impl.dungeon.dungeonwaypoints.NextStep
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteProgress
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.utils.Colors
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteTimesTest {
    private fun wp(x: Int, type: WaypointType) = DungeonWaypoint(BlockPos(x, 70, 0), Colors.MINECRAFT_GREEN, false, false, AABB(BlockPos.ZERO), type = type)
    private fun route(vararg types: WaypointType) = ArrayList<DungeonWaypoint>().also { l -> types.forEachIndexed { i, t -> RouteRules.add(l, wp(i + 1, t), "A") } }
    private fun run(vararg at: Int?, from: Int = 0) = RouteRun(at.size, from).also { r -> at.forEachIndexed { i, ms -> r.set(i, ms) }; r.ends(1_000_000) }
    private val steps = listOf("a", "b", "c")
    private val key = RouteKey("p", "Atlas", "Main", "0,0,N", 500, 0)

    @Test fun splitsAddUpToTheTotal() {
        val r = run(1000, 2500, 4000)
        assertEquals(listOf<Int?>(1000, 1500, 1500), r.splits())
        assertEquals(4000, r.total)
    }

    // the chest answers after the next etherwarp landed
    @Test fun aStepToldLateKeepsTheSumRight() {
        val r = run(1000, 2700, 2500)
        assertEquals(listOf<Int?>(1000, 1700, 0), r.splits())
        assertEquals(2700, r.total)
    }

    @Test fun aSkippedStepLeavesNoTotalButTheOthersCount() {
        val r = run(1000, null, 4000, 5000)
        assertTrue(r.ended)
        assertNull(r.total)
        assertEquals(5000, r.length)
        assertEquals(listOf(1000, null, null, 1000), r.splits())
        assertEquals(listOf(1), r.missing)
    }

    @Test fun startedAtAStepOnlyTheSplitsCount() {
        val r = run(null, null, 900, 2000, from = 2)
        assertTrue(r.ended)
        assertNull(r.total)
        assertEquals(listOf(null, null, 900, 1100), r.splits())
    }

    @Test fun theLastStepWaitsForTheOnesBeforeIt() {
        val r = RouteRun(2, 0)
        r.set(1, 3000)
        assertFalse(r.ends(3000 + RouteRun.GRACE - 1))
        r.set(0, 3200)
        assertTrue(r.ends(3201))
        assertEquals(3200, r.total)
        r.set(0, null)
        assertEquals(3200, r.total, "ended is ended")
        assertFalse(RouteRun(0, 0).ends(9999))
    }

    @Test fun goldIsTheTimeOfTheBestTenth() {
        assertNull(RouteSeries.gold((1..9).toList()))
        assertEquals(1, RouteSeries.gold((1..10).toList()))
        assertEquals(2, RouteSeries.gold((1..20).shuffled()))
        assertEquals(3, RouteSeries.gold((1..21).toList()))
    }

    @Test fun aSeriesKeepsLastBestAndTheBestRunsTimes() {
        val b = RouteBook()
        b.add(key, steps, run(1000, 2000, 3000))
        b.add(key, steps, run(500, 2600, 3500))
        val s = b.of(key, steps)!!
        assertEquals(listOf(3000, 3500), s.totals)
        assertEquals(3500, s.lastTotal)
        assertEquals(listOf(1000, 2000, 3000), s.best)
        assertEquals(500, s.splits[0].min())
        assertEquals(listOf<Int?>(500, 2100, 900), s.last)
        b.add(key, steps, run(400, null, null))
        assertNull(s.lastTotal); assertEquals(2, s.totals.size); assertEquals(400, s.splits[0].min())
    }

    @Test fun aChangedRouteStartsOverAndTheOldTimesStay() {
        val b = RouteBook()
        b.add(key, steps, run(1000, 2000, 3000))
        b.add(key, steps.reversed(), run(1, 2, 3))
        assertEquals(2, b.all(key).size)
        assertEquals(listOf(3000), b.of(key, steps)!!.totals)
        b.add(key, steps, run(1000, 2000, 2900))
        assertEquals(2, b.all(key).size, "taken back: its own times again")
        assertEquals(listOf(3000, 2900), b.all(key).last().totals)
        assertTrue(b.all(key.copy(ping = 50)).isEmpty())
        assertTrue(b.all(key.copy(door = "0,0,S")).isEmpty())
    }

    @Test fun textAndLookChangeNoTimesAMoveOrTypeDoes() {
        val l = route(ETHERWARP, SECRET)
        val sig = RouteSeries.signature(l)
        assertEquals(sig, RouteSeries.signature(l.map { it.copy(title = "x", color = Colors.WHITE, filled = true, long = true) }))
        assertFalse(sig == RouteSeries.signature(l.map { it.copy(blockPos = it.blockPos.above()) }))
        assertFalse(sig == RouteSeries.signature(l.map { it.copy(type = TP) }))
        assertFalse(sig == RouteSeries.signature(l.reversed()))
        assertTrue(sig[1].startsWith("SECRET@"))
    }

    @Test fun tooManyRunsNeverPushTheBestOut() {
        val b = RouteBook()
        b.add(key, listOf("a"), run(10))
        repeat(RouteSeries.KEPT + 5) { b.add(key, listOf("a"), run(100 + it)) }
        val s = b.of(key, listOf("a"))!!
        assertEquals(RouteSeries.KEPT, s.totals.size); assertEquals(10, s.totals.min()); assertEquals(10, s.splits[0].min())
    }

    @Test fun aRenamedRouteTakesItsTimesAlong() {
        val b = RouteBook()
        b.add(key, steps, run(1, 2, 3))
        b.add(key.copy(room = "Other"), steps, run(1, 2, 3))
        assertTrue(b.rename("p", "Atlas", "Main", "Fast"))
        assertNotNull(b.of(key.copy(route = "Fast"), steps)); assertTrue(b.all(key).isEmpty())
        assertNotNull(b.of(key.copy(room = "Other"), steps))
        assertFalse(b.rename("p", "Atlas", "Main", "Fast"))
    }

    @Test fun savedAndReadBackTheSame() {
        val b = RouteBook()
        b.add(key, steps, run(1000, null, 4000))
        b.add(key, steps, run(1000, 2000, 3000))
        val back = RouteTimes.read(RouteTimes.write(b))
        assertEquals(b.all.toMap(), back.all.toMap())
        back.add(key, steps, run(1, 2, 3))
        assertEquals(3, back.of(key, steps)!!.totals.min(), "read lists can grow")
        assertEquals(key, RouteKey.of(key.id))
    }

    @Test fun timesReadAsMinutesAndHundredths() {
        assertEquals("3.09", RouteTimes.text(3090)); assertEquals("1:05.20", RouteTimes.text(65200)); assertTrue("-" in RouteTimes.text(null))
    }

    @Test fun colorsAgainstBestGoldAndLast() {
        val c = RouteTimer.Column(best = 100, gold = 120, last = 150)
        assertEquals(listOf("§a", "§6", "§f", "§c"), listOf(99, 120, 140, 151).map { RouteTimer.color(it, c) })
        assertEquals("§a", RouteTimer.color(5, RouteTimer.Column(null, null, null)))
    }

    // a walk point first is no step: tried from there, every step is still ahead
    @Test fun startedFromAStepHasNoTotalEvenWithEveryStepAhead() {
        val r = RouteRun(2, 0, whole = false)
        r.set(0, 1000); r.set(1, 2000)
        assertTrue(r.ends(2000))
        assertNull(r.total)
        assertEquals(listOf<Int?>(1000, 1000), r.splits())
    }

    @Test fun aLastBreakTheServerRefusesDoesNotEndTheRoute() {
        val r = RouteRun(2, 0)
        r.set(0, 1000); r.set(1, 2000)
        assertFalse(r.ends(2050, settling = true))
        r.set(1, null)
        assertFalse(r.ends(9000))
        r.set(1, 9500)
        assertTrue(r.ends(10_000))
        assertEquals(9500, r.total, "waiting for the answer isn't timed")
    }

    // the last step's own wait is over, but the block broken late may still be refused
    @Test fun aSkippedBreakDoneLateIsWaitedForToo() {
        val r = RouteRun(2, 0)
        r.set(1, 1000); r.set(0, 2450)
        assertFalse(r.ends(2500, settling = true))
        r.set(0, null)
        assertTrue(r.ends(2900))
        assertNull(r.total)
        assertTrue("t.run.ends(Int.MAX_VALUE)" !in java.io.File("src/roomeditor/RouteTimer.kt").readText(), "restarting at once doesn't take a refused block for done")
    }

    @Test fun aClickOfAnEarlierTestDoesNothingInTheNextOne() {
        var ran = 0
        val before = RoomEditor.tries
        try {
            val click = RoomEditor.thisTry { ran++ }
            click(); assertEquals(1, ran)
            RoomEditor.tries++
            click(); assertEquals(1, ran)
        } finally { RoomEditor.tries = before }
        assertTrue("\"pet rod cast\", RoomEditor.thisTry" in java.io.File("src/p3sim/SimItems.kt").readText())
        val fight = java.io.File("src/p3sim/Fight.kt").readText()
        assertTrue("if (anyTry) run else com.engineerclient.roomeditor.RoomEditor.thisTry(run)" in fight && "{ if (phase === p) go() }" in fight)
    }

    @Test fun leavingTheWorldEndsTheTry() {
        val src = java.io.File("src/adm/features/impl/dungeon/dungeonwaypoints/DungeonWaypoints.kt").readText()
        assertTrue("on<LevelEvent.Unload> { mc.execute { RouteTimer.forget() } }" in src)
        assertTrue("RouteTimer.forget()" in src.substringAfter("private fun forgetRun()").substringBefore("override fun"))
    }

    @Test fun onlyABreakJustMadeMayStillBeRefused() {
        val l = route(ETHERWARP, BREAK)
        val t = RouteTimer.Try(key.copy(ping = 100), "A", l, RouteRun(2, 0), null)
        t.run.set(0, 1000); t.run.set(1, 1000)
        assertEquals(listOf(false, true), l.indices.map { RouteTimer.unsettled(t, it, 1499) })
        assertFalse(RouteTimer.unsettled(t, 1, 1500))
        assertTrue("if (unsettled(t, i, at)) t.run.set(i, null)" in java.io.File("src/roomeditor/RouteTimer.kt").readText().substringAfter("fun stop()").substringBefore("record(t)"))
    }

    // found in the game: a toggleable HUD is off until it is switched on
    @Test fun theSplitsHudStartsOn() {
        val src = java.io.File("src/adm/features/impl/dungeon/dungeonwaypoints/DungeonWaypoints.kt").readText()
        assertTrue(".withStateHash { RouteTimer.hash() }.also { it.value.enabled = true }" in src)
    }

    @Test fun aLongRouteShowsTheRowsAroundTheCurrentOne() {
        assertEquals(0..4, RouteTimer.window(5, 3)); assertEquals(0..13, RouteTimer.window(30, 2)); assertEquals(13..26, RouteTimer.window(30, 20)); assertEquals(16..29, RouteTimer.window(30, 30))
    }

    @Test fun onlyStepsReallyDoneHaveATime() {
        val l = route(ETHERWARP, CRYPT, SECRET, BREAK, TP)
        l[3] = l[3].copy(link = l[2].blockPos)
        val hits = ArrayList<NextStep.Hit>()
        val way = RouteProgress("A", hits)
        hits += NextStep.Hit(l[0]); l[2].isClicked = true; l[3].isClicked = true; hits += NextStep.Hit(l[2])
        val at = way.doneAt(l)
        assertEquals(listOf(hits[0].at, 0L, hits[1].at, hits[1].at, 0L), at.toList(), "passed over is not done, linked goes with its secret")
        hits[1].refused = true
        assertEquals(0L, way.doneAt(l)[2])
    }
}
