package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.render.Etherwarp
import com.adm.utils.devMessage
import com.adm.utils.isEtherwarpItem
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.roomeditor.RoomEditor
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket

object SecretWaypoints {
    @Volatile private var etherTarget: BlockPos? = null
    @Volatile private var etherTime = 0L

    internal fun aimEtherwarp() {
        if (!DungeonUtils.inClear) return
        val player = mc.player ?: return
        val data = player.mainHandItem.isEtherwarpItem() ?: return
        val result = Etherwarp.getEtherPos(player.position(), Etherwarp.getEtherwarpDistance(data))
        val pos = result.pos ?: return
        if (!result.succeeded) return
        etherTime = System.currentTimeMillis()
        etherTarget = pos
    }

    internal fun forgetEtherwarp() {
        etherTarget = null
        etherTime = 0L
    }

    internal fun onTeleport(packet: ClientboundPlayerPositionPacket) {
        val target = etherTarget ?: return
        if (System.currentTimeMillis() - etherTime > 1000) return
        val to = packet.change.position
        val dx = to.x - target.x
        val dy = to.y - target.y
        val dz = to.z - target.z
        if (dx * dx + dy * dy + dz * dz > 9.0) return
        mc.execute { landEtherwarp(target) }
    }

    private fun landEtherwarp(target: BlockPos) {
        if (!DungeonUtils.inClear || RoomEditor.editing) return
        val room = DungeonUtils.currentRoom ?: return
        val list = WaypointView.active(room)
        val rel = room.getRelativeCoords(target)
        val hit = list.firstOrNull { (it.type == WaypointType.ETHERWARP || it.type == WaypointType.BREAKWARP) && it.blockPos == rel } ?: return
        hit.isClicked = true
        room.data?.name?.let { NextStep.reached(it, hit) }
        if (etherTarget == target) forgetEtherwarp()
        WaypointStore.changed()
    }

    // reach = squared block dist; 0 = exact block
    internal fun onPickup(pos: BlockPos, reach: Int, kinds: Set<SecretKind>) {
        mc.execute { pickup(pos, reach, kinds) }
    }

    private fun pickup(pos: BlockPos, reach: Int, kinds: Set<SecretKind>) {
        // editing: every step stays in sight
        if (!DungeonUtils.inClear || RoomEditor.editing) return
        val room = DungeonUtils.currentRoom ?: return
        val list = WaypointView.active(room)
        val rel = room.getRelativeCoords(pos)
        var hit: DungeonWaypoint? = null
        if (reach == 0) {
            hit = list.firstOrNull { WaypointRules.takes(it, kinds) && !it.isClicked && it.blockPos == rel }
        } else {
            var best = Double.MAX_VALUE
            for (waypoint in list) {
                if (!WaypointRules.takes(waypoint, kinds) || waypoint.isClicked) continue
                val d = waypoint.blockPos.distSqr(rel)
                if (d <= reach && d < best) {
                    best = d
                    hit = waypoint
                }
            }
        }
        hit ?: return
        hit.isClicked = true
        for (w in WaypointRules.linked(list, hit)) w.isClicked = true
        room.data?.name?.let { NextStep.reached(it, hit) }
        WaypointStore.changed()
        devMessage("clicked ${hit.blockPos}")
    }

    fun resetSecrets() {
        WaypointStore.clearClicks()
    }
}
