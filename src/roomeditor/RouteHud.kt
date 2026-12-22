package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointView
import com.adm.features.impl.dungeon.map.tile.MapCheckmark
import com.adm.utils.Colors
import com.adm.utils.render.text
import com.adm.utils.skyblock.dungeon.DungeonUtils
import net.minecraft.client.gui.GuiGraphicsExtractor

// The route of the room you are in, in a run (the Room Editor has RoomBar).
internal object RouteHud {
    private var line = ""
    private var width = 0
    private var version = 0L
    private var drawn = 0L
    private var forRoute: String? = null
    private var forNext: DungeonWaypoint? = null
    private var forAt = 0
    private var forOf = 0

    // 0 = nothing to show; the line itself is made when drawn
    fun hash(): Long {
        if (!DungeonWaypoints.enabled || !DungeonUtils.inClear || RoomEditor.here) return 0L
        val room = DungeonUtils.currentRoom ?: return 0L
        if (DungeonWaypoints.hideWhenDone && room.checkmark == MapCheckmark.GREEN) return 0L
        val route = RouteView.namedIn(room) ?: return 0L
        val next = if (RouteView.namedPack == DungeonWaypoints.editPackId) WaypointView.nextDrawn(room) else null
        if (route != forRoute || next !== forNext || RouteView.namedAt != forAt || RouteView.namedOf != forOf || version == 0L) {
            forRoute = route; forNext = next; forAt = RouteView.namedAt; forOf = RouteView.namedOf
            version++
        }
        return version
    }

    private fun line(route: String, at: Int, of: Int, next: DungeonWaypoint?) =
        "§7Route §f$route" + (if (of > 1) " §8($at/$of)" else "") + (next?.let { " §8| §7Next §b${it.order} §f${WaypointRules.typeName(it)}" } ?: "")

    fun draw(g: GuiGraphicsExtractor, example: Boolean): Pair<Int, Int> {
        if (!example) {
            val now = hash()
            if (now == 0L) return 0 to 0
            if (now != drawn) {
                line = line(forRoute ?: return 0 to 0, forAt, forOf, forNext)
                width = mc.font.width(line)
                drawn = now
            }
        }
        val shown = if (example) "§7Route §fMain §8(1/2) §8| §7Next §b3 §fEtherwarp" else line
        g.text(shown, 0, 0, Colors.WHITE)
        return (if (example) mc.font.width(shown) else width) to 9
    }
}
