package com.engineerclient.roomeditor

import com.adm.AdmMod
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.engineerclient.EngineerClient
import com.engineerclient.misc.DiskWrites
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.ceil

// One try of a route: when each step was done. ms from the start. from = steps already behind you when it began. whole = began at the door: a walk point is no step, so from may be 0 past it. Pure.
class RouteRun(val size: Int, val from: Int, private val whole: Boolean = from == 0) {
    private val at = arrayOfNulls<Int>(size)
    var ended = false
        private set
    private var lastAt = 0

    // null = not done, or refused after all
    fun set(i: Int, ms: Int?) { if (!ended && i in from until size) at[i] = ms }

    fun done(i: Int) = i < from || at[i] != null
    val missing: List<Int> get() = (from until size).filter { at[it] == null }

    // When each step was behind you. The server may tell of a step after the next one: it counts from there, so the splits always add up
    private fun behind(i: Int): Int? = if (i < from) 0 else if (at[i] == null) null else (from..i).maxOf { at[it] ?: 0 }

    fun reached(i: Int): Int? = at[i]

    // null = it or the step before it was not done
    fun split(i: Int): Int? = if (i < from || i > from && at[i - 1] == null) null else behind(i)?.let { it - (behind(i - 1) ?: 0) }
    fun splits(): List<Int?> = (0 until size).map(::split)

    // The last step ends it, once what was done just before it had time to be told. settle = how long a step may still be refused
    fun ends(now: Int, settle: Int = 0): Boolean {
        if (ended || size == 0) return false
        lastAt = at.filterNotNull().maxOrNull() ?: return false
        if (missing.isEmpty() && now - lastAt >= settle || at[size - 1] != null && now - at[size - 1]!! >= GRACE) ended = true
        return ended
    }

    // of the whole route from the door, nothing left out
    val total: Int? get() = if (ended && whole && missing.isEmpty()) lastAt else null
    // to say how long it took, whatever was left out
    val length: Int get() = lastAt

    companion object { const val GRACE = 1500 }
}

// The times of one route as it was. steps = what it was made of. Field names = saved.
data class RouteSeries(
    val steps: List<String> = emptyList(), val splits: List<MutableList<Int>> = steps.map { ArrayList() }, val totals: MutableList<Int> = ArrayList(),
    var last: List<Int?> = emptyList(), var lastTotal: Int? = null,
    // of the best total: when each step was behind you
    var best: List<Int> = emptyList(),
) {
    fun add(run: RouteRun) {
        val own = run.splits()
        if (own.all { it == null }) return
        own.forEachIndexed { i, ms -> if (ms != null) keep(splits[i], ms) }
        last = own
        lastTotal = run.total
        val total = run.total ?: return
        if (totals.isEmpty() || total < totals.min()) best = own.runningFold(0) { sum, ms -> sum + (ms ?: 0) }.drop(1)
        keep(totals, total)
    }

    // the oldest goes, never the best
    private fun keep(list: MutableList<Int>, ms: Int) {
        list += ms
        if (list.size > KEPT) list.removeAt(if (list[0] == list.min() && list.count { it == list[0] } == 1) 1 else 0)
    }

    companion object {
        const val KEPT = 500
        const val GOLD_FROM = 10

        // the time to beat to be among the best 10 %, null = too few runs
        fun gold(times: List<Int>): Int? = if (times.size < GOLD_FROM) null else times.sorted()[ceil(times.size / 10.0).toInt() - 1]

        // text and look change nothing, a step moved, added or of another type does
        fun signature(steps: List<DungeonWaypoint>): List<String> = steps.map { w -> "${w.custom ?: w.type}@${w.blockPos.x},${w.blockPos.y},${w.blockPos.z}" }
    }
}

// Where times are kept apart: a route, from a door, at a speed and ping.
data class RouteKey(val pack: String, val room: String, val route: String, val door: String, val speed: Int, val ping: Int) {
    val id: String get() = listOf(pack, room, route, door, speed, ping).joinToString(SEP)

    companion object {
        private const val SEP = "\u001F"
        fun of(id: String): RouteKey? = id.split(SEP).takeIf { it.size == 6 }?.let { RouteKey(it[0], it[1], it[2], it[3], it[4].toIntOrNull() ?: return null, it[5].toIntOrNull() ?: return null) }
    }
}

// newest series last. Pure
class RouteBook(val all: MutableMap<String, MutableList<RouteSeries>> = LinkedHashMap()) {
    fun all(key: RouteKey): List<RouteSeries> = all[key.id].orEmpty()
    fun of(key: RouteKey, steps: List<String>): RouteSeries? = all[key.id]?.lastOrNull { it.steps == steps }

    fun add(key: RouteKey, steps: List<String>, run: RouteRun) {
        val list = all.getOrPut(key.id) { ArrayList() }
        // a change taken back: its times are the ones that count again
        val s = list.lastOrNull { it.steps == steps }?.also { list.remove(it) } ?: RouteSeries(steps)
        s.add(run)
        list += s
        if (list.last().last.isEmpty()) list.removeLast()
        if (list.isEmpty()) all.remove(key.id)
    }

    // to a name that has times already: those stay as they are
    fun rename(pack: String, room: String, from: String, to: String): Boolean {
        val moved = all.keys.mapNotNull { id -> RouteKey.of(id)?.takeIf { it.pack == pack && it.room == room && it.route == from } }
        for (k in moved) all.remove(k.id)?.let { all.getOrPut(k.copy(route = to).id) { ArrayList() }.addAll(0, it) }
        return moved.isNotEmpty()
    }
}

// On disk, in config/adm. Client thread, writes off it.
object RouteTimes {
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val file by lazy { File(AdmMod.configFile, "route-times.json") }
    val book: RouteBook by lazy { load() }
    var revision = 0
        private set

    private fun load(): RouteBook {
        if (!file.exists()) return RouteBook()
        return try { read(file.readText()) } catch (t: Throwable) {
            EngineerClient.logger.error("[ROUTETIMES][LOAD_FAILED] kept as route-times.broken.json", t)
            runCatching { Files.move(file.toPath(), File(file.parentFile, "route-times.broken.json").toPath(), StandardCopyOption.REPLACE_EXISTING) }
            RouteBook()
        }
    }

    internal fun read(json: String): RouteBook = RouteBook(gson.fromJson(json, object : TypeToken<LinkedHashMap<String, ArrayList<RouteSeries>>>() {}.type) ?: LinkedHashMap())
    internal fun write(book: RouteBook): String = gson.toJson(book.all)

    fun save() {
        revision++
        val json = write(book)
        DiskWrites.write {
            file.parentFile.mkdirs()
            val tmp = File(file.parentFile, "route-times.json.tmp")
            tmp.writeText(json)
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }

    fun renamed(pack: String, room: String, from: String, to: String) { if (from != to && book.rename(pack, room, from, to)) save() }

    fun text(ms: Int?): String = if (ms == null) "§8-" else if (ms < 60_000) "%.2f".format(java.util.Locale.ROOT, ms / 1000.0) else "%d:%05.2f".format(java.util.Locale.ROOT, ms / 60_000, ms % 60_000 / 1000.0)
}
