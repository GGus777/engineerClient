package com.engineerclient.roomeditor

import com.adm.clickgui.settings.impl.label
import com.adm.events.RenderExtractEvent
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.features.impl.dungeon.map.tile.RoomData
import com.adm.utils.render.drawText
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.dungeonpack.pack.secrets.SecretPack
import com.engineerclient.dungeonpack.pack.secrets.SecretType
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3

// How many of a room's secrets a route goes by. The secrets pack's frame is the one waypoints are saved in.
object RouteCover {
    class Site(val kind: SecretKind, val pos: BlockPos)

    // missing null = the room has secrets whose place isn't known
    class Cover(val covered: Int, val total: Int, val missing: List<Site>?) {
        val label = "${if (covered >= total) "§a" else "§e"}$covered/$total"
        val about = "Secrets this route has a waypoint on: $covered of $total." + when {
            missing == null -> " Where they are isn't all known in this room: secret waypoints are counted."
            missing.isEmpty() -> ""
            else -> " Without one: ${missing.joinToString { it.kind.label }}. The Room Editor shows where."
        }
    }

    // Pure. sites = where every secret is, null = not all known
    fun cover(list: List<DungeonWaypoint>, route: String?, total: Int, sites: List<Site>?): Cover {
        // always shown secrets mark them all: they say nothing of what the route goes by
        val shown = list.filter { RouteRules.shows(it, route) && (route == null || it.route != null || !it.isSecret || it.secretKind == null) }
        if (sites == null) return Cover(shown.filter { it.isSecret && it.secretKind != SecretKind.LEVER && it.secretKind != SecretKind.KEY_SOCKET }.distinctBy { it.blockPos }.size.coerceAtMost(total), total, null)
        // closest first: a waypoint stands for one secret
        val pairs = sites.flatMap { s -> shown.filter { on(it, s) }.map { Triple(s, it.blockPos, it.blockPos.distSqr(s.pos)) } }.sortedBy { it.third }
        val found = HashSet<Site>()
        val used = HashSet<BlockPos>()
        for ((site, at, _) in pairs) if (site !in found && used.add(at)) found += site
        return Cover(found.size, total, sites.filter { it !in found })
    }

    // old packs have waypoints without a type on their secrets
    private fun on(w: DungeonWaypoint, s: Site): Boolean {
        val reach = when {
            w.isSecret -> if (w.secretKind != null && w.secretKind != s.kind) return false else if (s.kind == SecretKind.BAT) 100 else if (s.kind == SecretKind.ITEM) 9 else 3
            w.type == WaypointType.BAT_KILL && s.kind == SecretKind.BAT -> 100
            w.type == null -> if (s.kind == SecretKind.BAT || s.kind == SecretKind.ITEM) 9 else 1
            else -> return false
        }
        return w.blockPos.distSqr(s.pos) <= reach
    }

    private class Known(val total: Int, val sites: List<Site>?)
    private val known = HashMap<String, Known>()
    private var revision = -1
    private val covers = HashMap<Pair<String, String>, Cover>()
    // asked for every frame
    private var lastRoom: String? = null
    private var lastRoute: String? = null
    private var last: Cover? = null

    // the edit pack's; null = a room without secrets, or not loaded yet. Client thread
    fun of(room: String, route: String): Cover? {
        if (revision != WaypointStore.revision) { revision = WaypointStore.revision; covers.clear(); last = null }
        if (last != null && room == lastRoom && route == lastRoute) return last
        val k = known(room) ?: return null
        if (k.total <= 0) return null
        val list = WaypointStore.editable(room) ?: return null
        lastRoom = room; lastRoute = route
        return covers.getOrPut(room to route) { cover(list, route, k.total, k.sites) }.also { last = it }
    }

    private fun known(room: String): Known? {
        known[room]?.let { return it }
        val design = SecretWaypoints.pack?.designsByName(room)?.firstOrNull() ?: return null
        val total = design.baseCores.firstNotNullOfOrNull { RoomData.getRoomData(it) }?.maxSecrets ?: return null
        return Known(total, if (total <= 0) null else sitesOf(design.id, total)).also { known[room] = it }
    }

    // x ids are extras, but in a few rooms secrets too: the count tells
    internal fun sitesOf(design: String, total: Int): List<Site>? =
        SecretPack.bundled.design(design)?.sites?.let { all -> all.filter { !it.id.startsWith('x') }.takeIf { it.size == total } ?: all.takeIf { it.size == total } }?.map { Site(kind(it.type), BlockPos(it.pos.x, it.pos.y, it.pos.z)) }

    private fun kind(t: SecretType) = when (t) {
        SecretType.CHEST, SecretType.LOCKED_CHEST -> SecretKind.CHEST
        SecretType.ESSENCE -> SecretKind.ESSENCE
        SecretType.ITEM -> SecretKind.ITEM
        SecretType.BAT -> SecretKind.BAT
        SecretType.KEY -> SecretKind.KEY
    }

    fun drawMissing(event: RenderExtractEvent, room: DungeonRoom) {
        if (!RoomEditorModule.missing.value) return
        val missing = of(room.data?.name ?: return, RoomEditor.route ?: return)?.missing ?: return
        for (s in missing) {
            val p = room.getRealCoords(s.pos)
            event.drawText(NAMES.getValue(s.kind), Vec3(p.x + 0.5, p.y + 1.2, p.z + 0.5), DungeonWaypoints.titleScale, false, -1)
        }
    }

    private val NAMES = SecretKind.entries.associateWith { "§cMissing: ${it.label}" }
}
