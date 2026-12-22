package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.features.impl.render.Etherwarp
import com.adm.utils.devMessage
import com.adm.utils.isEtherwarpItem
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.clearbreakdown.RoomTracker
import com.engineerclient.roomeditor.RoomEditor
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.world.entity.Relative
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.LeverBlock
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
        val result = Etherwarp.getEtherPos(player.position(), Etherwarp.getEtherwarpDistance(data))
        val pos = result.pos ?: return
        if (result.succeeded) aims.add(pos, System.currentTimeMillis())
    }

    // what a click on a chest took away
    private class Taken(val room: DungeonRoom, val hit: DungeonWaypoint, val with: List<DungeonWaypoint>)
    private val chests = ChestClicks<Taken>()

    internal fun forget() { aims.clear(); chests.clear(); batAt = 0L }

    // a lagging server's word on something may come once you are in another room
    private fun roomOf(x: Double, z: Double): DungeonRoom? =
        RoomTracker.roomAt(x, z)?.takeIf { it.rotation != null && it.clayPos != null } ?: DungeonUtils.currentRoom

    private fun roomOf(pos: BlockPos) = roomOf(pos.x + 0.5, pos.z + 0.5)

    internal fun onTeleport(packet: ClientboundPlayerPositionPacket) {
        if (Relative.X in packet.relatives || Relative.Z in packet.relatives) return
        val to = packet.change.position
        mc.execute { land(to) }
    }

    private fun land(to: Vec3) {
        if (!DungeonUtils.inClear || RoomEditor.editing) return
        val aimed = aims.landed(to, System.currentTimeMillis())
        // on it whatever was aimed at: the server casts from where it has you
        val hit = warpAt(BlockPos.containing(to.x, to.y - 0.9, to.z)) ?: aimed?.let(::warpAt) ?: return StepWatch.arrive(to)
        hit.second.isClicked = true
        hit.first.data?.name?.let { NextStep.reached(it, hit.second) }
        WaypointStore.changed()
    }

    private fun warpAt(pos: BlockPos): Pair<DungeonRoom, DungeonWaypoint>? {
        val room = roomOf(pos) ?: return null
        val rel = room.getRelativeCoords(pos)
        val there = WaypointView.active(room).filter { StepSignals.isWarp(it) && it.blockPos == rel }
        return (there.firstOrNull { !it.isClicked } ?: there.firstOrNull())?.let { room to it }
    }

    internal fun onClick(pos: BlockPos) = mc.execute {
        val taken = pickup(pos, SecretKind.CLICKED) { 0 }
        if (taken != null && mc.level?.getBlockState(pos)?.block is ChestBlock) chests.add(pos.immutable(), taken)
    }

    // a locked chest still holds its secret
    internal fun onLocked() = mc.execute {
        val t = chests.locked() ?: return@execute
        t.hit.isClicked = false
        for (w in t.with) w.isClicked = false
        t.room.data?.name?.let { NextStep.refused(it, t.hit) }
        WaypointStore.changed()
    }

    // found by whoever: the lid opens, an essence or key goes, a lever turns. Says so too if your own click was missed
    internal fun onLid(pos: BlockPos) = mc.execute { chests.opened(pos); found(pos, SecretKind.CHEST) }

    internal fun onBlock(pos: BlockPos, old: BlockState, updated: BlockState) {
        if (!mc.isSameThread) return
        if (old.block is AbstractSkullBlock && updated.isAir) found(pos, SecretKind.ESSENCE, SecretKind.KEY)
        else if (old.block is LeverBlock && updated.block is LeverBlock && old.getValue(LeverBlock.POWERED) != updated.getValue(LeverBlock.POWERED)) found(pos, SecretKind.LEVER)
    }

    private fun found(pos: BlockPos, vararg kinds: SecretKind) {
        val me = mc.player?.position() ?: return
        pickup(pos, kinds.toSet(), passes = Vec3.atCenterOf(pos).distanceTo(me) <= 8) { 0 }
    }

    internal fun onItem(pos: BlockPos) = mc.execute { pickup(pos, SecretKind.ITEMS) { if (it.secretKind == null) 3 else 9 } }

    // one bat may be heard twice, hurt then dead
    internal fun onBat(pos: BlockPos, dead: Boolean) = mc.execute {
        val now = System.currentTimeMillis()
        if (now - batAt > 1000 || batPos.distSqr(pos) > 16) {
            if (pickup(pos, SecretKind.BATS) { if (dead && it.secretKind != null) StepSignals.BAT_REACH else 5 } != null) { batAt = now; batPos = pos }
        }
        if (dead && DungeonUtils.inClear && !RoomEditor.editing) roomOf(pos)?.let { StepWatch.onBatDeath(it, it.getRelativeCoords(pos)) }
    }

    private fun pickup(pos: BlockPos, kinds: Set<SecretKind>, passes: Boolean = true, reach: (DungeonWaypoint) -> Int): Taken? {
        // editing: every step stays in sight
        if (!DungeonUtils.inClear || RoomEditor.editing) return null
        val room = roomOf(pos) ?: return null
        val list = WaypointView.active(room)
        val hit = WaypointRules.nearest(list, kinds, room.getRelativeCoords(pos), reach) ?: return null
        hit.isClicked = true
        val with = WaypointRules.linked(list, hit).filter { !it.isClicked }
        for (w in with) w.isClicked = true
        room.data?.name?.let { NextStep.reached(it, hit, passes) }
        WaypointStore.changed()
        devMessage("clicked ${hit.blockPos}")
        return Taken(room, hit, with)
    }

    fun resetSecrets() {
        WaypointStore.clearClicks()
    }
}
