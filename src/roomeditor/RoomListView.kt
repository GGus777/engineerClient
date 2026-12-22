package com.engineerclient.roomeditor

// The room list's tags, filters and order. Pure.
enum class RoomCategory(val label: String) {
    CLASSIC("Classic"), PUZZLE("Puzzle"), MINIBOSS("Minibosses"), TRAP("Traps"), ALWAYS("Always Present");

    val tags: List<RoomTag> get() = RoomTag.entries.filter { it.category == this }
}

// What a room is, one each. In a category of several they are its sub-tags. Names = saved
enum class RoomTag(val category: RoomCategory, val label: String) {
    S1X1(RoomCategory.CLASSIC, "1x1"), S1X2(RoomCategory.CLASSIC, "1x2"), S1X3(RoomCategory.CLASSIC, "1x3"), S1X4(RoomCategory.CLASSIC, "1x4"),
    L(RoomCategory.CLASSIC, "L"), S2X2(RoomCategory.CLASSIC, "2x2"), RARE(RoomCategory.CLASSIC, "Rare 1x1"),
    PUZZLE(RoomCategory.PUZZLE, "Puzzle"), MINIBOSS(RoomCategory.MINIBOSS, "Miniboss"), TRAP(RoomCategory.TRAP, "Trap"),
    ENTRANCE(RoomCategory.ALWAYS, "Entrance"), BLOOD(RoomCategory.ALWAYS, "Blood"), FAIRY(RoomCategory.ALWAYS, "Fairy");

    companion object {
        // type and shape as RoomDesign has them; null = none we know
        fun of(type: String, shape: String): RoomTag? = when (type) {
            "normal" -> when (shape) { "1x1" -> S1X1; "1x2" -> S1X2; "1x3" -> S1X3; "1x4" -> S1X4; "L" -> L; "2x2" -> S2X2; else -> null }
            "rare" -> RARE
            "puzzle" -> PUZZLE
            "yellow" -> MINIBOSS
            "trap" -> TRAP
            "entrance" -> ENTRANCE
            "blood" -> BLOOD
            "fairy" -> FAIRY
            else -> null
        }
    }
}

// sections = the list is cut in titled parts
enum class RoomSort(val label: String, val sections: Boolean = false) { NAME("Name"), SIZE("Size", true), TYPE("Type", true), ROUTES("Routes"), SECRETS("Secrets") }

enum class RouteFilter(val label: String) { ANY("Any"), WITH("With"), WITHOUT("Without") }

// tags empty = every room
data class RoomListView(
    val sort: RoomSort = RoomSort.NAME, val down: Boolean = false,
    val tags: Set<RoomTag> = emptySet(), val routes: RouteFilter = RouteFilter.ANY, val toFix: Boolean = false,
) {
    class Room<T>(val of: T, val name: String, val tag: RoomTag?, val shape: String, val secrets: Int, val routes: Int, val toFix: Boolean)
    // title null = the list isn't cut
    class Section<T>(val title: String?, val rooms: List<T>)

    fun on(c: RoomCategory) = c.tags.any { it in tags }

    // Not once it is on: its sub-tags are under the mouse then, and say the same
    fun about(c: RoomCategory): String? = if (c == RoomCategory.ALWAYS && !on(c)) "The rooms every run has: Entrance, Blood and Fairy." else null

    // all of a category, or none of it
    fun toggle(c: RoomCategory) = copy(tags = if (on(c)) tags - c.tags.toSet() else tags + c.tags)

    // The first one picked in a whole category leaves only it, the next ones add to it. None left = the whole category again
    fun toggle(t: RoomTag): RoomListView {
        val all = t.category.tags.toSet()
        val picked = when {
            tags.containsAll(all) -> setOf(t)
            t in tags -> (tags intersect all) - t
            else -> (tags intersect all) + t
        }
        return copy(tags = tags - all + picked.ifEmpty { all })
    }

    fun shows(r: Room<*>) = (tags.isEmpty() || r.tag in tags) && (!toFix || r.toFix) && when (routes) {
        RouteFilter.ANY -> true
        RouteFilter.WITH -> r.routes > 0
        RouteFilter.WITHOUT -> r.routes == 0
    }

    // rooms that are equal in the order go by name, A to Z
    fun <T> sections(rooms: List<Room<T>>): List<Section<T>> {
        val shown = rooms.filter(::shows).sortedBy { it.name.lowercase() }
        fun <K : Comparable<K>> by(key: (Room<T>) -> K) = if (down) shown.sortedByDescending(key) else shown.sortedBy(key)
        fun whole(l: List<Room<T>>) = if (l.isEmpty()) emptyList() else listOf(Section(null, l.map { it.of }))
        fun cut(label: (Int) -> String, key: (Room<T>) -> Int) =
            by(key).groupBy(key).map { (k, l) -> Section("${label(k)} §8(${l.size})", l.map { it.of }) }
        return when (sort) {
            RoomSort.NAME -> whole(if (down) shown.reversed() else shown)
            RoomSort.ROUTES -> whole(by { it.routes })
            RoomSort.SECRETS -> whole(by { it.secrets })
            RoomSort.SIZE -> cut({ SIZES.getOrElse(it) { "Other" } }) { r -> SIZES.indexOf(r.shape).let { if (it < 0) SIZES.size else it } }
            RoomSort.TYPE -> cut({ RoomCategory.entries.getOrNull(it)?.label ?: "Other" }) { it.tag?.category?.ordinal ?: RoomCategory.entries.size }
        }
    }

    fun save(): String = listOf(sort.name, if (down) "down" else "up", routes.name, if (toFix) "fix" else "", tags.joinToString(",") { it.name }).joinToString(";")

    companion object {
        val SIZES = listOf("1x1", "1x2", "1x3", "1x4", "L", "2x2")

        // whatever isn't known any more is left out
        fun read(saved: String): RoomListView {
            val p = saved.split(';')
            return RoomListView(
                RoomSort.entries.firstOrNull { it.name == p.getOrNull(0) } ?: RoomSort.NAME, p.getOrNull(1) == "down",
                p.getOrNull(4).orEmpty().split(',').mapNotNullTo(LinkedHashSet()) { n -> RoomTag.entries.firstOrNull { it.name == n } },
                RouteFilter.entries.firstOrNull { it.name == p.getOrNull(2) } ?: RouteFilter.ANY, p.getOrNull(3) == "fix",
            )
        }
    }
}
