package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.sqrt

// What tells that a step is done. Nothing here waits for the server within a set time: it can lag for seconds. Pure.
object StepSignals {
    // a step in the world
    class Spot(val w: DungeonWaypoint, val pos: BlockPos, val box: AABB)

    const val AWAY = 5.0
    const val SEEN = 6.0
    const val ITEM_REACH = 3.0
    const val BAT_REACH = 100

    fun isWarp(w: DungeonWaypoint) = w.type == WaypointType.ETHERWARP || w.type == WaypointType.BREAKWARP
    // done by being there
    fun isPlace(w: DungeonWaypoint) = isWarp(w) || w.type == WaypointType.TP || w.type == WaypointType.NORMAL || w.type == WaypointType.NONE || w.type == null
    // done once its block is gone
    fun isBlock(w: DungeonWaypoint) = w.type == WaypointType.BREAK || isBlast(w)
    fun isBlast(w: DungeonWaypoint) = w.type == WaypointType.SUPERBOOM || w.type == WaypointType.CRYPT

    fun isAt(s: Spot, feet: Vec3): Boolean =
        if (isWarp(s.w)) BlockPos.containing(feet).let { it.x == s.pos.x && it.z == s.pos.z } && feet.y - s.pos.y in 0.05..1.6
        else s.box.inflate(1.5, 2.0, 1.5).contains(feet)

    // Room Editor, in a test: there is nothing to pick up or kill, so being about where you would take it counts
    fun standsIn(s: Spot, feet: Vec3): Boolean = when {
        s.w.isSecret && s.w.secretKind == SecretKind.ITEM -> distance(s, feet) <= ITEM_REACH
        s.w.isSecret && s.w.secretKind == SecretKind.BAT || s.w.type == WaypointType.BAT_KILL -> distance(s, feet) <= AWAY
        else -> false
    }

    fun distance(s: Spot, feet: Vec3): Double = sqrt(feet.distanceToSqr(s.pos.x + 0.5, s.pos.y + 0.5, s.pos.z + 0.5))

    // a route may use the same block twice: the later one only counts once you are up to it
    fun counts(w: DungeonWaypoint, next: DungeonWaypoint?, steps: List<DungeonWaypoint>): Boolean =
        w === next || steps.none { it !== w && it.type == w.type && it.blockPos == w.blockPos }

    // The place reached: the first one you stand at once you went by all before it and left them. That way a signal that never came holds nothing up.
    // spots = the route's steps still to do from the next one on
    fun arrived(spots: List<Spot>, feet: Vec3, seen: (DungeonWaypoint) -> Boolean): Spot? {
        for (s in spots) {
            if (isPlace(s.w) && isAt(s, feet)) return s
            if (!left(s, feet, seen)) return null
        }
        return null
    }

    // a bat may be shot from afar
    private fun left(s: Spot, feet: Vec3, seen: (DungeonWaypoint) -> Boolean) = (s.w.type == WaypointType.BAT_KILL || s.w.isSecret && s.w.secretKind == SecretKind.BAT || seen(s.w)) && distance(s, feet) > AWAY
}

// Etherwarps on their way. The server answers in order, late when it lags, or never.
class EtherAims {
    private class Aim(val pos: BlockPos?, val at: Long)
    private val aims = ArrayDeque<Aim>()

    // null = it hits nothing from here, but may from where the server has you
    fun add(pos: BlockPos?, now: Long) {
        aims.addLast(Aim(pos, now))
        if (aims.size > 16) aims.removeFirst()
    }

    // the one a teleport to there answers; those before it won't be answered any more
    fun landed(to: Vec3, now: Long): BlockPos? {
        if (!waits(now)) return null
        val hit = aims.filter { it.distSqr(to) <= 2.25 }.minByOrNull { it.distSqr(to) } ?: return null
        while (aims.removeFirst() !== hit) Unit
        return hit.pos
    }

    // any not answered yet
    fun waits(now: Long): Boolean {
        while (aims.isNotEmpty() && now - aims.first().at > WAIT_MS) aims.removeFirst()
        return aims.isNotEmpty()
    }

    fun answered() { aims.removeFirstOrNull() }

    // where it puts you on that block
    private fun Aim.distSqr(to: Vec3) = pos?.let { to.distanceToSqr(it.x + 0.5, it.y + 1.05, it.z + 0.5) } ?: Double.MAX_VALUE

    fun clear() = aims.clear()

    private companion object { const val WAIT_MS = 10_000L }
}

// Clicks on chests the server has said nothing on yet. It answers them in order. what = null: the click took nothing
class ChestClicks<T> {
    private class Click<T>(val pos: BlockPos, var what: T?, val at: Long)
    private val open = ArrayDeque<Click<T>>()
    // says nothing more when clicked again
    private val lids = HashSet<BlockPos>()

    fun add(pos: BlockPos, what: T?, now: Long) {
        if (pos in lids) return
        // both hands click at once
        val twin = open.lastOrNull()?.takeIf { it.pos == pos && now - it.at < 40 && (what == null || it.what == null) }
        if (twin != null) { if (what != null) twin.what = what; return }
        open.addLast(Click(pos, what, now))
        if (open.size > 32) open.removeFirst()
    }

    fun opened(pos: BlockPos) { lids += pos; open.removeAll { it.pos == pos } }

    // "That chest is locked!" doesn't say which: the oldest click. All that clicks on that chest took
    fun locked(now: Long): List<T> {
        while (open.isNotEmpty() && now - open.first().at > WAIT_MS) open.removeFirst()
        val first = open.removeFirstOrNull() ?: return emptyList()
        val out = ArrayList<T>()
        first.what?.let { out += it }
        for (c in open) if (c.pos == first.pos) { c.what?.let { out += it }; c.what = null }
        return out
    }

    fun clear() { open.clear(); lids.clear() }

    private companion object { const val WAIT_MS = 10_000L }
}

// Blocks going at once around a crypt or superboom step: an explosion, not the Dungeonbreaker
class Blast {
    private var at = 0L
    private val gone = LongOpenHashSet()

    fun gone(pos: BlockPos, block: BlockPos, now: Long): Boolean {
        if (block == pos) return true
        if (maxOf(Math.abs(block.x - pos.x), Math.abs(block.y - pos.y), Math.abs(block.z - pos.z)) > 2) return false
        // the Dungeonbreaker takes one a tick
        if (now - at > 50) { at = now; gone.clear() }
        gone.add(block.asLong())
        return gone.size >= 4
    }
}
