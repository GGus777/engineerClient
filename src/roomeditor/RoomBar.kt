package com.engineerclient.roomeditor

import com.adm.clickgui.settings.impl.label
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointView
import com.adm.utils.skyblock.dungeon.DungeonUtils

// The Room Editor's lines under the waypoint Editor HUD: which mode you are in, what it is on, its keys.
internal object RoomBar {
    fun lines(): List<String> {
        if (!RoomEditor.here) return emptyList()
        val plan = RoomEditor.plan ?: return emptyList()
        return if (RoomEditor.testing) testing(plan) else creating(plan.name)
    }

    private fun testing(plan: RoomPlan): List<String> {
        val route = RoomEditor.shownRoute
        val run = RoomEditor.runRoute()
        val head = listOfNotNull(
            "§a§lTEST", routeOf(route, RoomEditor.routes(plan.name)), "§f" + RoomVariants.label(plan.instance.design, plan.variant.door),
            DungeonUtils.currentRoom?.let(WaypointView::current)?.let { "§7Next §b${it.order} §f${WaypointRules.typeName(it)}" },
        ).joinToString(" §8| ")
        val keys = with(RoomEditorModule) { "§7${key(testFromKey)}: again §8| §7${key(testKey)}: back to create §8| §7${key(fixKey)}: step to fix" }
        return listOfNotNull(head, keys, warning(route, run))
    }

    // Pure. null = a run shows the same
    fun warning(route: String?, run: String?): String? =
        if (route == run) null else if (run == null) "§eIn a run, this door shows no route" else "§eIn a run, this door shows §f$run"

    // Pure
    fun routeOf(route: String?, names: List<String>): String = when {
        route == null -> "§7Always Shown"
        names.size < 2 || route !in names -> "§7Route §f$route"
        else -> "§7Route §f$route §8${names.indexOf(route) + 1}/${names.size}"
    }

    private fun creating(room: String): List<String> {
        val keys = with(RoomEditorModule) {
            val clip = "through walls ${if (RoomEditor.clipping) "§aon" else "§foff"}"
            "§7${key(testKey)}: test §8| §7${key(undoKey)}: undo §8| §7${key(nextRouteKey)}: next route §8| §7${key(clipKey)}: $clip"
        }
        val route = RoomEditor.route
        val head = "§6§lCREATE §8| ${routeOf(route, RoomEditor.routes(room))}"
        val list = WaypointStore.editable(room) ?: return listOf(head, keys)
        RoomEditor.moving?.let { w -> return listOf("$head §8| §eMoving §f${WaypointRules.typeName(w)}§7: middle click its new place, or itself to leave it", keys) }
        return listOf(listOfNotNull(head, next(room, list, route), route?.let { RouteCover.of(room, it) }?.let { "§7Secrets ${it.label}" }, RoomTools.clipName()?.let { "§7Clipboard: §f$it" }).joinToString(" §8| "), keys)
    }

    private fun key(k: com.adm.clickgui.settings.impl.KeybindSetting) = RoomEditor.keyName(k)

    private fun next(room: String, list: List<DungeonWaypoint>, route: String?): String = with(DungeonWaypoints) {
        val name = nextCustom ?: waypointType.label
        if (route == null || !numbered(waypointType, nextCustom)) return "§7Next §f$name"
        val at = RoomEditor.insertPlace(room, list)
        val number = if (waypointType == WaypointType.WALK) "" else "§b${WaypointRules.numberAt(list, route, at)} "
        "§7Next $number§f$name" + if (at == null) "" else " §e(inserting, ${RoomEditor.keyName(RoomEditorModule.insertKey)}: stop)"
    }
}
