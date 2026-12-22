package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.clickgui.settings.impl.KeybindSetting
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.NextStep
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointEditor
import com.adm.features.impl.dungeon.dungeonwaypoints.StepWatch
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.EngineerClient
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.p3sim.Arena
import com.engineerclient.p3sim.Fight
import com.engineerclient.p3sim.P3Sim
import com.engineerclient.p3sim.Sim
import com.engineerclient.p3sim.SimItems
import com.engineerclient.p3sim.SimServer
import com.engineerclient.p3sim.SimWorld
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2

// One dungeon room in the ADS world, to make routes (RouteRules) in: edit mode flies, test mode plays it (survival, ADS items). Settings: RoomEditorModule.
// Only ever active in that singleplayer world. A room, door or build change makes the world again.
object RoomEditor {
    @Volatile private var build: RoomBuild? = null
    // taken by the sim server when it starts: the one still running keeps its own till it stopped
    @Volatile private var next: RoomBuild? = null
    @Volatile var testing = false
        private set
    // where the test begins, null = the door
    private class Start(val step: DungeonWaypoint, val at: BlockPos, val yaw: Float)
    @Volatile private var start: Start? = null
    // route steps go to; null = waypoints every route shows
    @Volatile var route: String? = null
        set(v) { field = v; insert = null; moving = null }

    // steps go before the last [tail] ones of the route
    private class Insert(val pack: String, val room: String, val route: String, val tail: Int)
    @Volatile private var insert: Insert? = null
    // the edit now being made is a step put there
    private var inserted = false
    // the next middle click puts it there
    @Volatile var moving: DungeonWaypoint? = null

    // what the Dungeonbreaker breaks stays broken while creating, comes back in a test
    val permaBreak: Boolean get() = !testing
    // simulated in tests only
    val ping: Int get() = if (testing) RoomEditorModule.ping.value.toInt() else 0

    // flying through blocks. Client
    @Volatile private var clip = false
    val clipping: Boolean get() = clip && editing

    // NoClipSimMixin, each tick of a player: only ever yours, while creating in the editor's own world
    @JvmStatic fun clips(p: Player): Boolean = clip && p === mc.player && editing

    fun toggleClip() {
        if (!editing) return
        clip = !clip
        EngineerClient.msg(if (clip) "§7Flying through walls: §aon§7." else "§7Flying through walls: §coff§7.")
    }

    fun clientTick() {
        val p = mc.player ?: return
        // on foot you would fall through the floor
        if (clipping && !p.abilities.flying) { p.abilities.flying = true; p.onUpdateAbilities() }
    }

    // server thread: the room's blocks and where you were, kept over a test
    private var blocks: RoomTry<BlockState>? = null
    private class Place(val pos: Vec3, val yaw: Float, val pitch: Float)
    private var place: Place? = null
    // where the last try put you, null = not there yet
    @Volatile var spawned: Vec3? = null
        private set
    // of this test; one of an earlier try may still be waiting for its ping
    @Volatile var tries = 0
        internal set
    fun thisTry(run: () -> Unit): () -> Unit { val of = tries; return { if (of == tries) run() } }

    // pet and mask in this world: ADS keeps its own
    @Volatile var phoenix = false
    @Volatile var wornMask = 0

    val plan: RoomPlan? get() = build?.plan
    val active: Boolean get() = build != null
    // client: a world of our own for sure, whatever the server thread left behind
    val here: Boolean get() = active && P3Sim.localSim
    val editing: Boolean get() = here && !testing
    val trying: Boolean get() = here && testing

    // routes without a step yet, by pack and room: a pack only knows routes by their steps, so what was given to one meanwhile waits here
    private val allDrafts = HashMap<Pair<String, String>, LinkedHashMap<String, RouteDraft>>()
    private fun drafts(room: String) = allDrafts[DungeonWaypoints.editPackId to room]
    private fun draft(room: String, name: String) = allDrafts.getOrPut(DungeonWaypoints.editPackId to room) { LinkedHashMap() }.getOrPut(name) { RouteDraft() }
    internal fun draftsOf(room: String): Map<String, RouteDraft> = drafts(room)?.let { LinkedHashMap(it) }.orEmpty()
    internal fun restoreDrafts(room: String, to: Map<String, RouteDraft>) { allDrafts[DungeonWaypoints.editPackId to room] = LinkedHashMap(to) }

