package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.AdmMod
import com.adm.AdmMod.mc
import com.adm.config.WaypointPackFileUtils
import com.adm.config.settlePackSelection
import com.adm.features.ModuleManager
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.utils.modMessage
import com.engineerclient.EngineerClient
import com.engineerclient.roomeditor.RoomEditor
import com.engineerclient.roomeditor.RoomHistory
import com.engineerclient.roomeditor.RoomState
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

internal typealias PackRooms = MutableMap<String, MutableList<DungeonWaypoint>>

// merged room lists hold pack objects themselves; click state lives on them until next load/clearClicks
internal object WaypointStore {
    @Volatile private var packs: MutableMap<String, PackRooms> = LinkedHashMap()
    @Volatile private var merged: HashMap<String, ArrayList<DungeonWaypoint>> = HashMap()
    private val version = AtomicInteger()
    // room edits made; a load that read the files before one of them starts over
    private val edits = AtomicInteger()
    // packs and selection change on the client thread only
    private val client by lazy { mc.asCoroutineDispatcher() }
    // by pack and room, from the first look at a room till packs are read again. Client thread
    private val histories = HashMap<Pair<String, String>, RoomHistory<RoomState>>()
    @Volatile private var loadedStamp: List<Long>? = null

    val revision: Int get() = version.get()
    val loaded: Boolean get() = loadedStamp != null

    fun changed() { version.incrementAndGet() }

    // selected packs that have the room
    fun lists(room: String): List<Pair<String, List<DungeonWaypoint>>> = DungeonWaypoints.selectedPackIds.mapNotNull { id -> packs[id]?.get(room)?.let { id to it } }

    fun editable(room: DungeonRoom): MutableList<DungeonWaypoint>? {
        return editable(room.data?.name ?: return null)
    }

    // null until the edit pack is read: a save before that would replace the file with this one room
    fun editable(name: String): MutableList<DungeonWaypoint>? = if (!loaded) null else packs[DungeonWaypoints.editPackId]?.getOrPut(name) { ArrayList() }?.also { history(name, it) }

    private fun state(room: String, list: List<DungeonWaypoint>) = RoomState(ArrayList(list), RoomEditor.draftsOf(room))
    private fun history(room: String, list: List<DungeonWaypoint>) = histories.getOrPut(DungeonWaypoints.editPackId to room) { RoomHistory(state(room, list)) }

    // what was undone or done again; null = nothing to
    fun undo(room: String, redo: Boolean): String? {
        val list = editable(room) ?: return null
        val history = history(room, list)
        val before = history.now
        val to = (if (redo) history.redo() else history.undo()) ?: return null
        val routes = RoomEditor.routes(room)
        // the same list: pages hold on to it
        list.clear()
        list.addAll(to.waypoints)
        RoomEditor.restoreDrafts(room, to.drafts)
        RoomEditor.onEdit(room, before.waypoints, to.waypoints, again = redo)
        RoomEditor.checkRoute(routes)
        roomEdited(room)
        return if (redo) before.editTo(to) else to.editTo(before)
    }

    fun waypointCount(packId: String): Int = packs[packId]?.values?.sumOf { it.size } ?: -1

    fun roomEdited(room: DungeonRoom) { roomEdited(room.data?.name ?: return) }

    fun roomEdited(name: String) = roomsEdited(listOf(name))

    // one save for all of them
    fun roomsEdited(names: Collection<String>) {
        val packId = DungeonWaypoints.editPackId
        // not read (pack just switched): saving would replace the file with nothing
        if (!loaded || packs[packId] == null) { EngineerClient.logger.warn("[WAYPOINTS][SAVE_SKIPPED] pack=$packId rooms=$names loaded=$loaded"); return }
        edits.incrementAndGet()
        for (name in names) merge(packId, name)
        changed()
        val selected = DungeonWaypoints.selectedPackIds.toList()
        WaypointPackFileUtils.saveLater(packId, editPackCopy()) { loadedStamp = WaypointPackFileUtils.stamp(selected) }
    }

    private fun merge(packId: String, name: String) {
        val list = ArrayList<DungeonWaypoint>()
        for (id in DungeonWaypoints.selectedPackIds) packs[id]?.get(name)?.let { list.addAll(it) }
        for (waypoint in list) waypoint.isClicked = false
        NextStep.clear(name)
        if (list.isEmpty()) merged.remove(name) else merged[name] = list
        packs[packId]?.get(name)?.let { own ->
            val history = history(name, own)
            val before = history.now
            if (history.edited(state(name, own))) RoomEditor.onEdit(name, before.waypoints, own)
        }
    }

