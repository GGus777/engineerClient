package com.engineerclient.roomeditor

import com.adm.clickgui.settings.impl.label
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointView
import com.adm.utils.skyblock.dungeon.DungeonUtils

// The Room Editor's lines under the waypoint Editor HUD: what the next middle click does.
internal object RoomBar {
    fun lines(): List<String> {
        if (!RoomEditor.here) return emptyList()
        val route = RoomEditor.route
        val where = if (route == null) "§7Always Shown" else "§7Route §f$route"
        if (RoomEditor.testing) return listOf("§aTesting §8| $where §8| ${nextStep()}§7${RoomEditor.keyName(RoomEditorModule.testKey)}: back to editing, ${RoomEditor.keyName(RoomEditorModule.testFromKey)}: again")
        val breaker = "§7${RoomEditor.keyName(RoomEditorModule.undoKey)}: undo §8| §7${RoomEditor.keyName(RoomEditorModule.clipKey)}: through walls ${if (RoomEditor.clipping) "§aon" else "§foff"}"
        val room = DungeonUtils.currentRoom?.data?.name ?: return listOf(where, breaker)
        val list = WaypointStore.editable(room) ?: return listOf(where, breaker)
        RoomEditor.moving?.let { w -> return listOf("§eMoving §f${WaypointRules.typeName(w)}§7: middle click its new place, or itself to leave it", breaker) }
        val cover = if (route == null) null else RouteCover.of(room, route)
        return listOf("$where §8| ${next(room, list, route)}" + (cover?.let { " §8| §7Secrets ${it.label}" } ?: ""), breaker)
    }

    private fun nextStep(): String {
        val w = DungeonUtils.currentRoom?.let(WaypointView::nextStep) ?: return ""
        return "§7Next §b${w.order} §f${WaypointRules.typeName(w)} §8| "
    }

    private fun next(room: String, list: List<DungeonWaypoint>, route: String?): String = with(DungeonWaypoints) {
        val name = nextCustom ?: waypointType.label
        if (route == null || !numbered(waypointType, nextCustom)) return "§7Next §f$name"
        val at = RoomEditor.insertPlace(room, list)
        val number = if (waypointType == WaypointType.WALK) "" else "§b${WaypointRules.numberAt(list, route, at)} "
        "§7Next $number§f$name" + if (at == null) "" else " §e(inserting, ${RoomEditor.keyName(RoomEditorModule.insertKey)}: stop)"
    }
}
