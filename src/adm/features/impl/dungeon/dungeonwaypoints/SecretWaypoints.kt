package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.features.impl.render.Etherwarp
import com.adm.utils.devMessage
import com.adm.utils.isEtherwarpItem
import com.adm.utils.itemId
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.clearbreakdown.RoomTracker
import com.engineerclient.roomeditor.RoomEditor
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.world.entity.Relative
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.level.block.TrappedChestBlock
import net.minecraft.world.level.block.WallSkullBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3

object SecretWaypoints {
    private val aims = EtherAims()
    private var batAt = 0L
    private var batPos = BlockPos.ZERO

    internal fun aimEtherwarp() {
        if (!DungeonUtils.inClear) return
        val player = mc.player ?: return
        val data = player.mainHandItem.isEtherwarpItem() ?: return
        // only a short teleport when standing up
        if (!player.isShiftKeyDown && player.lastSentInput?.shift() != true && data.itemId != "ETHERWARP_CONDUIT") return
        val result = Etherwarp.getEtherPos(player.position(), Etherwarp.getEtherwarpDistance(data), etherWarp = true)
        aims.add(result.pos?.takeIf { result.succeeded }, System.currentTimeMillis())
    }

    // what a click on a chest took away
    private class Taken(val room: DungeonRoom, val hit: DungeonWaypoint, val with: List<DungeonWaypoint>)
    private val chests = ChestClicks<Taken>()

    private val items = IntOpenHashSet()

    internal fun forget() { aims.clear(); chests.clear(); items.clear(); batAt = 0L }

    // a lagging server's word on something may come once you are in another room
    private fun roomOf(x: Double, z: Double): DungeonRoom? {
        val at = RoomTracker.roomAt(x, z) ?: return DungeonUtils.currentRoom
        return at.takeIf { it.rotation != null && it.clayPos != null }
    }

    private fun roomOf(pos: BlockPos) = roomOf(pos.x + 0.5, pos.z + 0.5)

    internal fun onTeleport(packet: ClientboundPlayerPositionPacket) {
        if (Relative.X in packet.relatives || Relative.Y in packet.relatives || Relative.Z in packet.relatives) return
        val to = packet.change.position
        mc.execute { land(to) }
    }

    private fun land(to: Vec3) {
        if (!DungeonUtils.inClear || RoomEditor.editing) return
        // put at the start of a try
        if (StepWatch.isQuiet()) return StepWatch.settled()
        val now = System.currentTimeMillis()
        // pulled back, leapt or a short teleport: no etherwarp
        if (!aims.waits(now)) return StepWatch.arrive(to)
        val aimed = aims.landed(to, now)
        // on it whatever was aimed at: the server casts from where it has you
        val hit = warpAt(BlockPos.containing(to.x, to.y - 0.9, to.z)) ?: aimed?.let(::warpAt) ?: return StepWatch.arrive(to)
        // put back where you already were: the one sent since is still on its way
        if (aimed == null && !hit.second.isClicked) aims.answered()
        hit.second.isClicked = true
        hit.first.data?.name?.let { NextStep.reached(it, hit.second) }
        WaypointStore.changed()
    }

    private fun warpAt(pos: BlockPos): Pair<DungeonRoom, DungeonWaypoint>? {
        val room = roomOf(pos) ?: return null
        val rel = room.getRelativeCoords(pos)
        val there = WaypointView.active(room).filter { StepSignals.isWarp(it) && it.blockPos == rel }
        val ways = WaypointView.ways(room)
        val next = ways.map { (way, list) -> way.next(list) }
        return (there.firstOrNull { w -> next.any { it === w } }
            ?: there.firstOrNull { w -> !w.isClicked && ways.all { (_, list) -> StepSignals.counts(w, null, NextStep.steps(list)) } }
            ?: there.firstOrNull { it.isClicked })?.let { room to it }
    }

    internal fun onClick(pos: BlockPos) = mc.execute {
        val taken = pickup(pos, SecretKind.CLICKED) { 0 }
        // one that took nothing is answered too
        if (DungeonUtils.inClear && !RoomEditor.editing && mc.level?.getBlockState(pos)?.block.let { it is ChestBlock && it !is TrappedChestBlock }) chests.add(pos.immutable(), taken, System.currentTimeMillis())
    }

