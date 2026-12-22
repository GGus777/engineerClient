package com.engineerclient.roomeditor

import com.adm.features.ModuleManager
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointView
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.EngineerClient
import java.util.IdentityHashMap

// A room noted in a run, to fix its route later. variant = RoomVariant key you came in by, step = the one highlighted then. Field names = saved.
data class RoomMark(val room: String, val variant: String? = null, val route: String? = null, val step: String? = null)

object RoomMarks {
    private val all get() = DungeonWaypoints.marks.value

    fun of(room: String): List<RoomMark> = all.filter { it.room == room }

    // one per room and door; true = noted, false = taken back
    fun toggle(list: MutableList<RoomMark>, m: RoomMark): Boolean {
        if (list.removeAll { it.room == m.room && it.variant == m.variant }) return false
        return list.add(m)
    }

    // noted in this run: the door may be known only at the second press
    private val noted = IdentityHashMap<DungeonRoom, RoomMark>()
    fun forgetRun() = noted.clear()

    fun remove(m: RoomMark) { if (all.remove(m)) save() }

    // display only: writes a file, sends nothing
    fun markHere() {
        if (!DungeonWaypoints.enabled || !DungeonUtils.inClear || RoomEditor.here) return
        val room = DungeonUtils.currentRoom ?: return
        val name = room.data?.name ?: return EngineerClient.msg("§7This room isn't known yet.")
        RouteView.routeOf(room)
        val route = RouteView.named
        val step = if (RouteView.namedPack == DungeonWaypoints.editPackId) WaypointView.nextStep(room)?.let { "step ${it.order} ${WaypointRules.typeName(it)}" } else null
        val old = noted.remove(room)?.takeIf { all.remove(it) }
        val mark = RoomMark(name, RouteView.entryOf(room), route, step)
        val on = old == null && toggle(all, mark)
        if (on) noted[room] = mark
        save()
        EngineerClient.msg(if (on) "§6$name§7 is marked to fix${step?.let { ", at $it" } ?: ""}. Find it in the Room Editor, under To Fix." else "§7$name is no longer marked.")
    }

    private fun save() {
        DungeonWaypoints.marks.markChanged()
        ModuleManager.saveModule(DungeonWaypoints)
    }
}