    fun routes(room: String): List<String> = (WaypointStore.editable(room)?.let(RouteRules::names).orEmpty() + drafts(room)?.keys.orEmpty()).distinct()

    fun newRoute(room: String, name: String) {
        if (name !in routes(room)) { draft(room, name); WaypointStore.roomEdited(room) }
        route = name
    }

    fun renameRoute(room: String, from: String, to: String) {
        val list = WaypointStore.editable(room) ?: return
        drafts(room)?.let { d -> d.remove(from)?.let { d[to] = it } }
        if (plan?.name == room && route == from) route = to
        RouteTimes.renamed(DungeonWaypoints.editPackId, room, from, to)
        RouteRules.rename(list, from, to)
        WaypointStore.roomEdited(room)
    }

    fun duplicateRoute(room: String, from: String, to: String) {
        val list = WaypointStore.editable(room) ?: return
        if (list.none { it.route == from }) draft(room, to) else RouteRules.duplicate(list, from, to)
        WaypointStore.roomEdited(room)
    }

    fun assigned(room: String, variant: String): String? =
        WaypointStore.editable(room)?.let { RouteRules.assigned(it, variant) } ?: drafts(room)?.entries?.firstOrNull { variant in it.value.variants }?.key

    fun assign(room: String, variant: String, name: String?) {
        val list = WaypointStore.editable(room) ?: return
        drafts(room)?.replaceAll { n, d -> d.copy(variants = if (n == name) d.variants + variant else d.variants - variant) }
        RouteRules.assign(list, variant, name)
        WaypointStore.roomEdited(room)
    }

    fun forgetDraft(room: String, name: String) { drafts(room)?.remove(name) }

    // to null = the pack is gone
    internal fun moveDrafts(from: String, to: String?) {
        for (key in allDrafts.keys.filter { it.first == from }) allDrafts.remove(key)?.let { if (to != null) allDrafts[to to key.second] = it }
    }

    // packs were read again: a route that has steps there holds its own doors
    internal fun onReload(hasSteps: (pack: String, room: String, route: String) -> Boolean) {
        insert = null
        moving = null
        for ((key, drafts) in allDrafts) drafts.keys.removeIf { hasSteps(key.first, key.second, it) }
        checkRoute()
    }

    // the route edited may be gone with an undo or a pack, or only have another name. was = the routes before
    internal fun checkRoute(was: List<String> = emptyList()) {
        val room = plan?.name ?: return
        val now = routes(room)
        if (tried != null && tried !in now) tried = null
        if (route != null && route !in now) route = (now - was.toSet()).singleOrNull()?.takeIf { now.size == was.size }?.also { RouteTimes.renamed(DungeonWaypoints.editPackId, room, route!!, it) }
    }

    // w as the next step of a route (null = no route), or where steps are being inserted
    fun addStep(room: String, list: MutableList<DungeonWaypoint>, w: DungeonWaypoint, name: String?, numbered: Boolean) {
        val at = insertPlace(room, list).takeIf { numbered && name == insert?.route }
        RouteRules.add(list, w, name, numbered, at)
        inserted = at != null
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
        if (list.none { it.route == name }) {
            val d = draft(room, name)
            drafts(room)!![name] = RouteDraft(d.variants + w.entries.orEmpty(), w.fallback == true)
        }
        return true
    }

    // the place in the order the next step takes, null = last
    fun insertPlace(room: String, list: List<DungeonWaypoint>): Int? =
        insert?.takeIf { it.pack == DungeonWaypoints.editPackId && it.room == room }?.let { RouteRules.placeBefore(list, it.route, it.tail) }

