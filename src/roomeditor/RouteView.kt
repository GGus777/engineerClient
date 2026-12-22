package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.features.impl.dungeon.map.WorldScan
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.utils.IVec2
import com.engineerclient.EngineerClient
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.dungeonpack.pack.Rot
import com.engineerclient.dungeonpack.pack.Tile
import net.minecraft.world.level.chunk.status.ChunkStatus
import java.util.IdentityHashMap

// Which route each room of a run shows: by the door you first came in by. Reads only what the game already shows. Client thread.
object RouteView {
    private class Came(val from: List<Tile>, val x: Double, val z: Double) {
        var known = false
        var variant: String? = null
    }

    private val came = IdentityHashMap<DungeonRoom, Came>()
    private var last: DungeonRoom? = null

    private var forRoom: DungeonRoom? = null
    private var forRevision = -1
    private var forCame: Came? = null
    private var settled = false
    private var route: String? = null

    fun clear() { came.clear(); last = null; forRoom = null; forCame = null; settled = false }

    fun onEnter(room: DungeonRoom?) {
        if (room == null) return
        val from = last?.takeIf { it !== room }?.tiles?.map { Tile(it.x, it.z) }.orEmpty()
        last = room
        // first door counts; one that couldn't be told (leapt in) is tried again
        came[room]?.let { if (!it.known || it.variant != null) return }
        val p = mc.player ?: return
        came[room] = Came(from, p.x, p.z)
    }

    fun routeOf(room: DungeonRoom): String? {
        if (RoomEditor.active) return RoomEditor.route
        val revision = WaypointStore.revision
        val c = came[room]
        if (settled && room === forRoom && revision == forRevision && c === forCame) return route
        forRoom = room; forRevision = revision; forCame = c
        val list = WaypointStore.roomWaypoints(room)
        if (list == null || list.none { it.route != null }) { settled = true; route = null; return null }
        route = RouteRules.pick(list, c?.let { variantOf(room, it) })
        settled = c == null || c.known
        return route
    }

    private fun variantOf(room: DungeonRoom, c: Came): String? {
        if (c.known) return c.variant
        val pack = SecretWaypoints.pack ?: return null
        c.known = true
        val name = room.data?.name ?: return null
        val rot = Rot.fromWord(room.rotation?.name) ?: return null
        val version = RoomVariants.versionOf(pack, name, cores(room))
        val design = version?.let { pack.design(it.design) } ?: pack.designsByName(name).firstOrNull() ?: return null
        val placement = runCatching { design.place(rot, room.tiles.map { Tile(it.x, it.z) }) }.getOrNull() ?: return null
        val door = RoomVariants.doorFrom(design, placement, c.from, c.x, c.z)
        c.variant = door?.let { d -> version?.let { RoomVariant(d, it, RoomVariants.versions(pack, name).size == 1).key } ?: d.key }
        EngineerClient.logger.info("[ROUTES][ENTER] room=$name variant=${c.variant} from=${c.from}")
        return c.variant
    }

    private fun cores(room: DungeonRoom): List<Int> {
        val level = mc.level ?: return emptyList()
        return room.tiles.mapNotNull { t ->
            val cx = (t.x - 6) * 2; val cz = (t.z - 6) * 2
            val chunk = level.chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false) ?: return@mapNotNull null
            WorldScan.getRoomCore(chunk, IVec2(cx * 16 + 7, cz * 16 + 7)).first
        }
    }
}
