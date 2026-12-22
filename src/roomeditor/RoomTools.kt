package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.clickgui.settings.impl.label
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointEditor
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.utils.Color
import com.engineerclient.EngineerClient
import com.engineerclient.p3sim.SimItems
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB

// What you hold while creating. Clicks stay on the client: none of these does anything to the world.
enum class RoomTool(val id: String, val title: String, val about: List<String>) {
    TYPE("ROOM_TOOL_TYPE", "§6Type", listOf("§eRight click§7: next type to place", "§eLeft click§7: the one before")),
    COPY("ROOM_TOOL_COPY", "§6Copy", listOf("§eRight click§7: copies the waypoint you look at", "§eLeft click§7: cuts it")),
    PASTE("ROOM_TOOL_PASTE", "§6Paste", listOf("§eRight click§7: puts it on the block you look at,", "§7as the next step of the route you edit"));

    companion object {
        fun of(id: String?): RoomTool? = if (id == null || !id.startsWith("ROOM_TOOL_")) null else entries.firstOrNull { it.id == id }
    }
}

// A waypoint copied or cut. fitted = its box was the block's: it takes the new block's
class RoomClip(val w: DungeonWaypoint, val fitted: Boolean, val numbered: Boolean) {
    // Pure. Type, text and look go along; its route, number, doors and links stay behind
    fun on(pos: BlockPos, box: AABB, kind: SecretKind?): DungeonWaypoint = w.copy(
        blockPos = pos, aabb = if (fitted) box else w.aabb, color = w.color.copy(), isClicked = false,
        route = null, order = null, entries = null, fallback = null, link = null, secretKind = if (w.isSecret) kind ?: w.secretKind else null,
    )
}

object RoomTools {
    // kept from room to room
    var clip: RoomClip? = null

    fun held(): RoomTool? = if (!RoomEditor.editing) null else RoomTool.of(mc.player?.mainHandItem?.let { SimItems.idOf(it) })

    fun click(tool: RoomTool, right: Boolean) {
        when (tool) {
            RoomTool.TYPE -> cycle(if (right) 1 else -1)
            RoomTool.COPY -> WaypointEditor.copyAtTarget(cut = !right)
            RoomTool.PASTE -> if (right) WaypointEditor.pasteAtTarget()
        }
    }

    // your own types come after the others
    private fun cycle(by: Int) = with(DungeonWaypoints) {
        val own = customTypes.value
        val types = WaypointType.entries
        val now = nextCustom?.let { c -> own.indexOfFirst { it.name == c }.takeIf { it >= 0 }?.plus(types.size) } ?: waypointType.ordinal
        val to = (now + by).mod(types.size + own.size)
        if (to < types.size) nextType(types[to]) else { nextType(WaypointType.NONE); nextCustom = own[to - types.size].name; color = Color(own[to - types.size].rgba); filled = own[to - types.size].filled }
        EngineerClient.msg("§7Next waypoint: §f${nextCustom ?: waypointType.label}")
    }

    fun clipName(): String? = clip?.w?.let { w -> WaypointRules.typeName(w) + (w.title?.takeIf(String::isNotBlank)?.let { " §7\"$it\"" } ?: "") }
}