    // the steps placed from now on go after w; null = last again
    fun insertAfter(room: String, list: List<DungeonWaypoint>, w: DungeonWaypoint?) {
        val was = insert != null
        insert = null
        if (w == null) { if (was) EngineerClient.msg("§7New steps go last again."); return }
        val name = w.route
        val tail = RouteRules.stepsAfter(list, w)
        if (name == null || name != route || tail == null) return EngineerClient.msg("§cThat waypoint is no step of the route you are editing.")
        if (tail == 0) return EngineerClient.msg("§7That is the last step: new ones go after it already.")
        insert = Insert(DungeonWaypoints.editPackId, room, name, tail)
        EngineerClient.msg("§aInserting§7: new steps go after this one. §f${keyName(RoomEditorModule.insertKey)}§7 with no step in sight ends it.")
    }

    // WaypointStore, on every edit: the place steps are inserted at stays where it was
    internal fun onEdit(room: String, before: List<DungeonWaypoint>, after: List<DungeonWaypoint>, again: Boolean = false) {
        val added = inserted || again
        inserted = false
        val i = insert ?: return
        if (i.room != room || i.pack != DungeonWaypoints.editPackId) return
        val tail = RouteRules.stepsAfterEdit(before, after, i.route, i.tail, added)
        insert = if (tail == 0) null else Insert(i.pack, i.room, i.route, tail)
    }

    fun undo(room: String, redo: Boolean) {
        moving = null
        val what = WaypointStore.undo(room, redo)
        EngineerClient.msg(if (what == null) "§7Nothing to ${if (redo) "redo" else "undo"}." else "§7${if (redo) "Redone" else "Undone"}: §f$what§7.")
    }

    fun undoHere(redo: Boolean) { undo(DungeonUtils.currentRoom?.data?.name ?: return, redo) }
    fun insertHere() { WaypointEditor.insertAtTarget() }

    fun keyName(key: KeybindSetting): String = key.value.displayName.string

    // every waypoint without a route -> one route
    fun adopt(room: String, list: MutableList<DungeonWaypoint>, name: String) {
        RouteRules.adopt(list, name) { DungeonWaypoints.numbered(it.type, it.custom) }
        settleDraft(room, list, name)
    }

    fun open(name: String, variant: RoomVariant, route: String?) {
        val pack = SecretWaypoints.pack ?: return EngineerClient.msg("§7Room Editor: the rooms are still loading, try again in a moment.")
        if (P3Sim.inSim && !P3Sim.localSim) return EngineerClient.msg("§cRoom Editor: leave the ADS party first.")
        val built = try { RoomPlan.of(pack, name, variant, allDoors = true)?.let { RoomBuild(it, pack) } }
            catch (t: Throwable) { EngineerClient.logger.error("[ROOMEDITOR][BUILD_FAILED] room=$name variant=${variant.key}", t); null }
        if (built == null) return EngineerClient.msg("§cRoom Editor: $name can't be built.")
        this.route = route
        testing = false
        start = null
        clip = false
        if (!DungeonWaypoints.enabled) DungeonWaypoints.toggle()
        EngineerClient.logger.info("[ROOMEDITOR][OPEN] room=$name variant=${variant.key} edits=${built.plan.edits.size}")
        if (P3Sim.inSim) SimWorld.rebuild(built) else SimWorld.open(built)
    }

    // SimWorld, before it makes the world; null = ordinary ADS
    fun prepare(room: RoomBuild?) { next = room }
    val preparing: Boolean get() = next != null
    fun begin() { build = next; next = null; phoenix = false; wornMask = 0; blocks = null; place = null; RoomEditorMobs.preload() }
    // route stays: when a room is opened from another, it is the new one's already
    fun end() { insert = null; moving = null; build = null; testing = false; clip = false; start = null; blocks = null; place = null; spawned = null; RoomEditorMobs.forget() }

    @JvmStatic fun fill(chunk: ChunkAccess) { build?.fill(chunk) }

