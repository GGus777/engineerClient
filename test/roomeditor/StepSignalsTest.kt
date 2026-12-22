package com.engineerclient.roomeditor

import com.adm.features.impl.dungeon.dungeonwaypoints.Blast
import com.adm.features.impl.dungeon.dungeonwaypoints.ChestClicks
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType.*
import com.adm.features.impl.dungeon.dungeonwaypoints.EtherAims
import com.adm.features.impl.dungeon.dungeonwaypoints.StepSignals
import com.adm.features.impl.dungeon.dungeonwaypoints.StepSignals.Spot
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.utils.Colors
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StepSignalsTest {
    private val unit = AABB(BlockPos.ZERO)
    private fun wp(x: Int, type: WaypointType, kind: SecretKind? = null) = DungeonWaypoint(BlockPos(x, 70, 0), Colors.MINECRAFT_GREEN, false, false, unit, type = type, secretKind = kind)
    private fun spot(x: Int, type: WaypointType) = wp(x, type).let { Spot(it, it.blockPos, unit.move(it.blockPos)) }
    private fun on(x: Int) = Vec3(x + 0.5, 71.0, 0.5)
    private fun landing(x: Int) = Vec3(x + 0.5, 71.05, 0.5)
    private fun arrived(l: List<Spot>, x: Int, vararg seen: Spot) = StepSignals.arrived(l, on(x)) { w -> seen.any { it.w === w } }?.pos?.x

    @Test fun anEtherwarpAnsweredThreeSecondsLateCounts() {
        val aims = EtherAims()
        aims.add(BlockPos(10, 70, 0), 0)
        aims.add(BlockPos(30, 70, 0), 400)
        aims.add(BlockPos(50, 70, 0), 900)
        assertEquals(10, aims.landed(landing(10), 3000)?.x, "all sent before the first answer")
        assertEquals(50, aims.landed(landing(50), 3900)?.x)
        assertNull(aims.landed(landing(30), 3950), "answers come in order")
    }

    @Test fun aTeleportElsewhereOrFarTooLateIsNoAnswer() {
        val aims = EtherAims()
        aims.add(BlockPos(10, 70, 0), 0)
        assertNull(aims.landed(landing(20), 100))
        assertNull(aims.landed(landing(10), 11_000))
    }

    @Test fun placesAreReachedByStandingThere() {
        assertTrue(StepSignals.isAt(spot(5, ETHERWARP), on(5)))
        assertFalse(StepSignals.isAt(spot(5, ETHERWARP), on(6)), "that block only")
        assertFalse(StepSignals.isAt(spot(5, ETHERWARP), Vec3(5.5, 74.0, 0.5)))
        assertTrue(StepSignals.isAt(spot(5, TP), on(6)))
        assertFalse(StepSignals.isAt(spot(5, NORMAL), on(9)))
    }

    @Test fun aSignalThatNeverCameHoldsNothingUp() {
        val l = listOf(spot(10, CRYPT), spot(14, SECRET), spot(30, NORMAL), spot(60, TP))
        assertNull(arrived(l, 30), "you never went by the crypt")
        assertNull(arrived(l, 30, l[0]))
        assertEquals(30, arrived(l, 30, l[0], l[1]))
        assertNull(arrived(l, 60, *l.toTypedArray()), "only the first place")
        val close = listOf(spot(10, CRYPT), spot(13, NORMAL))
        assertNull(arrived(close, 13, close[0]), "still at the crypt")
        assertEquals(20, arrived(listOf(spot(1, BAT_KILL), spot(20, ETHERWARP)), 20), "a bat is shot from afar")
    }

    @Test fun aPlaceYouOnlyWentCloseToIsLeftBehind() {
        val l = listOf(spot(10, NORMAL), spot(30, ETHERWARP))
        assertNull(arrived(l, 30))
        assertEquals(30, arrived(l, 30, l[0]))
    }

    @Test fun anExplosionIsNotTheDungeonbreaker() {
        val at = BlockPos(10, 70, 0)
        assertTrue(Blast().gone(at, at, 0), "its own block")
        val slow = Blast()
        assertTrue((0..5).none { slow.gone(at, BlockPos(9, 69 + it % 3, it % 2), it * 200L) }, "one by one")
        val boom = Blast()
        assertEquals(listOf(false, false, false, true), (0..3).map { boom.gone(at, BlockPos(9, 69 + it % 3, it / 3), 5000) })
        assertFalse(Blast().let { b -> (0..9).any { b.gone(at, BlockPos(14, 70 + it, 0), 0) } }, "another one next to it")
    }

    @Test fun aLockedChestIsTheLastOneNotOpened() {
        val c = ChestClicks<String>()
        c.add(BlockPos(1, 70, 0), "locked")
        c.add(BlockPos(2, 70, 0), "opened")
        c.opened(BlockPos(2, 70, 0))
        assertEquals("locked", c.locked())
        assertNull(c.locked())
    }

    @Test fun theClosestSecretOfItsKindWithinReach() {
        val l = listOf(wp(0, SECRET, SecretKind.BAT), wp(6, SECRET, SecretKind.BAT), wp(7, SECRET), wp(8, SECRET, SecretKind.CHEST))
        fun near(x: Int) = WaypointRules.nearest(l, SecretKind.BATS, BlockPos(x, 70, 0)) { if (it.secretKind == null) 5 else 100 }?.blockPos?.x
        assertEquals(0, near(2))
        assertEquals(7, near(8))
        assertEquals(6, near(12))
        assertNull(near(40))
        l[2].isClicked = true
        assertEquals(6, near(8))
    }
}
