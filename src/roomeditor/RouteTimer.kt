package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.NextStep
import com.adm.features.impl.dungeon.dungeonwaypoints.StepWatch
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointView
import com.adm.utils.Colors
import com.adm.utils.render.text
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.EngineerClient
import com.engineerclient.hud.EngineerHudCache
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.phys.Vec3
import kotlin.math.hypot

// Room Editor, in a test: times the route tried. Steps are told by NextStep, as in a run. Client thread.
object RouteTimer {
    class Column(val best: Int?, val gold: Int?, val last: Int?)

    // steps, times and what to beat, as it began
    class Try(val key: RouteKey, val route: String, val steps: List<DungeonWaypoint>, val run: RouteRun, series: RouteSeries?) {
        val signature = RouteSeries.signature(steps)
        val beat = steps.indices.map { i -> series?.let { s -> s.splits.getOrNull(i)?.let { Column(it.minOrNull(), RouteSeries.gold(it), s.last.getOrNull(i)) } } ?: NONE }
        val beatTotal = series?.let { Column(it.totals.minOrNull(), RouteSeries.gold(it.totals), it.lastTotal) } ?: NONE
        var began = 0L
        val started get() = began != 0L
    }
    private val NONE = Column(null, null, null)

    private var now: Try? = null
    // the last one that ended, for the page
    var last: Try? = null
        private set
    // ms on top of the simulated ping, whose jitter adds up to ~230
    private const val REFUSAL = 400
    private var armed = false
    private var near = false
    private var version = 0L

    fun arm() { stop(); armed = true }

    // steps done count, even of a try given up
    fun stop() {
        armed = false; near = false
        val t = now ?: return
        now = null
        version++
        if (!t.started || t.run.ended) return
        val at = ms(t, System.nanoTime())
        t.run.ends(at, settling(t, at))
        // no answer yet: no time either
        for (i in t.steps.indices) if (unsettled(t, i, at)) t.run.set(i, null)
        record(t)
    }

    // out of the world, no tick comes any more: written now, not in the next world
    fun forget() { stop(); last = null }

    fun tick() {
        if (!RoomEditor.trying) { if (armed || now != null) stop(); return }
        val room = DungeonUtils.currentRoom ?: return
        val feet = mc.player?.position() ?: return
        val spawn = RoomEditor.spawned ?: return
        // the server put you there, your client may hear of it later
        if (!near) { if (feet.distanceTo(spawn) > 1.0) return; near = true }
        if (armed) begin(room.data?.name ?: return)
        val t = now ?: return
        if (t.run.ended) return
        // timed under two conditions it would count for neither
        if (t.key.speed != RoomEditorModule.speed.value.toInt() || t.key.ping != RoomEditorModule.ping.value.toInt()) {
            now = null; version++
            return EngineerClient.msg("§7Speed or ping changed: this try isn't timed, start again with §f${RoomEditor.keyName(RoomEditorModule.testFromKey)}§7.")
        }
        val (way, list) = WaypointView.ownWay(room) ?: return
        val steps = NextStep.steps(list)
        // the pack was read again with other steps in it
        if (RouteSeries.signature(steps) != t.signature) { now = null; version++; return }
        val done = way.doneAt(list)
        val clock = System.nanoTime()
        if (!t.started) {
            val first = done.drop(t.run.from).filter { it != 0L }.minOrNull()
            if (first != null) t.began = first else if (moved(spawn, feet) && !StepWatch.isQuiet()) t.began = clock else return
        }
        for (i in t.run.from until steps.size) t.run.set(i, done[i].takeIf { it != 0L }?.let { ms(t, it) })
        version++
        val at = ms(t, clock)
        if (t.run.ends(at, settling(t, at))) finish(t)
    }

    // your client breaks a block at once, the server may say no a ping later
    fun unsettled(t: Try, i: Int, now: Int) = t.steps[i].type == WaypointType.BREAK && t.run.reached(i)?.let { now - it < t.key.ping + REFUSAL } == true
    private fun settling(t: Try, now: Int) = t.steps.indices.any { unsettled(t, it, now) }

    private fun ms(t: Try, at: Long) = ((at - t.began) / 1_000_000).toInt().coerceAtLeast(0)

    // falling onto the floor is no start
    private fun moved(from: Vec3, to: Vec3) = hypot(to.x - from.x, to.z - from.z) > 0.05 || to.y > from.y + 0.1

    private fun begin(room: String) {
        armed = false
        val plan = RoomEditor.plan ?: return
        val route = RoomEditor.shownRoute ?: return
        val (way, list) = WaypointView.ownWay(DungeonUtils.currentRoom ?: return) ?: return
        val steps = NextStep.steps(list)
        if (steps.isEmpty()) return
        val from = if (RoomEditor.startStep == null) 0 else way.next(list)?.let { n -> steps.indexOfFirst { it === n } } ?: return
        val key = RouteKey(DungeonWaypoints.editPackId, room, route, plan.variant.key, RoomEditorModule.speed.value.toInt(), RoomEditorModule.ping.value.toInt())
        now = Try(key, route, steps, RouteRun(steps.size, from, whole = RoomEditor.startStep == null), RouteTimes.book.of(key, RouteSeries.signature(steps)))
        version++
    }

