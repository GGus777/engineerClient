package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.NextStep
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.features.impl.dungeon.map.DungeonScan
import com.adm.features.impl.dungeon.map.WorldScan
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.utils.IVec2
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.EngineerClient
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.dungeonpack.pack.Rot
import com.engineerclient.dungeonpack.pack.Tile
import io.github.aeterna.gui.HudVersions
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

    // by hand, for the rest of the run
    private class Chosen(val pack: String, val route: String)
    private val chosen = IdentityHashMap<DungeonRoom, Chosen>()

    // One for each room: a teammate's find elsewhere must not have the room you are in built again
    private class View {
        var revision = -1
        // a room is told apart only once its chunk is read
        var name: String? = null
        var came: Came? = null
        var edited: String? = null
        var plan: RoomPlan? = null
        var pack = ""
        var settled = false
        var route: String? = null
        var shown: List<List<DungeonWaypoint>> = emptyList()
        var packs: List<String> = emptyList()
        var named: String? = null
        var namedPack = ""
        var namedAt = 0
        var namedOf = 0
    }

    private val views = IdentityHashMap<DungeonRoom, View>()
    // of the last room asked for, as all below
    private var at = View()
    // whose the lists of shown are
    val packs: List<String> get() = at.packs
    // the route to name on screen, the edit pack's if it has one there; its place among that pack's
    val named: String? get() = at.named
    val namedPack: String get() = at.namedPack
    val namedAt: Int get() = at.namedAt
    val namedOf: Int get() = at.namedOf

    fun clear() { came.clear(); chosen.clear(); last = null; views.clear(); at = View() }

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
    fun routeOf(room: DungeonRoom): String? = resolve(room).route

    // as of the last frame the room was drawn: for the HUD's state hash, which may not read a clock
    fun namedIn(room: DungeonRoom): String? = views[room]?.also { at = it }?.named

    // the door and build you came in by, as routes are given to; null = not known
    fun entryOf(room: DungeonRoom): String? = came[room]?.let { variantOf(room, it) }

    fun nextRoute() {
        if (!DungeonWaypoints.enabled || !DungeonUtils.inClear || RoomEditor.here) return
        val room = DungeonUtils.currentRoom ?: return
        val name = room.data?.name ?: return
        resolve(room)
        val pack = namedPack
        val now = named ?: return EngineerClient.msg("§7$name has no route.")
        val list = WaypointStore.lists(name).firstOrNull { it.first == pack }?.second ?: return
        val names = RouteRules.names(list)
        if (names.size < 2) return EngineerClient.msg("§7$name has no other route than §f$now§7.")
        val to = names[(names.indexOf(now) + 1) % names.size]
        chosen[room] = Chosen(pack, to)
        NextStep.follow(name, pack, to)
        WaypointStore.changed()
        EngineerClient.msg("§7Route §f$to §8(${names.indexOf(to) + 1}/${names.size})")
    }

    // Every selected pack's waypoints to show, a list for each pack, by its own route for the door. Same list until something changes.
    fun shown(room: DungeonRoom): List<List<DungeonWaypoint>> = resolve(room).shown

    private fun resolve(room: DungeonRoom): View {
        val v = views[room] ?: View().also { views[room] = it }
        at = v
        val plan = if (RoomEditor.here) RoomEditor.plan else null
        val edited = if (plan != null) RoomEditor.shownRoute else null
        val pack = DungeonWaypoints.editPackId
        val revision = WaypointStore.revision
        val c = if (plan != null) null else came[room]
        val name = room.data?.name
        if (revision == v.revision && name == v.name && c === v.came && plan === v.plan && edited == v.edited && pack == v.pack && (v.settled || System.currentTimeMillis() < (c?.retryMs ?: 0L))) return v
        v.revision = revision; v.name = name; v.came = c; v.plan = plan; v.edited = edited; v.pack = pack
        val lists = name?.let { WaypointStore.lists(it) }.orEmpty()
        val routes = lists.any { (_, l) -> l.any { it.route != null } }
        val variant = if (plan != null) plan.variant.key else if (routes) c?.let { variantOf(room, it) } else null
        v.route = edited
        v.packs = lists.map { it.first }
        val was = v.named
        v.named = null; v.namedPack = ""; v.namedAt = 0; v.namedOf = 0
        val shown = lists.map { (id, l) ->
            val own = if (plan == null) chosen[room]?.takeIf { it.pack == id }?.route?.takeIf { n -> l.any { it.route == n } } else null
            val r = if (plan != null && id == pack) edited else own ?: RouteRules.pick(l, variant)
            if (id == pack) v.route = r
            if (plan == null && r != null) RouteRules.carryTaken(l, r)
            if (r != null && (v.named == null || id == pack)) {
                val names = RouteRules.names(l)
                v.named = r; v.namedPack = id; v.namedAt = names.indexOf(r) + 1; v.namedOf = names.size
            }
            l.filter { RouteRules.shows(it, r) }
        }
        v.shown = shown
        // found while drawing: the Route HUD looks again
        if (v.named != was) HudVersions.dataChanged()
        v.settled = !routes || c == null || c.known
        return v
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
