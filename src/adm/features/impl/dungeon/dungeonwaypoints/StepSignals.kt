package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

// What tells that a step is done. Nothing here waits for the server within a set time: it can lag for seconds. Pure.
object StepSignals {
    // a step in the world
    class Spot(val w: DungeonWaypoint, val pos: BlockPos, val box: AABB)

    const val AWAY = 5.0
    const val SEEN = 6.0
    const val BAT_REACH = 100

    fun isWarp(w: DungeonWaypoint) = w.type == WaypointType.ETHERWARP || w.type == WaypointType.BREAKWARP
    // done by being there
    fun isPlace(w: DungeonWaypoint) = isWarp(w) || w.type == WaypointType.TP || w.type == WaypointType.NORMAL || w.type == WaypointType.NONE || w.type == null
    // done once its block is gone
    fun isBlock(w: DungeonWaypoint) = w.type == WaypointType.BREAK || isBlast(w)
    fun isBlast(w: DungeonWaypoint) = w.type == WaypointType.SUPERBOOM || w.type == WaypointType.CRYPT

    fun isAt(s: Spot, feet: Vec3): Boolean =
        if (isWarp(s.w)) BlockPos.containing(feet).let { it.x == s.pos.x && it.z == s.pos.z } && feet.y - s.pos.y in 0.4..1.6
        else s.box.inflate(1.5, 2.0, 1.5).contains(feet)

    fun distance(s: Spot, feet: Vec3): Double = Vec3.atCenterOf(s.pos).distanceTo(feet)

    // The place reached: the next step, or the first place after it once you went by all before it and left them. That way a signal that never came holds nothing up.
    // spots = the route's steps still to do from the next one on
    fun arrived(spots: List<Spot>, feet: Vec3, seen: (DungeonWaypoint) -> Boolean): Spot? {
        val i = spots.indexOfFirst { isPlace(it.w) }
        if (i < 0) return null
        if (isAt(spots[i], feet) && spots.subList(0, i).all { left(it, feet, seen) }) return spots[i]
        if (i > 0) return null
        // the next step is a place you only went close to
        val j = (1 until spots.size).firstOrNull { isPlace(spots[it].w) } ?: return null
        return spots[j].takeIf { isAt(it, feet) && spots.subList(0, j).all { s -> left(s, feet, seen) } }
    }

    // a bat may be shot from afar
    private fun left(s: Spot, feet: Vec3, seen: (DungeonWaypoint) -> Boolean) = (s.w.type == WaypointType.BAT_KILL || seen(s.w)) && distance(s, feet) > AWAY
}

// Etherwarps on their way. The server answers in order, late when it lags, or never.
class EtherAims {
    private class Aim(val pos: BlockPos, val at: Long)
    private val aims = ArrayDeque<Aim>()

    fun add(pos: BlockPos, now: Long) {
        aims.addLast(Aim(pos, now))
        if (aims.size > 16) aims.removeFirst()
    }

    // the one a teleport to there answers; those before it won't be answered any more
    fun landed(to: Vec3, now: Long): BlockPos? {
        while (aims.isNotEmpty() && now - aims.first().at > WAIT_MS) aims.removeFirst()
        val hit = aims.filter { it.distSqr(to) <= 9.0 }.minByOrNull { it.distSqr(to) } ?: return null
        while (aims.removeFirst() !== hit) Unit
        return hit.pos
    }

    // where it puts you on that block
    private fun Aim.distSqr(to: Vec3) = to.distanceToSqr(pos.x + 0.5, pos.y + 1.05, pos.z + 0.5)

    fun clear() = aims.clear()

    private companion object { const val WAIT_MS = 10_000L }
}

// Clicked chests the server has said nothing on yet, however long that takes
class ChestClicks<T> {
    private class Click<T>(val pos: BlockPos, val what: T)
    private val open = ArrayDeque<Click<T>>()

    fun add(pos: BlockPos, what: T) {
        opened(pos)
        open.addLast(Click(pos, what))
        if (open.size > 8) open.removeFirst()
    }

    fun opened(pos: BlockPos) { open.removeAll { it.pos == pos } }
    // "That chest is locked!" doesn't say which
    fun locked(): T? = open.removeLastOrNull()?.what
    fun clear() = open.clear()
}

// Blocks going at once around a crypt or superboom step: an explosion, not the Dungeonbreaker
class Blast {
    private var at = 0L
    private var n = 0

    fun gone(pos: BlockPos, block: BlockPos, now: Long): Boolean {
        if (block == pos) return true
        if (maxOf(Math.abs(block.x - pos.x), Math.abs(block.y - pos.y), Math.abs(block.z - pos.z)) > 2) return false
        if (now - at > 100) { at = now; n = 0 }
        return ++n >= 4
    }
}
