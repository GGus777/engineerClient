package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.features.impl.dungeon.map.DungeonScan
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
        var retryMs = 0L
    }

    private val came = IdentityHashMap<DungeonRoom, Came>()
    private var last: DungeonRoom? = null

    private var forRoom: DungeonRoom? = null
    private var forRevision = -1
    private var forCame: Came? = null
    private var forEdited: String? = null
    private var forPlan: RoomPlan? = null
    private var forPack = ""
    private var settled = false
    private var route: String? = null
    private var shown: List<List<DungeonWaypoint>> = emptyList()
    // whose the lists of shown are, as of the last look at a room
    var packs: List<String> = emptyList()
        private set

    fun clear() { came.clear(); last = null; forRoom = null; forCame = null; settled = false; shown = emptyList(); packs = emptyList() }

    fun onEnter(room: DungeonRoom?) {
        if (room == null) return
        val from = last?.takeIf { it !== room }?.tiles?.map { Tile(it.x, it.z) }.orEmpty()
        last = room
        // first door counts; one that couldn't be told (leapt in) is tried again
        came[room]?.let { if (!it.known || it.variant != null) return }
        val p = mc.player ?: return
        came[room] = Came(from, p.x, p.z)
    }

    // the edit pack's
    fun routeOf(room: DungeonRoom): String? { resolve(room); return route }

    // Every selected pack's waypoints to show, a list for each pack, by its own route for the door. Same list until something changes.
    fun shown(room: DungeonRoom): List<List<DungeonWaypoint>> { resolve(room); return shown }

    private fun resolve(room: DungeonRoom) {
        val plan = if (RoomEditor.here) RoomEditor.plan else null
        val edited = if (plan != null) RoomEditor.route else null
        val pack = DungeonWaypoints.editPackId
        val revision = WaypointStore.revision
        val c = if (plan != null) null else came[room]
        if (room === forRoom && revision == forRevision && c === forCame && plan === forPlan && edited == forEdited && pack == forPack && (settled || System.currentTimeMillis() < (c?.retryMs ?: 0L))) return
        forRoom = room; forRevision = revision; forCame = c; forPlan = plan; forEdited = edited; forPack = pack
        val lists = room.data?.name?.let { WaypointStore.lists(it) }.orEmpty()
        val routes = lists.any { (_, l) -> l.any { it.route != null } }
        val variant = if (plan != null) plan.variant.key else if (routes) c?.let { variantOf(room, it) } else null
        route = edited
        packs = lists.map { it.first }
        shown = lists.map { (id, l) ->
            val r = if (plan != null && id == pack) edited else RouteRules.pick(l, variant)
            if (id == pack) route = r
            l.filter { RouteRules.shows(it, r) }
        }
        settled = !routes || c == null || c.known
    }

    // null and not known yet while the room or its chunks are still coming in: asked again
    private fun variantOf(room: DungeonRoom, c: Came): String? {
        if (c.known) return c.variant
        c.retryMs = System.currentTimeMillis() + 500
        val pack = SecretWaypoints.pack ?: return null
        val name = room.data?.name ?: return null
        val rot = Rot.fromWord(room.rotation?.name) ?: return null
        val cores = cores(room) ?: return null
        val version = RoomVariants.versionOf(pack, name, cores)
        val design = version?.let { pack.design(it.design) } ?: pack.designsByName(name).firstOrNull() ?: return null
        if (room.tiles.size != design.tiles.size) return null
        val placement = runCatching { design.place(rot, room.tiles.map { Tile(it.x, it.z) }) }.getOrNull() ?: return null
        val door = RoomVariants.doorFrom(design, placement, c.from, c.x, c.z, joined = ::joined)
        c.known = true
        c.variant = door?.let { d -> version?.let { RoomVariant(d, it, RoomVariants.versions(pack, name).size == 1).key } ?: d.key }
        EngineerClient.logger.info("[ROUTES][ENTER] room=$name variant=${c.variant} from=${c.from}")
        return c.variant
    }

    // a door the map knows between two tiles
    private fun joined(a: Tile, b: Tile): Boolean {
        val i = a.z * 6 + a.x; val j = b.z * 6 + b.x
        return DungeonScan.doors.values.any { it.originTileIndex == i && it.destinationTileIndex == j || it.originTileIndex == j && it.destinationTileIndex == i }
    }

    private fun cores(room: DungeonRoom): List<Int>? {
        val level = mc.level ?: return null
        return room.tiles.map { t ->
            val cx = (t.x - 6) * 2; val cz = (t.z - 6) * 2
            val chunk = level.chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false) ?: return null
            WorldScan.getRoomCore(chunk, IVec2(cx * 16 + 7, cz * 16 + 7)).first
        }
    }
}
