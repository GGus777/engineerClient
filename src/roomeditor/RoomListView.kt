package com.engineerclient.roomeditor

// The room list's tags, filters and order. Pure.
enum class RoomCategory(val label: String) {
    CLASSIC("Classic"), PUZZLE("Puzzle"), MINIBOSS("Minibosses"), TRAP("Traps"), ALWAYS("Always Present");

    val tags: List<RoomTag> by lazy { RoomTag.entries.filter { it.category == this } }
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

enum class RoomSort(val label: String) { NAME("Name"), SIZE("Size"), TYPE("Type"), ROUTES("Routes"), SECRETS("Secrets") }

enum class RouteFilter(val label: String) { ANY("Any"), WITH("With"), WITHOUT("Without") }

// tags = what is shown, never none. closed = the parts folded up, by their key
data class RoomListView(
    val sort: RoomSort = RoomSort.NAME, val down: Boolean = false,
    val tags: Set<RoomTag> = ALL, val routes: RouteFilter = RouteFilter.ANY, val toFix: Boolean = false, val closed: Set<String> = emptySet(),
) {
    class Room<T>(val of: T, val name: String, val tag: RoomTag?, val shape: String, val secrets: Int, val routes: Int, val toFix: Boolean)
    // title null = the list isn't cut
    class Section<T>(val key: String, val title: String?, val rooms: List<T>)

    fun on(c: RoomCategory) = c.tags.any { it in tags }

    // Not once it is on: its sub-tags are under the mouse then, and say the same
    fun about(c: RoomCategory): String? = if (c == RoomCategory.ALWAYS && !on(c)) "The rooms every run has: Entrance, Blood and Fairy." else null

    private fun showing(t: Set<RoomTag>) = copy(tags = t.ifEmpty { ALL })

    // Left click: out of what is shown, or back in it. The last one taken out = everything again
    fun toggle(c: RoomCategory) = showing(if (on(c)) tags - c.tags.toSet() else tags + c.tags)
    fun toggle(t: RoomTag) = showing(if (t in tags) tags - t else tags + t)

    // Right click: nothing else, and everything again when that is already so
    fun only(c: RoomCategory) = only(c.tags.toSet())
    fun only(t: RoomTag) = only(setOf(t))
    private fun only(t: Set<RoomTag>) = showing(if (tags == t) ALL else t)

    fun fold(key: String) = copy(closed = if (key in closed) closed - key else closed + key)

    fun shows(r: Room<*>) = (tags == ALL || r.tag in tags) && (!toFix || r.toFix) && when (routes) {
        RouteFilter.ANY -> true
        RouteFilter.WITH -> r.routes > 0
        RouteFilter.WITHOUT -> r.routes == 0
    }

    // A room looked for by name is found whatever is picked or folded: only the order stays
    fun looking(text: String) = if (text.isBlank()) this else RoomListView(sort, down)

    fun <T> find(rooms: List<Room<T>>, text: String) = looking(text).sections(rooms.filter { it.name.contains(text.trim(), ignoreCase = true) })

    // Cut by type as soon as two categories are shown, whatever the order: that goes inside each part. By size only within one category.
    // Rooms that are equal in the order go by name, A to Z
    fun <T> sections(rooms: List<Room<T>>): List<Section<T>> {
        val shown = rooms.filter(::shows).sortedBy { it.name.lowercase() }
        fun type(r: Room<T>) = r.tag?.category?.ordinal ?: RoomCategory.entries.size
        fun size(r: Room<T>) = SIZES.indexOf(r.shape).let { if (it < 0) SIZES.size else it }
        fun by(key: (Room<T>) -> Int) = if (down) shown.sortedByDescending(key) else shown.sortedBy(key)
        val ordered = when (sort) {
            RoomSort.NAME -> if (down) shown.reversed() else shown
            RoomSort.SIZE -> by(::size)
            RoomSort.TYPE -> by(::type)
            RoomSort.ROUTES -> by { it.routes }
            RoomSort.SECRETS -> by { it.secrets }
        }
        fun cut(parts: List<Room<T>>, key: (Room<T>) -> Int, label: (Int) -> String) =
            parts.groupBy(key).map { (k, l) -> label(k).let { Section(it, "$it §8(${l.size})", l.map { r -> r.of }) } }
        return when {
            sort == RoomSort.TYPE || RoomCategory.entries.count(::on) > 1 ->
                cut(if (sort == RoomSort.TYPE) ordered else ordered.sortedBy(::type), ::type) { RoomCategory.entries.getOrNull(it)?.label ?: "Other" }
            sort == RoomSort.SIZE -> cut(ordered, ::size) { SIZES.getOrElse(it) { "Other" } }
            ordered.isEmpty() -> emptyList()
            else -> listOf(Section("", null, ordered.map { it.of }))
        }
    }

    fun save(): String = listOf(
        sort.name, if (down) "down" else "up", routes.name, if (toFix) "fix" else "",
        if (tags == ALL) "" else tags.joinToString(",") { it.name }, closed.joinToString(","),
    ).joinToString(";")

    companion object {
        val ALL = RoomTag.entries.toSet()
        val DEFAULT = RoomListView()
        val SIZES = listOf("1x1", "1x2", "1x3", "1x4", "L", "2x2")
        private val PARTS = RoomCategory.entries.map { it.label } + SIZES + "Other"

        // whatever isn't known any more is left out
        fun read(saved: String): RoomListView {
            val p = saved.split(';')
            return RoomListView(
                RoomSort.entries.firstOrNull { it.name == p.getOrNull(0) } ?: RoomSort.NAME, p.getOrNull(1) == "down",
                p.getOrNull(4).orEmpty().split(',').mapNotNullTo(LinkedHashSet()) { n -> RoomTag.entries.firstOrNull { it.name == n } }.ifEmpty { ALL },
                RouteFilter.entries.firstOrNull { it.name == p.getOrNull(2) } ?: RouteFilter.ANY, p.getOrNull(3) == "fix",
                p.getOrNull(5).orEmpty().split(',').filterTo(LinkedHashSet()) { it in PARTS },
            )
        }
    }
}