    private fun record(t: Try) {
        if (t.run.splits().all { it == null }) return
        last = t
        RouteTimes.book.add(t.key, t.signature, t.run)
        RouteTimes.save()
        EngineerClient.logger.info("[ROUTETIMES][TRY] room=${t.key.room} route=${t.route} door=${t.key.door} from=${t.run.from} steps=${t.steps.size} missing=${t.run.missing.size} total=${t.run.total}")
    }

    private fun finish(t: Try) {
        record(t)
        val total = t.run.total
        val better = if (total != null && (t.beatTotal.best == null || total < t.beatTotal.best)) " §a(new best)" else ""
        EngineerClient.msg("§aRoute done§7: §f${RouteTimes.text(t.run.length)}$better" + left(t))
    }

    // what was left out, in words; "" = nothing
    fun left(t: Try): String {
        val (secrets, skipped) = t.run.missing.map { t.steps[it] }.partition { it.isSecret }
        fun names(l: List<DungeonWaypoint>) = l.joinToString("§7, ") { "§f${it.order} ${WaypointRules.typeName(it)}" }
        return (if (skipped.isEmpty()) "" else "§7. Skipped: ${names(skipped)}") + (if (secrets.isEmpty()) "" else "§7. Secrets missed: ${names(secrets)}") +
            if (t.run.missing.isEmpty()) "" else "§7. The total doesn't count."
    }

    // Splits HUD

    private const val ROWS = 14
    private val WIDTHS = intArrayOf(92, 42, 42, 42, 42)

    // 0 = nothing to show. The time counts on the screen between two steps
    fun hash(): Long {
        val t = now
        if (t == null || !RoomEditor.trying) return 0L
        val running = t.started && !t.run.ended
        return EngineerHudCache.mixLong(version, EngineerHudCache.countWhile(running) { 1L }) or 1L
    }

    // Pure. Green = your best, gold = among the best 10 %, red = slower than last time
    fun color(ms: Int, c: Column): String = when {
        c.best == null || ms < c.best -> "§a"
        c.gold != null && ms <= c.gold -> "§6"
        c.last != null && ms > c.last -> "§c"
        else -> "§f"
    }

    // Pure. The rows shown of a long route: around the current one
    fun window(size: Int, current: Int): IntRange {
        val first = (current - ROWS / 2).coerceIn(0, (size - ROWS).coerceAtLeast(0))
        return first until minOf(size, first + ROWS)
    }

    fun draw(g: GuiGraphicsExtractor, example: Boolean): Pair<Int, Int> {
        if (example) return table(g, listOf(listOf("§b1 §fEtherwarp", "§a1.20", "1.42", "1.21", "1.21"), listOf("§b2 §fChest Secret", "§c2.31", "2.10", "1.95", "1.88"), listOf("§lTotal", "3.51", "3.52", "3.20", "3.09")), 1)
        val t = now ?: return 0 to 0
        val run = t.run
        val at = if (t.started) ms(t, System.nanoTime()) else 0
        val current = if (run.ended) -1 else (run.from until run.size).firstOrNull { i -> !run.done(i) && (i + 1 until run.size).none(run::done) } ?: -1
        val rows = window(run.size, if (current < 0) run.size else current).map { i ->
            val c = t.beat[i]
            val split = run.split(i)
            val shown = when {
                split != null -> color(split, c) + RouteTimes.text(split)
                i < run.from -> "§8-"
                run.done(i) -> "§7done"
                i == current && t.started -> "§f" + RouteTimes.text((at - ((run.from until i).mapNotNull(run::reached).maxOrNull() ?: 0)).coerceAtLeast(0))
                run.ended || i < current -> "§cskipped"
                else -> ""
            }
            listOf("§b${t.steps[i].order} §f${WaypointRules.typeName(t.steps[i])}", shown) + beat(c)
        }
        val total = run.total?.let { color(it, t.beatTotal) } ?: if (run.ended) "§7" else "§f"
        val sum = listOf("§lTotal", total + RouteTimes.text(if (run.ended) run.length else at)) + beat(t.beatTotal)
        return table(g, rows + listOf(sum), rows.indices.firstOrNull { window(run.size, if (current < 0) run.size else current).first + it == current } ?: -1)
    }

    private fun beat(c: Column) = listOf(c.last, c.gold, c.best).map { "§7" + RouteTimes.text(it) }

    private fun table(g: GuiGraphicsExtractor, rows: List<List<String>>, lit: Int): Pair<Int, Int> {
        val w = WIDTHS.sum()
        row(g, listOf("§7Step", "§7Now", "§7Last", "§6Gold", "§aBest"), 0)
        rows.forEachIndexed { i, r ->
            val y = 11 + i * 10 + if (i == rows.lastIndex) 2 else 0
            if (i == lit) g.fill(0, y - 1, w, y + 9, 0x3055AAFF)
            row(g, r, y)
        }
        return w to 11 + rows.size * 10 + 2
    }

    private fun row(g: GuiGraphicsExtractor, cells: List<String>, y: Int) {
        var x = 0
        for ((i, c) in cells.withIndex()) {
            x += WIDTHS[i]
            if (i == 0) g.text(if (mc.font.width(c) <= WIDTHS[0]) c else c.take(16) + "...", 1, y, Colors.WHITE)
            else g.text(c, x - mc.font.width(c) - 2, y, Colors.WHITE)
        }
    }
}
