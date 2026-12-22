package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import java.util.Collections
import java.util.IdentityHashMap

// How far along the shown route you are, for each room and pack. Kept apart from isClicked and never saved. Client thread.
object NextStep {
    enum class Look { FADED, PLAIN, NEXT }

    // passes = you were there: the steps before it are behind you
    class Hit(val w: DungeonWaypoint, val passes: Boolean = true) {
        val at = System.nanoTime()
        // the server refused it after all
        var refused = false
    }

    // by room: steps really done. What only went away with a secret isn't here: it says nothing about where you are
    private val hits = HashMap<String, ArrayList<Hit>>()
    private val ways = HashMap<Pair<String, String>, RouteProgress>()

    fun reached(room: String, w: DungeonWaypoint, passes: Boolean = true) { hits.getOrPut(room) { ArrayList() } += Hit(w, passes) }

    fun refused(room: String, w: DungeonWaypoint) { hits[room]?.lastOrNull { it.w === w }?.refused = true }

    fun way(room: String, pack: String, route: String?): RouteProgress {
        val old = ways[room to pack]
        if (old != null && old.route == route) return old
        val hits = hits.getOrPut(room) { ArrayList() }
        // another route starts over
        return RouteProgress(route, hits, if (old == null) 0 else hits.size).also { ways[room to pack] = it }
    }

    // chosen by hand: what you did on the route before counts for the steps both have
    fun follow(room: String, pack: String, route: String) { ways[room to pack] = RouteProgress(route, hits.getOrPut(room) { ArrayList() }) }

    // a try that starts at a step: what comes before it is done
    fun startAt(room: String, list: List<DungeonWaypoint>, start: DungeonWaypoint) {
        var last: DungeonWaypoint? = null
        for (w in RouteRules.steps(list, start.route ?: return)) {
            if (w.isSecret || w.type?.warps == true) {
                w.isClicked = true
                if (w.isSecret) for (l in WaypointRules.linked(list.filter { RouteRules.shows(it, start.route) }, w)) l.isClicked = true
            }
            // a walk point is no step of its own
            if (w.type != WaypointType.WALK) last = w
            if (w === start) break
        }
        reached(room, last ?: return)
    }

    fun clear() { hits.clear(); ways.clear() }

    fun clear(room: String) { hits.remove(room); ways.keys.removeIf { it.first == room } }

    fun steps(list: List<DungeonWaypoint>): List<DungeonWaypoint> = WaypointRules.paths(list).firstOrNull().orEmpty().filter { it.type != WaypointType.WALK }

    // of the route's steps and walk points; anything else has none. all = what every pack shows
    fun looks(list: List<DungeonWaypoint>, next: DungeonWaypoint?, all: List<DungeonWaypoint>): IdentityHashMap<DungeonWaypoint, Look> {
        val kept = IdentityHashMap<DungeonWaypoint, Boolean>()
        for (secret in all) if (secret.isSecret && !secret.isClicked) {
            kept[secret] = true
            for (w in WaypointRules.linked(all, secret)) kept[w] = true
        }
        val out = IdentityHashMap<DungeonWaypoint, Look>()
        for (path in WaypointRules.paths(list)) for ((i, w) in path.withIndex()) {
            out[w] = when {
                w === next -> Look.NEXT
                w in kept || w.type == WaypointType.WALK && WaypointRules.leadsTo(path, i) === next -> Look.PLAIN
                else -> Look.FADED
            }
        }
        return out
    }
}

// One pack's route in one room. list = what the pack shows there. The hits before [seen] were made on another route.
class RouteProgress(val route: String?, private val hits: List<NextStep.Hit>, private var read: Int = 0) {
    private val from = read
    // steps you went close to
    val seen: MutableSet<DungeonWaypoint> = Collections.newSetFromMap(IdentityHashMap())
    // by hand: counted as passed, and gone back to
    private val passed = Collections.newSetFromMap(IdentityHashMap<DungeonWaypoint, Boolean>())
    private val back = Collections.newSetFromMap(IdentityHashMap<DungeonWaypoint, Boolean>())

