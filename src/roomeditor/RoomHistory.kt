package com.engineerclient.roomeditor

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules

// a route without a step yet: what it was given meanwhile
data class RouteDraft(val variants: Set<String> = emptySet(), val fallback: Boolean = false)

data class RoomState(val waypoints: List<DungeonWaypoint>, val drafts: Map<String, RouteDraft>) {
    // what one edit did, in a few words
    fun editTo(after: RoomState): String = when {
        waypoints != after.waypoints -> WaypointRules.edit(waypoints, after.waypoints)
        drafts.keys != after.drafts.keys && drafts.size == after.drafts.size -> "the name of a route"
        drafts.keys != after.drafts.keys -> if (after.drafts.size > drafts.size) "a route added" else "a route removed"
        else -> "the doors of a route"
    }
}

// Undo and redo of one room, a state per edit. Pure.
class RoomHistory<T>(now: T, private val depth: Int = 100) {
    var now: T = now
        private set
    private val before = ArrayDeque<T>()
    private val after = ArrayDeque<T>()

    // false = nothing changed
    fun edited(to: T): Boolean {
        if (to == now) return false
        before += now
        if (before.size > depth) before.removeFirst()
        after.clear()
        now = to
        return true
    }

    fun undo(): T? = go(before, after)
    fun redo(): T? = go(after, before)

    private fun go(from: ArrayDeque<T>, into: ArrayDeque<T>): T? {
        val to = from.removeLastOrNull() ?: return null
        into += now
        now = to
        return to
    }
}
