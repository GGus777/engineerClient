package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.events.RenderExtractEvent
import com.adm.features.ModuleManager
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointView
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.utils.render.drawText
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.EngineerClient
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import java.util.IdentityHashMap

// A room noted in a run, to fix its route later. variant = RoomVariant key you came in by, step = the one highlighted then. Field names = saved.
// at = the step's block, only of one noted in a test
data class RoomMark(val room: String, val variant: String? = null, val route: String? = null, val step: String? = null, val at: List<Int>? = null) {
    val pos: BlockPos? get() = at?.takeIf { it.size == 3 }?.let { (x, y, z) -> BlockPos(x, y, z) }
}

object RoomMarks {
    private val all get() = DungeonWaypoints.marks.value

    fun of(room: String): List<RoomMark> = all.filter { it.room == room }

    // one per room and door; true = noted, false = taken back
    fun toggle(list: MutableList<RoomMark>, m: RoomMark): Boolean {
        if (list.removeAll { it.at == null && it.room == m.room && it.variant == m.variant }) return false
        return list.add(m)
    }

    // in a test: one per step of a route, whatever door it was tried from
    fun toggleStep(list: MutableList<RoomMark>, m: RoomMark): Boolean {
        if (list.removeAll { it.at == m.at && it.room == m.room && it.route == m.route }) return false
        return list.add(m)
    }

    fun markStep() {
        if (!RoomEditor.trying || mc.gui.screen() != null) return
        val plan = RoomEditor.plan ?: return
        val w = DungeonUtils.currentRoom?.let(WaypointView::current) ?: return EngineerClient.msg("§7There is no step left to mark.")
        val step = "step ${w.order} ${WaypointRules.typeName(w)}"
        val on = toggleStep(all, RoomMark(plan.name, plan.variant.key, w.route, step, listOf(w.blockPos.x, w.blockPos.y, w.blockPos.z)))
        save()
        EngineerClient.msg(if (on) "§6To fix§7: §f$step§7. It is noted on the room's page." else "§7No longer marked: §f$step§7.")
    }

    fun draw(event: RenderExtractEvent, room: DungeonRoom) {
        val name = room.data?.name ?: return
        for (m in all) {
            if (m.room != name || m.route != RoomEditor.route) continue
            val p = room.getRealCoords(m.pos ?: continue)
            event.drawText("§6To fix", Vec3(p.x + 0.5, p.y + 1.4, p.z + 0.5), DungeonWaypoints.titleScale, false, -1)
        }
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