    // server thread from here
    fun join(p: ServerPlayer) {
        Fight.setup(p)
        toStart(p)
        mode(p)
        refreshMobs()
        Fight.later(20, "room editor welcome") {
            Sim.note("§f${plan?.name}§7. Middle click: place a waypoint, or open the one you look at. §f${RoomEditorModule.testKey.value.displayName.string}§7: test the route. §f${keyName(RoomEditorModule.undoKey)}§7: undo. Nether Star or /roomeditor: doors and routes.")
        }
    }

    private fun toStart(p: ServerPlayer) {
        val from = start.takeIf { testing } ?: return toDoor(p)
        Sim.tp(p, from.at.x + 0.5, standOn(from.at), from.at.z + 0.5, from.yaw, 0f)
    }

    // on the block, or the first place above it with room for you, crouched at least
    private fun standOn(at: BlockPos): Double {
        val level = SimServer.level ?: return at.y + 1.0
        for (up in 0..3) {
            val pos = at.above(up)
            val shape = level.getBlockState(pos).getCollisionShape(level, pos)
            val y = pos.y + if (shape.isEmpty) 0.0 else shape.max(Direction.Axis.Y)
            if (level.noCollision(AABB(at.x + 0.2, y + 0.01, at.z + 0.2, at.x + 0.8, y + 1.5, at.z + 0.8))) return y
        }
        return at.y + 1.0
    }

    private fun toDoor(p: ServerPlayer) { plan?.spawn?.let { Sim.tp(p, it.x, it.y, it.z, it.yaw, 0f) } }

    private fun mode(p: ServerPlayer) {
        p.abilities.mayfly = !testing
        p.abilities.flying = !testing
        p.abilities.flyingSpeed = if (testing) 0.05f else RoomEditorSpeed.fly(RoomEditorModule.flySpeed.value.toInt())
        p.onUpdateAbilities()
    }

    // server thread: an untouched room, your charges full, your place kept for after
    private fun startTry(p: ServerPlayer) {
        val room = build ?: return
        val level = SimServer.level ?: return
        val pack = SecretWaypoints.pack
        tries++
        if (blocks?.running != true) place = Place(p.position(), p.yRot, p.xRot)
        val tried = if (RoomEditorModule.testDoors.value || pack == null) room
            else RoomPlan.of(pack, room.plan.name, room.plan.variant, allDoors = false)?.let { RoomBuild(it, pack) } ?: room
        val t0 = System.nanoTime()
        val n = (blocks ?: RoomTry(room.blocks, Blocks.AIR.defaultBlockState()).also { blocks = it }).start(tried.blocks, now(level), put(level, tried))
        SimItems.roomTry(true)
        EngineerClient.logger.info("[ROOMEDITOR][TRY] room={} try={} blocksBack={} ms={}", room.plan.name, tries, n, (System.nanoTime() - t0) / 1_000_000)
    }

    private fun endTry(p: ServerPlayer) {
        val room = build ?: return
        val level = SimServer.level ?: return
        tries++
        val n = blocks?.end(now(level), put(level, room)) ?: 0
        SimItems.roomTry(false)
        place?.let { Sim.tp(p, it.pos.x, it.pos.y, it.pos.z, it.yaw, it.pitch) }
        place = null
        EngineerClient.logger.info("[ROOMEDITOR][CREATE] room={} blocksBack={}", room.plan.name, n)
    }

    private fun now(level: ServerLevel): RoomTry.Now<BlockState> {
        val at = BlockPos.MutableBlockPos()
        return RoomTry.Now { level.getBlockState(at.set(it)) }
    }

    private fun put(level: ServerLevel, room: RoomBuild) = RoomTry.Put<BlockState> { packed, state ->
        val at = BlockPos.of(packed)
        Arena.set(level, at, state)
        val head = room.skull(at) ?: return@Put
        val be = level.getBlockEntity(at) as? SkullBlockEntity ?: return@Put
        be.applyComponentsFromItemStack(head)
        be.setChanged()
        level.sendBlockUpdated(at, state, state, 3)
    }