    // a locked chest still holds its secret
    internal fun onLocked() = mc.execute {
        val all = chests.locked(System.currentTimeMillis())
        for (t in all) {
            t.hit.isClicked = false
            for (w in t.with) w.isClicked = false
            val name = t.room.data?.name ?: continue
            // another route may have been picked since
            for ((_, list) in WaypointStore.lists(name)) RouteRules.giveBack(list, t.hit)
            NextStep.refused(name, t.hit)
        }
        if (all.isNotEmpty()) WaypointStore.changed()
    }

    // found by whoever: the lid opens, an essence or key goes, a lever turns. Says so too if your own click was missed
    internal fun onLid(pos: BlockPos) = mc.execute { chests.opened(pos.immutable()); found(pos, SecretKind.CHEST) }

    internal fun onBlock(pos: BlockPos, old: BlockState, updated: BlockState) {
        if (!mc.isSameThread) return
        if (old.block is AbstractSkullBlock && updated.isAir) found(pos, SecretKind.ESSENCE, SecretKind.KEY)
        // the Redstone Key put on its block, on top or on a side
        else if (old.isAir && updated.block is AbstractSkullBlock) found(if (updated.hasProperty(WallSkullBlock.FACING)) pos.relative(updated.getValue(WallSkullBlock.FACING).opposite) else pos.below(), SecretKind.KEY_SOCKET)
        else if (old.block is LeverBlock && updated.block is LeverBlock && old.getValue(LeverBlock.POWERED) != updated.getValue(LeverBlock.POWERED)) found(pos, SecretKind.LEVER)
    }

    private fun found(pos: BlockPos, vararg kinds: SecretKind) {
        pickup(pos, kinds.toSet(), passes = within(pos, 8.0)) { 0 }
    }

    // further off, a teammate did it: the steps before it aren't behind you
    private fun within(pos: BlockPos, blocks: Double) = mc.player?.position()?.let { Vec3.atCenterOf(pos).distanceTo(it) <= blocks } == true

    // told twice: picked up, then gone
    internal fun onItem(id: Int, pos: BlockPos) = mc.execute { if (items.add(id)) pickup(pos, SecretKind.ITEMS) { if (it.secretKind == null) 3 else 9 } }

    // one bat may be heard twice, hurt then dead
    internal fun onBat(pos: BlockPos, dead: Boolean) = mc.execute {
        val now = System.currentTimeMillis()
        if (now - batAt > 1000 || batPos.distSqr(pos) > 16) {
            if (pickup(pos, SecretKind.BATS, passes = within(pos, 12.0)) { if (dead && it.secretKind != null) StepSignals.BAT_REACH else 5 } != null) { batAt = now; batPos = pos }
        }
        if (dead && DungeonUtils.inClear && !RoomEditor.editing) roomOf(pos)?.let { StepWatch.onBatDeath(it, it.getRelativeCoords(pos)) }
    }

    private fun pickup(pos: BlockPos, kinds: Set<SecretKind>, passes: Boolean = true, reach: (DungeonWaypoint) -> Int): Taken? {
        // editing: every step stays in sight
        if (!DungeonUtils.inClear || RoomEditor.editing) return null
        val room = roomOf(pos) ?: return null
        val list = WaypointView.active(room)
        val all = WaypointRules.taken(list, kinds, room.getRelativeCoords(pos), reach)
        val hit = all.firstOrNull() ?: return null
        hit.isClicked = true
        val with = (all.drop(1) + all.flatMap { WaypointRules.linked(list, it) }).filter { it !== hit && !it.isClicked }.distinctBy { System.identityHashCode(it) }
        for (w in with) w.isClicked = true
        room.data?.name?.let { NextStep.reached(it, hit, passes) }
        WaypointStore.changed()
        devMessage("clicked ${hit.blockPos}")
        return Taken(room, hit, with)
    }

    fun resetSecrets() {
        forget()
        WaypointStore.clearClicks()
    }
}
