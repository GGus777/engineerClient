package com.adm.features.impl.dungeon.dungeonwaypoints

import com.adm.clickgui.settings.impl.label
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import net.minecraft.core.BlockPos
import java.util.IdentityHashMap

// What a waypoint's type, link and place in its route mean on screen. A list is one pack's; links go by position, over all packs. Pure.
object WaypointRules {
    fun numbered(type: WaypointType?) = type != WaypointType.PRINCE

    fun typeName(w: DungeonWaypoint): String = w.custom ?: w.secretKind?.takeIf { w.isSecret }?.let { "${it.label} Secret" } ?: w.type?.label ?: "None"

    // number = as numbers() gives it. Old types without a text stay unlabelled
    fun label(w: DungeonWaypoint, number: Int?): String? {
        val text = if (w.hideText == true) null else w.title ?: when (w.type) {
            WaypointType.TP, WaypointType.BREAKWARP, WaypointType.BREAK, WaypointType.SUPERBOOM, WaypointType.CRYPT, WaypointType.PRINCE, WaypointType.BAT_KILL -> w.type?.label
            else -> w.custom
        }
        return if (number == null) text else text?.let { "§b$number §r$it" } ?: "§b$number"
    }

    fun paths(list: List<DungeonWaypoint>): List<List<DungeonWaypoint>> =
        list.filter { it.route != null && it.order != null }.groupBy { it.route }.values.map { l -> l.sortedBy { it.order } }

    // Walk points are places in the route's order, not steps: they take no number
    fun numbers(list: List<DungeonWaypoint>): IdentityHashMap<DungeonWaypoint, Int> {
        val out = IdentityHashMap<DungeonWaypoint, Int>()
        for (path in paths(list)) {
            var n = 0
            for (w in path) if (w.type != WaypointType.WALK) out[w] = ++n
        }
        return out
    }

    // the number a step takes at that place of the route's order, null = last
    fun numberAt(list: List<DungeonWaypoint>, route: String, at: Int?): Int =
        RouteRules.steps(list, route).let { if (at == null) it else it.take(at - 1) }.count { it.type != WaypointType.WALK } + 1

    // to in w's place in the list. What was linked to a moved secret follows it, unless another secret it sees is still there.
    // others = what other packs show
    fun move(list: MutableList<DungeonWaypoint>, w: DungeonWaypoint, to: DungeonWaypoint, others: List<DungeonWaypoint> = emptyList()): Boolean {
        val i = list.indexOfFirst { it === w }
        if (i < 0) return false
        list[i] = to
        if (!w.isSecret || others.any { it.isSecret && it.blockPos == w.blockPos }) return true
        fun together(a: DungeonWaypoint, b: DungeonWaypoint) = a.route == null || b.route == null || a.route == b.route
        val left = list.filter { it.isSecret && it.blockPos == w.blockPos }
        list.replaceAll { x -> if (x.link == w.blockPos && together(x, w) && left.none { together(x, it) }) x.copy(link = to.blockPos) else x }
        return true
    }

    // what one edit did, in a few words
    fun edit(before: List<DungeonWaypoint>, after: List<DungeonWaypoint>): String {
        val n = after.size - before.size
        fun bare(l: List<DungeonWaypoint>) = l.map { it.copy(order = null, entries = null, fallback = null) }
        return when {
            n != 0 -> (if (n == 1 || n == -1) "a waypoint" else "${if (n < 0) -n else n} waypoints") + if (n > 0) " added" else " removed"
            RouteRules.names(before).let { a -> RouteRules.names(after).let { b -> a.size == b.size && a.toSet() != b.toSet() } } -> "the name of a route"
            before.map { it.blockPos } != after.map { it.blockPos } -> "a waypoint moved"
            before.map { it.order } != after.map { it.order } -> "the order of the steps"
            bare(before) != bare(after) -> "a waypoint changed"
            else -> "the doors of a route"
        }
    }

    // the step a walk point of the path is on the way to; a step itself
    fun leadsTo(path: List<DungeonWaypoint>, i: Int): DungeonWaypoint? = path.drop(i).firstOrNull { it.type != WaypointType.WALK }

    // target = the step it leads to in the end
    class Leg(val from: DungeonWaypoint, val to: DungeonWaypoint, val target: DungeonWaypoint?) { val walk: Boolean get() = to.type?.warps != true }

    // the ways still to go: those to a step already done are left out, walk points on them too
    fun legs(list: List<DungeonWaypoint>, done: (DungeonWaypoint) -> Boolean = { it.isClicked }): List<Leg> = paths(list).flatMap { path ->
        path.zipWithNext().mapIndexed { i, (a, b) -> Leg(a, b, leadsTo(path, i + 1)) }.filter { it.target == null || !done(it.target) }
    }

    // what goes away with a secret: linked to it, or to a secret that is
    fun linked(all: List<DungeonWaypoint>, secret: DungeonWaypoint): List<DungeonWaypoint> {
        val out = arrayListOf(secret)
        var i = 0
        while (i < out.size) {
            val from = out[i++]
            if (from.isSecret) all.filterTo(out) { w -> w.link == from.blockPos && out.none { it === w } }
        }
        return out.drop(1)
    }

    // Hide Long Secrets: long ones, what is linked to them, and the walk points leading there
    fun withoutLong(packs: List<List<DungeonWaypoint>>): List<List<DungeonWaypoint>> {
        val all = packs.flatten()
        val far = all.filter { it.long == true }
        if (far.isEmpty()) return packs
        val gone = IdentityHashMap<DungeonWaypoint, Boolean>()
        for (w in far) { gone[w] = true; for (l in linked(all, w)) gone[l] = true }
        for (path in packs.flatMap(::paths)) for ((i, w) in path.withIndex())
            if (w.type == WaypointType.WALK && path.drop(i + 1).firstOrNull { it.type != WaypointType.WALK }?.let { it in gone } == true) gone[w] = true
        return packs.map { l -> l.filter { it !in gone } }
    }

    // the closest secret of those kinds not taken yet; reach = squared block dist, 0 = exact block
    fun nearest(list: List<DungeonWaypoint>, kinds: Set<SecretKind>, at: BlockPos, reach: (DungeonWaypoint) -> Int): DungeonWaypoint? =
        list.filter { takes(it, kinds) && !it.isClicked && it.blockPos.distSqr(at) <= reach(it) }.minByOrNull { it.blockPos.distSqr(at) }

    // What one pickup takes, the first being the step done. A route's own step and an always shown waypoint may both mark the secret
    fun taken(list: List<DungeonWaypoint>, kinds: Set<SecretKind>, at: BlockPos, reach: (DungeonWaypoint) -> Int): List<DungeonWaypoint> {
        val hit = nearest(list, kinds, at, reach) ?: return emptyList()
        val other = nearest(list.filter { (it.route == null) != (hit.route == null) }, kinds, at, reach)?.takeIf { it.blockPos.distSqr(hit.blockPos) <= SAME_SECRET } ?: return listOf(hit)
        return if (hit.route == null) listOf(other, hit) else listOf(hit, other)
    }
    private const val SAME_SECRET = 9

    // null kind = any secret, as before kinds
    fun takes(w: DungeonWaypoint, kinds: Set<SecretKind>): Boolean = w.isSecret && (w.secretKind == null || w.secretKind in kinds)
}
