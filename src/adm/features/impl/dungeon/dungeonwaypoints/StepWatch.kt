package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.StepSignals.Spot
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.features.impl.dungeon.map.tile.MapCheckmark
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.EngineerClient
import com.engineerclient.roomeditor.RoomEditor
import com.engineerclient.roomeditor.RoomSecrets
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import java.util.IdentityHashMap

// Highlight Next Step: follows you along the routes of the room you are in. Only reads what the client has. Client thread.
internal object StepWatch {
    // left = the steps still to do, from the next one on
    private class Watch(val way: RouteProgress, val left: List<Spot>, val undone: List<Spot>, val steps: List<DungeonWaypoint>)

    private var room: DungeonRoom? = null
    private var source: List<List<DungeonWaypoint>>? = null
    private var revision = -1
    private var watches: List<Watch> = emptyList()
    private val blasts = IdentityHashMap<DungeonWaypoint, Blast>()
    // when each block step went: the server may put the block back
    private val broke = IdentityHashMap<DungeonWaypoint, Long>()
    private var green = false

    private var quietUntil = 0L

    fun clear() { room = null; source = null; watches = emptyList(); blasts.clear(); broke.clear() }

    // the start of a try: you are about to be put at the door
    fun quiet() { quietUntil = System.currentTimeMillis() + 1000; SecretWaypoints.forget() }
    fun isQuiet() = System.currentTimeMillis() < quietUntil
    // you are there: what you do counts from now on
    fun settled() { quietUntil = minOf(quietUntil, System.currentTimeMillis() + 100) }

    // a test follows you whatever is highlighted
    private fun follows() = RoomEditor.trying || WaypointView.highlights()

    private fun look(): Boolean {
        val now = if (DungeonWaypoints.enabled && DungeonUtils.inClear && follows()) DungeonUtils.currentRoom else null
        if (now == null) { if (room != null) clear(); return false }
        val lists = WaypointView.source(now)
        val rev = WaypointStore.revision
        if (now === room && lists === source && rev == revision) return true
        if (now !== room) { blasts.clear(); broke.clear(); green = false }
        room = now; source = lists; revision = rev
        watches = WaypointView.ways(now).mapNotNull { (way, list) ->
            val undone = way.undone(list).map { Spot(it, now.getRealCoords(it.blockPos), now.getRealAABB(it.aabb).move(now.getRealCoords(it.blockPos))) }
            val next = way.next(list) ?: return@mapNotNull null
            Watch(way, undone.dropWhile { it.w !== next }, undone, NextStep.steps(list))
        }
        return true
    }

    fun tick() {
        if (!look()) return
        val feet = mc.player?.position() ?: return
        val here = room ?: return
        if (!isQuiet()) {
            arrive(feet)
            blockGone(feet)
            if (RoomEditor.trying) standIn(here, feet)
        }
        // every secret is found, whatever we missed
        if (here.checkmark == MapCheckmark.GREEN && !green) {
            green = true
            val shown = WaypointView.active(here)
            for (w in shown) if (w.isSecret && !w.isClicked) {
                w.isClicked = true
                for (l in WaypointRules.linked(shown, w)) l.isClicked = true
                done(here, w, false, "green")
            }
        }
    }

    // where you are, or where the server just put you
    fun arrive(feet: Vec3) {
        if (!look() || isQuiet()) return
        val here = room ?: return
        for (watch in watches) {
            for (s in watch.left) if (StepSignals.distance(s, feet) <= StepSignals.SEEN) watch.way.seen += s.w
            val s = StepSignals.arrived(watch.left, feet) { it in watch.way.seen } ?: continue
            if (StepSignals.isWarp(s.w)) s.w.isClicked = true
            done(here, s.w, true, "place")
        }
    }

