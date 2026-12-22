package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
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

    // the steps of every route but this one
    fun others(list: List<DungeonWaypoint>, route: String?): List<DungeonWaypoint> = list.filter { it.route != null && it.route != route }

    // the route after this one, round the end; null = there is no other
    fun after(names: List<String>, route: String?): String? = names.getOrNull((names.indexOf(route) + 1) % names.size.coerceAtLeast(1))?.takeIf { it != route }

    // route null = back to the fallback route
    fun assign(list: MutableList<DungeonWaypoint>, variant: String, route: String?) = list.replaceAll { w ->
        if (w.route == null) return@replaceAll w
        val rest = w.entries.orEmpty() - variant
        w.copy(entries = (if (w.route == route) rest + variant else rest).ifEmpty { null })
    }

    fun setFallback(list: MutableList<DungeonWaypoint>, route: String) =
        list.replaceAll { w -> if (w.route == null) w else w.copy(fallback = if (w.route == route) true else null) }

    // w as the route's next step, or its at-th; not numbered (order null) = shown with the route, but no step of it
    fun add(list: MutableList<DungeonWaypoint>, w: DungeonWaypoint, route: String?, numbered: Boolean = WaypointRules.numbered(w.type), at: Int? = null) {
        if (route == null) { list += w; return }
        val same = list.filter { it.route == route }
        list += w.copy(route = route, order = if (numbered) next(same) else null, entries = same.firstOrNull()?.entries, fallback = same.firstOrNull()?.fallback)
        if (!numbered || at == null) return
        val steps = steps(list, route).toMutableList()
        steps.add((at - 1).coerceIn(0, steps.size - 1), steps.removeAt(steps.lastIndex))
        renumber(list, steps)
    }

    // its doors and default go with it
    fun rename(list: MutableList<DungeonWaypoint>, from: String, to: String) = list.replaceAll { if (it.route == from) it.copy(route = to) else it }

    // same steps, no doors: those stay with the first one
    fun duplicate(list: MutableList<DungeonWaypoint>, from: String, to: String) {
        list += list.filter { it.route == from }.map { it.copy(route = to, entries = null, fallback = null, isClicked = false) }
    }

    fun freeName(taken: Collection<String>, name: String): String = generateSequence(2) { it + 1 }.map { "$name $it" }.first { it !in taken }

    // a secret taken while another route of the list was shown is taken on this one too
    fun carryTaken(list: List<DungeonWaypoint>, to: String) {
        val shown = list.filter { shows(it, to) }
        for (w in shown) if (w.isSecret && !w.isClicked && list.any { !shows(it, to) && it.isSecret && it.isClicked && it.blockPos == w.blockPos }) {
            w.isClicked = true
            for (l in WaypointRules.linked(shown, w)) l.isClicked = true
        }
    }

    // the server refused it: the other routes that took it over have it again
    fun giveBack(list: List<DungeonWaypoint>, hit: DungeonWaypoint) {
        for (w in list) if (w !== hit && w.route != hit.route && w.isSecret && w.isClicked && w.blockPos == hit.blockPos) {
            w.isClicked = false
            for (l in WaypointRules.linked(list.filter { it.route == w.route }, w)) l.isClicked = false
        }
    }

    // the last place at or before w you stand on for sure, null = none
    fun standBefore(list: List<DungeonWaypoint>, w: DungeonWaypoint): DungeonWaypoint? {
        val steps = steps(list, w.route ?: return null)
        return steps.take(steps.indexOfFirst { it === w } + 1).lastOrNull { it.type?.warps == true || it.type == WaypointType.WALK || it.type == WaypointType.NORMAL }
    }

    // Where steps are inserted is kept as how many come after it: steps added there leave that as it is. null = w is no step
    fun stepsAfter(list: List<DungeonWaypoint>, w: DungeonWaypoint): Int? {
        val steps = steps(list, w.route ?: return null)
        val i = steps.indexOfFirst { it === w }
        return if (i < 0) null else steps.size - 1 - i
    }

    // the same place after an edit: only steps added or removed behind it count. inserted = one added right there was put in, not brought back
    fun stepsAfterEdit(before: List<DungeonWaypoint>, after: List<DungeonWaypoint>, route: String, tail: Int, inserted: Boolean): Int {
        val a = steps(before, route); val b = steps(after, route)
        val place = a.size - tail
        val changed = a.indices.firstOrNull { it >= b.size || a[it].blockPos != b[it].blockPos } ?: a.size
        return (if (changed > place || changed == place && !(inserted && b.size > a.size)) tail + b.size - a.size else tail).coerceIn(0, b.size)
    }

    fun placeBefore(list: List<DungeonWaypoint>, route: String, tail: Int): Int = (steps(list, route).size - tail + 1).coerceAtLeast(1)

    // every waypoint without a route -> one route, in list order
    fun adopt(list: MutableList<DungeonWaypoint>, route: String, numbered: (DungeonWaypoint) -> Boolean = { WaypointRules.numbered(it.type) }) {
        val old = list.filter { it.route == null }
        list.removeAll { it.route == null }
        for (w in old) add(list, w, route, numbered(w))
    }

    fun remove(list: MutableList<DungeonWaypoint>, w: DungeonWaypoint): Boolean {
        val i = list.indexOfFirst { it === w }
        if (i < 0) return false
        list.removeAt(i)
        renumber(list, steps(list, w.route ?: return true))
        return true
    }

    private fun next(steps: List<DungeonWaypoint>) = (steps.maxOfOrNull { it.order ?: 0 } ?: 0) + 1

    fun steps(list: List<DungeonWaypoint>, route: String) = list.filter { it.route == route && it.order != null }.sortedBy { it.order }

    // the step after or before one, round the end; it may be a copy of what it was
    fun beside(steps: List<DungeonWaypoint>, from: DungeonWaypoint?, forward: Boolean): DungeonWaypoint? {
        if (steps.isEmpty()) return null
        val i = steps.indexOfFirst { it === from }.let { i -> if (i >= 0 || from == null) i else steps.indexOfFirst { it.blockPos == from.blockPos && it.type == from.type } }
        return steps[(if (i >= 0) i + (if (forward) 1 else -1) else if (forward) 0 else -1).mod(steps.size)]
    }

    private fun renumber(list: MutableList<DungeonWaypoint>, steps: List<DungeonWaypoint>) {
        // by identity: an imported pack may hold two equal steps
        val order = IdentityHashMap<DungeonWaypoint, Int>()
        for (step in steps) order[step] = order.size + 1
        list.replaceAll { w -> order[w]?.let { if (it == w.order) w else w.copy(order = it) } ?: w }
    }

    // on: at that order, null = last
    fun setNumbered(list: MutableList<DungeonWaypoint>, w: DungeonWaypoint, on: Boolean, at: Int? = null): Boolean {
        val i = list.indexOfFirst { it === w }
        val route = w.route
        if (i < 0 || route == null || on == (w.order != null)) return false
        if (!on) list[i] = w.copy(order = null)
        val steps = steps(list, route).toMutableList()
        if (on) steps.add(if (at == null) steps.size else (at - 1).coerceIn(0, steps.size), w)
        renumber(list, steps)
        return true
    }

    // swaps w with the step before (-1) or after (+1) it
    fun move(list: MutableList<DungeonWaypoint>, w: DungeonWaypoint, by: Int): Boolean {
        val steps = steps(list, w.route ?: return false).toMutableList()
        val i = steps.indexOfFirst { it === w }
        if (i < 0 || i + by !in steps.indices) return false
        steps[i] = steps[i + by]
        steps[i + by] = w
        renumber(list, steps)
        return true
    }
}
