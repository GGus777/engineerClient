package com.engineerclient.roomeditor

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.utils.Color
import com.engineerclient.EngineerClient
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.dungeonpack.pack.Pos
import com.engineerclient.dungeonpack.pack.secrets.DesignSecrets
import com.engineerclient.dungeonpack.pack.secrets.SecretPack
import com.engineerclient.dungeonpack.pack.secrets.SecretType
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB

// An always shown waypoint on every known secret of a room. The secrets pack's frame is the one waypoints are saved in.
object SecretPoints {
    data class Point(val kind: SecretKind, val pos: BlockPos, val link: BlockPos? = null)
    class Made(val list: List<DungeonWaypoint>, val added: Int, val typed: Int)

    // Pure. With the levers that unlock a chest, and where the Redstone Key goes
    fun of(d: DesignSecrets): List<Point> = SecretSpots.counted(d).flatMap { s ->
        when (s.type) {
            SecretType.CHEST -> listOf(Point(SecretKind.CHEST, s.pos.block()))
            SecretType.LOCKED_CHEST -> listOfNotNull(Point(SecretKind.CHEST, s.pos.block()), s.lever?.let { Point(SecretKind.LEVER, it.block()) })
            SecretType.ESSENCE -> listOf(Point(SecretKind.ESSENCE, s.pos.block()))
            SecretType.ITEM -> listOf(Point(SecretKind.ITEM, s.pos.block()))
            SecretType.BAT -> listOf(Point(SecretKind.BAT, s.pos.block()))
            SecretType.KEY -> d.key?.let { k ->
                // it lies in one of these places: found, the others go too
                val at = k.skulls.map { it.first.block() }.ifEmpty { listOf(s.pos.block()) }
                at.mapIndexed { i, p -> Point(SecretKind.KEY, p, at[(i + 1) % at.size].takeIf { it != p }) } + Point(SecretKind.KEY_SOCKET, k.socket.block())
            } ?: listOf(Point(SecretKind.KEY, s.pos.block()))
        }
    }.distinct()

    // Pure. A secret already marked as one is left alone; an always shown waypoint without a type on it gets its kind and keeps all else
    fun merge(list: List<DungeonWaypoint>, points: List<Point>, color: Color): Made {
        val out = ArrayList(list)
        val used = HashSet<Int>()
        fun find(p: Point, reach: Int, fits: (DungeonWaypoint) -> Boolean): Int? =
            out.indices.filter { i -> i !in used && out[i].route == null && out[i].blockPos.distSqr(p.pos) <= reach && fits(out[i]) }.minByOrNull { out[it].blockPos.distSqr(p.pos) }
        val near = points.associateWith { if (it.kind == SecretKind.ITEM) 3 else if (it.kind == SecretKind.BAT) 10 else 0 }
        // all that are marked first: none of those is taken for a neighbour
        val left = points.filter { p -> find(p, near.getValue(p)) { it.isSecret && it.secretKind == p.kind }?.also { used += it } == null }
        var added = 0
        var typed = 0
        for (p in left) {
            val i = find(p, near.getValue(p)) { it.custom == null && (it.type == null || it.isSecret && it.secretKind == null) }
            if (i != null) {
                out[i] = out[i].copy(type = WaypointType.SECRET, secretKind = p.kind, link = out[i].link ?: p.link)
                typed++
            } else {
                out += DungeonWaypoint(p.pos, color.copy(), false, false, box(p.kind), title(p.kind), WaypointType.SECRET, secretKind = p.kind, link = p.link)
                added++
            }
            used += i ?: out.lastIndex
        }
        return Made(out, added, typed)
    }

    // what isn't seen from afar, or not known for what it is
    private fun title(kind: SecretKind): String? = when (kind) {
        SecretKind.BAT -> "Bat"
        SecretKind.KEY -> "Redstone Key"
        SecretKind.KEY_SOCKET -> "Key Goes Here"
        else -> null
    }

    private fun box(kind: SecretKind): AABB = when (kind) {
        SecretKind.CHEST -> AABB(0.0625, 0.0, 0.0625, 0.9375, 0.875, 0.9375)
        SecretKind.ESSENCE, SecretKind.KEY -> AABB(0.25, 0.0, 0.25, 0.75, 0.5, 0.75)
        SecretKind.KEY_SOCKET -> AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        else -> AABB(0.25, 0.25, 0.25, 0.75, 0.75, 0.75)
    }

    private fun Pos.block() = BlockPos(x, y, z)

    // client thread from here. The button for every room: asks first, then takes it back
    const val ABOUT = "Puts an always shown waypoint on every known secret of every room, in the pack you edit. Yours without a type there get one and keep their place, color and text; nothing is removed. Click again to take it all back."
    var asked = false
        private set
    private class Batch(val pack: String, val before: Map<String, List<DungeonWaypoint>>, val after: Map<String, List<DungeonWaypoint>>)
    private var batch: Batch? = null
    private fun last() = batch?.takeIf { it.pack == DungeonWaypoints.editPackId }

    val label get() = if (asked) "§cSure?" else if (last() != null) "Take Secrets Back" else "Add Secrets"

    fun leave() { asked = false }

    fun click() {
        if (!asked) { asked = true; return }
        asked = false
        val b = last() ?: return addTo(SecretWaypoints.pack?.designs?.map { it.name }?.distinct() ?: return).let {}
        batch = null
        // rooms changed since keep their waypoints
        val back = b.before.filter { (room, _) -> WaypointStore.editable(room) == b.after[room] }
        for ((room, was) in back) WaypointStore.editable(room)!!.let { it.clear(); it.addAll(was) }
        WaypointStore.roomsEdited(back.keys)
        EngineerClient.msg("§7Secrets taken back in §f${back.size}§7 rooms${if (back.size < b.before.size) ", ${b.before.size - back.size} were changed since and stay" else ""}.")
    }

    fun addTo(rooms: List<String>) {
        val pack = SecretWaypoints.pack ?: return
        val before = LinkedHashMap<String, List<DungeonWaypoint>>()
        val after = LinkedHashMap<String, List<DungeonWaypoint>>()
        var added = 0
        var typed = 0
        for (room in rooms) {
            val points = pack.designsByName(room).mapNotNull { SecretPack.bundled.design(it.id) }.flatMap(::of).distinct()
            if (points.isEmpty()) continue
            val list = WaypointStore.editable(room) ?: return EngineerClient.msg("§cYour waypoints are still loading, try again in a moment.")
            val made = merge(list, points, DungeonWaypoints.colorOf(WaypointType.SECRET))
            if (made.added + made.typed == 0) continue
            before[room] = ArrayList(list)
            after[room] = made.list
            list.clear()
            list.addAll(made.list)
            added += made.added
            typed += made.typed
        }
        if (after.isEmpty()) return EngineerClient.msg("§7Every known secret here is marked already.")
        WaypointStore.roomsEdited(after.keys)
        if (rooms.size > 1) batch = Batch(DungeonWaypoints.editPackId, before, after)
        EngineerClient.logger.info("[ROOMEDITOR][SECRET_POINTS] pack={} rooms={} added={} typed={}", DungeonWaypoints.editPackId, after.size, added, typed)
        EngineerClient.msg("§aSecrets§7: §f$added§7 waypoints added, §f$typed§7 of yours now go away with their secret, in §f${after.size}§7 room${if (after.size == 1) "" else "s"}.")
    }
}
