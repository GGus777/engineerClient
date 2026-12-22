package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import java.util.IdentityHashMap

// Routes of one room's waypoints. No room record in a pack: each waypoint of a route carries the route's own data (entries, fallback), so export and
// sharing keep it and packs without routes stay as they were. Waypoints without a route always show. Pure.
object RouteRules {
    fun names(list: List<DungeonWaypoint>): List<String> = list.mapNotNull { it.route }.distinct()

    fun assigned(list: List<DungeonWaypoint>, variant: String): String? = list.firstOrNull { it.route != null && it.entries?.contains(variant) == true }?.route

    fun fallback(list: List<DungeonWaypoint>): String? = list.firstOrNull { it.route != null && it.fallback == true }?.route ?: names(list).firstOrNull()

    // variant null = not known how I came in. A build without its own route takes its door's; a door whose build isn't known, any build's
    fun pick(list: List<DungeonWaypoint>, variant: String?): String? {
        if (variant == null) return fallback(list)
        return assigned(list, variant) ?: assigned(list, variant.substringBefore('@'))
            ?: list.firstOrNull { w -> w.route != null && '@' !in variant && w.entries?.any { it.substringBefore('@') == variant } == true }?.route
            ?: fallback(list)
    }

    fun shows(w: DungeonWaypoint, route: String?): Boolean = w.route == null || w.route == route

    // route null = back to the fallback route
    fun assign(list: MutableList<DungeonWaypoint>, variant: String, route: String?) = list.replaceAll { w ->
        if (w.route == null) return@replaceAll w
        val rest = w.entries.orEmpty() - variant
        w.copy(entries = (if (w.route == route) rest + variant else rest).ifEmpty { null })
    }

    fun setFallback(list: MutableList<DungeonWaypoint>, route: String) =
        list.replaceAll { w -> if (w.route == null) w else w.copy(fallback = if (w.route == route) true else null) }

    // w as the route's next step
    fun add(list: MutableList<DungeonWaypoint>, w: DungeonWaypoint, route: String?) {
        if (route == null) { list += w; return }
        val same = list.filter { it.route == route }
        list += w.copy(route = route, order = (same.maxOfOrNull { it.order ?: 0 } ?: 0) + 1, entries = same.firstOrNull()?.entries, fallback = same.firstOrNull()?.fallback)
    }

    // every waypoint without a route -> one route, in list order
    fun adopt(list: MutableList<DungeonWaypoint>, route: String) {
        val old = list.filter { it.route == null }
        list.removeAll { it.route == null }
        for (w in old) add(list, w, route)
    }

    fun remove(list: MutableList<DungeonWaypoint>, w: DungeonWaypoint): Boolean {
        val i = list.indexOfFirst { it === w }
        if (i < 0) return false
        list.removeAt(i)
        val route = w.route ?: return true
        // by identity: an imported pack may hold two equal steps
        val order = IdentityHashMap<DungeonWaypoint, Int>()
        for (step in list.filter { it.route == route }.sortedBy { it.order ?: Int.MAX_VALUE }) order[step] = order.size + 1
        list.replaceAll { if (it.route == route) it.copy(order = order[it]) else it }
        return true
    }

    // swaps w with the step before (-1) or after (+1) it
    fun move(list: MutableList<DungeonWaypoint>, w: DungeonWaypoint, by: Int): Boolean {
        val route = w.route ?: return false
        val steps = list.filter { it.route == route }.sortedBy { it.order ?: Int.MAX_VALUE }
        val other = steps.getOrNull(steps.indexOfFirst { it === w } + by) ?: return false
        val a = w.order
        val b = other.order
        list.replaceAll { if (it === w) it.copy(order = b) else if (it === other) it.copy(order = a) else it }
        return true
    }
}