    fun next(list: List<DungeonWaypoint>): DungeonWaypoint? {
        val steps = NextStep.steps(list)
        sync(list, steps)
        val last = last(steps)
        val undone = steps.filterIndexed { i, w -> !isDone(steps, w, i < last) }
        // a secret left behind, or whose pickup never showed, holds nothing up: it comes again after the last step
        return undone.firstOrNull { it in back } ?: undone.firstOrNull { w -> steps.indexOfFirst { it === w } > last } ?: undone.firstOrNull()
    }

    fun undone(list: List<DungeonWaypoint>): List<DungeonWaypoint> {
        val steps = NextStep.steps(list)
        sync(list, steps)
        val last = last(steps)
        return steps.filterIndexed { i, w -> !isDone(steps, w, i < last) }
    }

    // when each step was done (nanoTime), 0 = not: passed over isn't done. One that went with a secret, when the secret was taken
    fun doneAt(list: List<DungeonWaypoint>): LongArray {
        val steps = NextStep.steps(list)
        sync(list, steps)
        val out = LongArray(steps.size) { i -> (from until hits.size).firstOrNull { !hits[it].refused && same(steps, steps[i], hits[it].w) }?.let { hits[it].at } ?: 0L }
        for ((i, w) in steps.withIndex()) if (out[i] == 0L && w.isClicked && w.link != null) {
            out[i] = (from until hits.size).firstOrNull { !hits[it].refused && hits[it].w.isSecret && hits[it].w.blockPos == w.link }?.let { hits[it].at } ?: 0L
        }
        return out
    }

    private fun last(steps: List<DungeonWaypoint>) = steps.indexOfLast { w -> (from until hits.size).any { hits[it].passes && !hits[it].refused && same(steps, w, hits[it].w) } }

    // hidden as clicked, unless you went back to it
    fun gone(w: DungeonWaypoint): Boolean = w.isClicked && w !in back

    fun forward(list: List<DungeonWaypoint>): Boolean {
        val step = next(list) ?: return false
        back.remove(step)
        passed.add(step)
        return true
    }

    // a taken secret is no place to go back to
    fun back(list: List<DungeonWaypoint>): Boolean {
        val next = next(list)
        val steps = NextStep.steps(list)
        val step = steps.takeWhile { it !== next }.lastOrNull { !(it.isSecret && (it.isClicked || isHit(steps, it))) } ?: return false
        passed.remove(step)
        back.add(step)
        return true
    }

    private fun isDone(steps: List<DungeonWaypoint>, w: DungeonWaypoint, before: Boolean) = when (w) {
        in passed -> true
        in back -> false
        else -> w.isClicked || isHit(steps, w) || before && !w.isSecret
    }

    private fun isHit(steps: List<DungeonWaypoint>, w: DungeonWaypoint) = (from until hits.size).any { !hits[it].refused && same(steps, w, hits[it].w) }

    // only one waypoint is marked where several packs have the same one
    private fun same(steps: List<DungeonWaypoint>, w: DungeonWaypoint, hit: DungeonWaypoint) =
        w === hit || w.type == hit.type && w.blockPos == hit.blockPos && steps.none { it === hit } && steps.first { it.type == hit.type && it.blockPos == hit.blockPos } === w

    // a step reached since then ends the going back, up to it
    private fun sync(list: List<DungeonWaypoint>, steps: List<DungeonWaypoint>) {
        while (read < hits.size) {
            val done = hits[read++]
            val hit = done.w
            if (back.isEmpty() || done.refused) continue
            val at = steps.indexOfFirst { same(steps, it, hit) }
            for (i in (if (done.passes) 0 else at.coerceAtLeast(0))..at) back.remove(steps[i])
            for (w in WaypointRules.linked(list, hit)) back.remove(w)
        }
    }
}
