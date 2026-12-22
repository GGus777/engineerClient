package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointEditor
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointView
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.EngineerClient
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.p3sim.Fight
import com.engineerclient.p3sim.P3Sim
import com.engineerclient.p3sim.Sim
import com.engineerclient.p3sim.SimServer
import com.engineerclient.p3sim.SimWorld
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.chunk.ChunkAccess

// One dungeon room in the ADS world, to make routes (RouteRules) in: edit mode flies and places steps, test mode plays it (survival, ADS items and speed).
// Only ever active in that singleplayer world. A room, door or build change makes the world again.
object RoomEditor {
    @Volatile private var build: RoomBuild? = null
    // taken by the sim server when it starts: the one still running keeps its own till it stopped
    @Volatile private var next: RoomBuild? = null
    @Volatile var testing = false
        private set
    // route steps go to; null = waypoints every route shows
    @Volatile var route: String? = null

    val plan: RoomPlan? get() = build?.plan
    val active: Boolean get() = build != null
    // client: a world of our own for sure, whatever the server thread left behind
    val here: Boolean get() = active && P3Sim.localSim
    val editing: Boolean get() = here && !testing

    private class Draft { val variants = LinkedHashSet<String>(); var fallback = false }

    // routes without a step yet, by pack and room: a pack only knows routes by their steps, so what was given to one meanwhile waits here
    private val allDrafts = HashMap<Pair<String, String>, LinkedHashMap<String, Draft>>()
    private fun drafts(room: String) = allDrafts[DungeonWaypoints.editPackId to room]
    private fun draft(room: String, name: String) = allDrafts.getOrPut(DungeonWaypoints.editPackId to room) { LinkedHashMap() }.getOrPut(name) { Draft() }

    fun routes(room: String): List<String> = (WaypointStore.editable(room)?.let(RouteRules::names).orEmpty() + drafts(room)?.keys.orEmpty()).distinct()

    fun newRoute(room: String, name: String) {
        if (name !in routes(room)) draft(room, name)
        route = name
    }

    fun assigned(room: String, variant: String): String? =
        WaypointStore.editable(room)?.let { RouteRules.assigned(it, variant) } ?: drafts(room)?.entries?.firstOrNull { variant in it.value.variants }?.key

    fun assign(room: String, variant: String, name: String?) {
        val list = WaypointStore.editable(room) ?: return
        drafts(room)?.forEach { (n, d) -> if (n == name) d.variants += variant else d.variants -= variant }
        RouteRules.assign(list, variant, name)
        WaypointStore.roomEdited(room)
    }

    fun forgetDraft(room: String, name: String) { drafts(room)?.remove(name) }

    // w as the next step of a route (null = no route)
    fun addStep(room: String, list: MutableList<DungeonWaypoint>, w: DungeonWaypoint, name: String?) {
        RouteRules.add(list, w, name)
        settleDraft(room, list, name ?: return)
    }

    private fun settleDraft(room: String, list: MutableList<DungeonWaypoint>, name: String) {
        val d = drafts(room)?.remove(name) ?: return
        for (v in d.variants) RouteRules.assign(list, v, name)
        if (d.fallback) RouteRules.setFallback(list, name)
    }

    // a route's last step: its doors and default stay for the next one
    fun removeStep(room: String, list: MutableList<DungeonWaypoint>, w: DungeonWaypoint): Boolean {
        if (!RouteRules.remove(list, w)) return false
        val name = w.route ?: return true
        if (list.none { it.route == name }) draft(room, name).let { it.variants += w.entries.orEmpty(); it.fallback = w.fallback == true }
        return true
    }

    // every waypoint without a route -> one route
    fun adopt(room: String, list: MutableList<DungeonWaypoint>, name: String) {
        RouteRules.adopt(list, name)
        settleDraft(room, list, name)
    }