    // Superboom on a crypt or a wall that can be blown up: those blocks, in the world. Server thread
    fun blast(at: BlockPos): List<BlockPos> {
        val room = plan?.instance ?: return emptyList()
        val groups = (room.design.superboomWalls + room.design.crypts).map { g -> g.map { c -> room.placement.toWorld(c.x, c.y, c.z).let { BlockPos(it.x, it.y, it.z) } } }
        return RoomBlast.group(groups, at)
    }

    fun tick() {
        val room = plan ?: return
        for (p in Sim.players()) if (p.y < room.instance.volume.y0 - 10) toStart(p)
    }

    fun refreshMobs() {
        val level = SimServer.level ?: return
        val room = plan ?: return
        if (testing && RoomEditorModule.mobs.value) RoomEditorMobs.spawn(level, room, 0) else RoomEditorMobs.clear()
    }

    // client
    fun toggleMobs() {
        RoomEditorModule.mobs.value = !RoomEditorModule.mobs.value
        SimServer.run("room mobs") { refreshMobs() }
    }

    fun setFlySpeed(percent: Int) {
        RoomEditorModule.flySpeed.value = percent.coerceIn(20, 400)
        SimServer.run("room fly speed") { SimServer.player?.takeIf { !testing }?.let { p -> p.abilities.flyingSpeed = RoomEditorSpeed.fly(RoomEditorModule.flySpeed.value.toInt()); p.onUpdateAbilities() } }
    }

    // null = the door
    val startStep: DungeonWaypoint? get() = start?.step

    fun toggleTest() {
        if (!here) return
        if (!testing) return test(null)
        RouteTimer.stop()
        testing = false
        // steps done in the test show again
        WaypointStore.clearClicks()
        changeMode(false)
        EngineerClient.msg("§6Create§7: you are back where you were, middle click places waypoints.")
    }

    private fun changeMode(move: Boolean) = SimServer.run("room editor mode") {
        val p = SimServer.player ?: return@run
        Sim.asPlayer(p) {
            val kit = move != (blocks?.running == true)
            if (move) startTry(p) else endTry(p)
            if (kit) SimItems.giveHotbar(p, start = true)
            Fight.applySpeed(p)
        }
        mode(p)
        refreshMobs()
        if (move) { toStart(p); spawned = p.position() }
    }

    private fun test(from: Start?) {
        start = from
        if (!testing) tried = from?.step?.route ?: route ?: runRoute()
        testing = true
        moving = null
        RouteTimer.arm()
        spawned = null
        WaypointStore.clearClicks()
        StepWatch.quiet()
        val room = plan?.name
        if (from != null && room != null) {
            WaypointStore.editable(room)?.let { NextStep.startAt(room, it, from.step) }
            WaypointStore.changed()
        }
        changeMode(true)
        EngineerClient.msg("§aTest§7: from ${if (from == null) "the door" else "§f${WaypointRules.typeName(from.step)}§7"}, the room as in a run.")
    }

    // flies you to the route's next or last step; the one you last went to counts from
    private var stop: DungeonWaypoint? = null
    fun goToStep(forward: Boolean) {
        if (!editing || mc.gui.screen() != null) return
        val room = DungeonUtils.currentRoom ?: return
        val steps = RouteRules.steps(WaypointStore.editable(room) ?: return, route ?: return EngineerClient.msg("§7Pick a route first."))
        val to = RouteRules.beside(steps, stop, forward) ?: return EngineerClient.msg("§7This route has no step yet.")
        stop = to
        val at = room.getRealCoords(to.blockPos)
        SimServer.run("room editor step") { SimServer.player?.let { Sim.tp(it, at.x + 0.5, standOn(at), at.z + 0.5) } }
        EngineerClient.msg("§7Step §b${to.order}§7: §f${WaypointRules.typeName(to)}")
    }