    // where a test has no item or bat (none known there): you go where it would be
    private fun standIn(here: DungeonRoom, feet: Vec3) {
        for (watch in watches) for (s in watch.undone) {
            if (if (s.w.secretKind == DungeonWaypoints.SecretKind.ITEM) RoomSecrets.hasItem(s.pos) else RoomSecrets.hasBat(s.pos)) continue
            if (!StepSignals.standsIn(s, feet) || !StepSignals.counts(s.w, watch.left.firstOrNull()?.w, watch.steps)) continue
            if (s.w.isSecret) {
                s.w.isClicked = true
                for (l in WaypointRules.linked(WaypointView.active(here), s.w)) l.isClicked = true
            }
            done(here, s.w, true, "stand-in")
        }
    }

    // the next step's block may have gone before it was next, or before its chunk came
    private fun blockGone(feet: Vec3) {
        val level = mc.level ?: return
        val here = room ?: return
        for (watch in watches) {
            val s = watch.left.firstOrNull() ?: continue
            if (StepSignals.isBlock(s.w) && level.isLoaded(s.pos) && level.getBlockState(s.pos).isAir) done(here, s.w, near(s, feet), "gone")
        }
    }

    fun onBlock(pos: BlockPos, old: BlockState, updated: BlockState) {
        if (watches.isEmpty() && broke.isEmpty() || old.isAir == updated.isAir || !mc.isSameThread) return
        if (!look()) return
        // also after the last step, with nothing left to watch
        if (old.isAir) return cameBack(pos)
        val feet = mc.player?.position() ?: return
        val here = room ?: return
        if (isQuiet()) return
        for (watch in watches) for (s in watch.undone) {
            if (!StepSignals.counts(s.w, watch.left.firstOrNull()?.w, watch.steps)) continue
            val gone = when {
                s.w.type == WaypointType.BREAK -> pos == s.pos
                StepSignals.isBlast(s.w) -> blasts.getOrPut(s.w) { Blast() }.gone(s.pos, pos, System.currentTimeMillis())
                else -> false
            }
            if (!gone) continue
            if (s.w.type == WaypointType.BREAK) broke[s.w] = System.currentTimeMillis()
            done(here, s.w, near(s, feet), "block")
        }
    }

    // your client breaks it at once, the server may refuse. The Dungeonbreaker's own blocks come back later than that
    private fun cameBack(pos: BlockPos) {
        if (broke.isEmpty()) return
        val here = room ?: return
        val name = here.data?.name ?: return
        val rel = here.getRelativeCoords(pos)
        val it = broke.entries.iterator()
        while (it.hasNext()) {
            val (w, at) = it.next()
            if (w.blockPos != rel) continue
            it.remove()
            if (System.currentTimeMillis() - at > 5000) continue
            NextStep.refused(name, w)
            WaypointStore.changed()
        }
    }

    // room = where it died
    fun onBatDeath(room: DungeonRoom, rel: BlockPos) {
        if (!DungeonWaypoints.enabled || !follows()) return
        val feet = mc.player?.position() ?: return
        for ((way, list) in WaypointView.ways(room)) {
            val bats = way.undone(list).filter { it.type == WaypointType.BAT_KILL && it.blockPos.distSqr(rel) <= StepSignals.BAT_REACH }
            val next = way.next(list)
            val w = bats.firstOrNull { it === next } ?: bats.minByOrNull { it.blockPos.distSqr(rel) } ?: continue
            done(room, w, Vec3.atCenterOf(room.getRealCoords(w.blockPos)).distanceTo(feet) <= 12, "bat")
        }
    }

    // a teammate may have done it: then only this step is done, not those before it
    private fun near(s: Spot, feet: Vec3) = StepSignals.distance(s, feet) <= 8

    private fun done(room: DungeonRoom, w: DungeonWaypoint, passes: Boolean, by: String) {
        val name = room.data?.name ?: return
        NextStep.reached(name, w, passes)
        WaypointStore.changed()
        EngineerClient.logger.info("[WAYPOINTS][STEP] room=$name type=${w.type} order=${w.order} by=$by passes=$passes")
    }
}