    fun editPackCopy(): PackRooms {
        val copy: PackRooms = LinkedHashMap()
        packs[DungeonWaypoints.editPackId]?.forEach { (room, list) -> copy[room] = ArrayList(list) }
        return copy
    }

    fun clearClicks() {
        for (list in merged.values) for (waypoint in list) waypoint.isClicked = false
        NextStep.clear()
        changed()
    }

    fun reloadIfChanged() {
        AdmMod.scope.launch {
            val stamp = withContext(WaypointPackFileUtils.io) { WaypointPackFileUtils.stamp(DungeonWaypoints.selectedPackIds) }
            if (stamp != loadedStamp) load()
        }
    }

    suspend fun load() {
        while (!loadOnce()) Unit
    }

    // false = a room was edited meanwhile (its save is queued before the next read)
    private suspend fun loadOnce(): Boolean {
        val selected = settle()
        val before = edits.get()
        val (loaded, stamp) = withContext(WaypointPackFileUtils.io) {
            LinkedHashMap<String, PackRooms>().also { for (id in selected) it[id] = WaypointPackFileUtils.read(id) } to
                WaypointPackFileUtils.stamp(selected)
        }
        val rooms = HashMap<String, ArrayList<DungeonWaypoint>>()
        for (id in selected) loaded[id]?.forEach { (room, list) ->
            if (list.isNotEmpty()) rooms.getOrPut(room) { ArrayList() }.addAll(list)
        }
        return withContext(client) {
            if (edits.get() != before) return@withContext false
            packs = loaded
            merged = rooms
            histories.clear()
            NextStep.clear()
            loadedStamp = stamp
            RoomEditor.onReload { pack, room, route -> loaded[pack]?.get(room)?.any { it.route == route } == true }
            changed()
            true
        }
    }

    suspend fun createPack(name: String): Boolean {
        if (!WaypointPackFileUtils.create(name)) return false
        settle(DungeonWaypoints.selectedPackIds + name, name)
        load()
        return true
    }

    suspend fun importPack(name: String, waypoints: PackRooms): Boolean {
        if (!WaypointPackFileUtils.create(name)) return false
        withContext(WaypointPackFileUtils.io) { WaypointPackFileUtils.write(name, waypoints) }
        settle(DungeonWaypoints.selectedPackIds + name, name)
        load()
        return true
    }

    suspend fun deletePack(name: String): Boolean {
        if (withContext(WaypointPackFileUtils.io) { WaypointPackFileUtils.packNames().size } <= 1) {
            modMessage("§cCannot delete the only pack!")
            return false
        }
        if (!WaypointPackFileUtils.delete(name)) return false
        withContext(client) { RoomEditor.moveDrafts(name, null) }
        settle(DungeonWaypoints.selectedPackIds.filter { it != name }, DungeonWaypoints.editPackId.takeIf { it != name } ?: "")
        load()
        return true
    }

    suspend fun renamePack(from: String, to: String): Boolean {
        if (!WaypointPackFileUtils.rename(from, to)) return false
        withContext(client) { RoomEditor.moveDrafts(from, to) }
        val edit = DungeonWaypoints.editPackId
        settle(DungeonWaypoints.selectedPackIds.map { if (it == from) to else it }, if (edit == from) to else edit)
        load()
        return true
    }

    suspend fun selectPacks(selected: List<String>, edit: String) {
        settle(selected, edit, persist = true)
        load()
    }

    private suspend fun settle(
        selected: List<String> = DungeonWaypoints.selectedPackIds,
        edit: String = DungeonWaypoints.editPackId,
        persist: Boolean = false,
    ): List<String> {
        val available = withContext(WaypointPackFileUtils.io) { WaypointPackFileUtils.packNames() }
        val result = settlePackSelection(
            selected.ifEmpty { DungeonWaypoints.selectedPackIds },
            edit.ifBlank { DungeonWaypoints.editPackId },
            available,
        )
        val changed = result.selected != DungeonWaypoints.selectedPackIds || result.edit != DungeonWaypoints.editPackId
        if (changed) withContext(client) {
            DungeonWaypoints.selectedPackIds = result.selected.toMutableList()
            DungeonWaypoints.editPackId = result.edit
        }
        if (changed || persist) ModuleManager.saveConfigurations()
        return result.selected
    }
}