    // while creating: the route edited. In a test: the one tried, whatever is edited
    private var tried: String? = null
    val shownRoute: String? get() = if (testing) tried else route

    // what a run shows from this door
    fun runRoute(): String? {
        val room = plan ?: return null
        return assigned(room.name, room.variant.key) ?: assigned(room.name, room.variant.door.key) ?: RouteRules.pick(WaypointStore.editable(room.name).orEmpty(), room.variant.key)
    }

    // in a test or to start one; the route edited stays
    fun tryRoute(name: String) {
        if (!here) return
        if (!testing) route = name
        tried = name
        test(null)
    }

    fun nextRoute() {
        if (!here || mc.gui.screen() != null) return
        val room = plan?.name ?: return
        val names = routes(room)
        val to = RouteRules.after(names, shownRoute) ?: return EngineerClient.msg("§7$room has no other route.")
        moving = null
        if (testing) return tryRoute(to)
        route = to
        EngineerClient.msg("§7Editing route §f$to §8(${names.indexOf(to) + 1}/${names.size})")
    }

    // a step noted in a test: takes you there, to change it
    fun goToMark(m: RoomMark) {
        if (!here) return
        if (testing) toggleTest()
        m.route?.takeIf { it in routes(m.room) }?.let { route = it }
        val room = DungeonUtils.currentRoom ?: return
        val at = room.getRealCoords(m.pos ?: return)
        SimServer.run("room editor mark") { SimServer.player?.let { Sim.tp(it, at.x + 0.5, standOn(at), at.z + 0.5) } }
    }

    // from the last place you stand on at or before that step of the route
    fun testFrom(w: DungeonWaypoint) {
        if (!here) return
        val room = DungeonUtils.currentRoom ?: return
        val list = WaypointStore.editable(room) ?: return
        if (w.route == null || w.route != shownRoute || w.order == null) return EngineerClient.msg("§cThat waypoint is no step of the route you are editing.")
        val stand = RouteRules.standBefore(list, w) ?: return test(null)
        val at = room.getRealCoords(stand.blockPos)
        val to = RouteRules.steps(list, w.route).let { it.getOrNull(it.indexOf(stand) + 1) }?.let { room.getRealCoords(it.blockPos) }
        val yaw = if (to == null || to.x == at.x && to.z == at.z) plan?.spawn?.yaw ?: 0f else Math.toDegrees(atan2(-(to.x - at.x).toDouble(), (to.z - at.z).toDouble())).toFloat()
        test(Start(stand, at, yaw))
    }

    // in a test: again from where it began. Else the step looked at, or the last one tried from
    fun testFromHere() {
        if (!here) return
        val room = DungeonUtils.currentRoom ?: return
        val list = WaypointStore.editable(room) ?: return
        // its route may have another name by now
        val last = start?.step?.let { s -> list.firstOrNull { it.order != null && it.route == shownRoute && it.type == s.type && it.blockPos == s.blockPos } }
        if (testing) return test(start?.let { s -> last?.let { Start(it, s.at, s.yaw) } })
        val w = WaypointEditor.stepAtTarget(room, list) ?: last
        if (w == null) EngineerClient.msg("§7Look at a step of the route to try it from there.") else testFrom(w)
    }

    fun restoreBlocks() {
        SimServer.run("room blocks back") { SimItems.allBack() }
        EngineerClient.msg("§7Dungeonbreaker: every broken block is back.")
    }

    fun openScreen() { mc.execute { mc.gui.setScreen(plan?.takeIf { here }?.let { RoomScreen(it.name, null) } ?: RoomListScreen(null)) } }

    fun openScreen(asked: String) {
        val rooms = SecretWaypoints.pack?.designs.orEmpty()
        val found = rooms.firstOrNull { it.name.equals(asked, true) } ?: rooms.firstOrNull { it.name.contains(asked, true) }
        mc.execute { mc.gui.setScreen(if (found == null) RoomListScreen(null) else RoomScreen(found.name, null)) }
    }
}