    fun open(name: String, variant: RoomVariant, route: String?) {
        val pack = SecretWaypoints.pack ?: return EngineerClient.msg("§7Room Editor: the rooms are still loading, try again in a moment.")
        if (P3Sim.inSim && !P3Sim.localSim) return EngineerClient.msg("§cRoom Editor: leave the ADS party first.")
        val built = try { RoomPlan.of(pack, name, variant, P3Sim.roomAllDoors.value)?.let { RoomBuild(it, pack) } }
            catch (t: Throwable) { EngineerClient.logger.error("[ROOMEDITOR][BUILD_FAILED] room=$name variant=${variant.key}", t); null }
        if (built == null) return EngineerClient.msg("§cRoom Editor: $name can't be built.")
        this.route = route
        testing = false
        if (!DungeonWaypoints.enabled) DungeonWaypoints.toggle()
        EngineerClient.logger.info("[ROOMEDITOR][OPEN] room=$name variant=${variant.key} edits=${built.plan.edits.size}")
        if (P3Sim.inSim) SimWorld.rebuild(built) else SimWorld.open(built)
    }

    // SimWorld, before it makes the world; null = ordinary ADS
    fun prepare(room: RoomBuild?) { next = room }
    val preparing: Boolean get() = next != null
    fun current(): RoomBuild? = build
    fun begin() { build = next; next = null; RoomEditorMobs.preload() }
    fun end() { build = null; testing = false; RoomEditorMobs.forget() }

    @JvmStatic fun fill(chunk: ChunkAccess) { build?.fill(chunk) }

    // server thread from here
    fun join(p: ServerPlayer) {
        Fight.setup(p)
        toStart(p)
        mode(p)
        refreshMobs()
        Fight.later(20, "room editor welcome") {
            Sim.note("§f${plan?.name}§7. Right click: add or remove a step. Middle click: next waypoint type. §f${P3Sim.roomTestKey.value.displayName.string}§7: try the route. Nether Star or /ads: doors and routes.")
        }
    }

    private fun toStart(p: ServerPlayer) { plan?.spawn?.let { Sim.tp(p, it.x, it.y, it.z, it.yaw, 0f) } }

    private fun mode(p: ServerPlayer) {
        p.abilities.mayfly = !testing
        p.abilities.flying = !testing
        p.abilities.flyingSpeed = if (testing) 0.05f else 0.1f
        p.onUpdateAbilities()
    }

    fun tick() {
        val room = plan ?: return
        for (p in Sim.players()) if (p.y < room.instance.volume.y0 - 10) toStart(p)
    }

    fun refreshMobs() {
        val level = SimServer.level ?: return
        val room = plan ?: return
        if (P3Sim.roomMobs.value) RoomEditorMobs.spawn(level, room, 0) else RoomEditorMobs.clear()
    }

    // client
    fun toggleMobs() {
        P3Sim.roomMobs.value = !P3Sim.roomMobs.value
        SimServer.run("room mobs") { refreshMobs() }
    }

    fun toggleTest() {
        if (!active) return
        testing = !testing
        if (testing) WaypointStore.clearClicks()
        val start = testing
        SimServer.run("room editor mode") {
            val p = SimServer.player ?: return@run
            Sim.asPlayer(p) { Fight.applySpeed(p) }
            mode(p)
            if (start) toStart(p)
        }
        EngineerClient.msg(if (testing) "§aTesting§7: from the door, survival, ADS items and speed." else "§eEditing§7: flying, clicks place steps.")
    }

    enum class StepEdit { LONG, EARLIER, LATER }

    // the waypoint you look at, in the pack being edited
    fun editStep(what: StepEdit) {
        val room = DungeonUtils.currentRoom ?: return EngineerClient.msg("§cNo room.")
        val list = WaypointStore.editable(room) ?: return EngineerClient.msg("§cWaypoints are still loading.")
        val at = WaypointEditor.target()?.let { room.getRelativeCoords(it) }
        val w = list.filter { it.blockPos == at && WaypointView.shows(room, it) }.maxByOrNull { if (it.route != null) 1 else 0 }
            ?: return EngineerClient.msg("§cLook at a waypoint of your edit pack.")
        val done = when (what) {
            StepEdit.LONG -> { list[list.indexOfFirst { it === w }] = w.copy(long = if (w.long == true) null else true); true }
            StepEdit.EARLIER -> RouteRules.move(list, w, -1)
            StepEdit.LATER -> RouteRules.move(list, w, 1)
        }
        if (!done) return EngineerClient.msg("§cThat step can't move further.")
        WaypointStore.roomEdited(room)
        if (what == StepEdit.LONG) EngineerClient.msg(if (w.long == true) "§7No longer a long secret." else "§7Marked as a long secret (Hide Long Secrets).")
    }
}
