package com.engineerclient.roomeditor

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.NextStep
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen

// The room's routes against each other, from the door, at the speed and ping you test with now.
class RouteCompareScreen(private val plan: RoomPlan, previous: Screen?) : RoomUi("Compare Routes", previous) {
    private class Row(val name: String, val all: List<RouteSeries>, val now: RouteSeries?, val secrets: String, val covered: Int)

    // how far back in a route's older versions, by name
    private val back = HashMap<String, Int>()

    override fun draw(g: GuiGraphicsExtractor) {
        val x = winX + 14
        val w = winW - 28
        val speed = RoomEditorModule.speed.value.toInt()
        val ping = RoomEditorModule.ping.value.toInt()
        g.text(font, "§lCompare Routes", x, winY + 12, -1)
        g.text(font, "§7${plan.name} §8| §f${RoomVariants.label(plan.instance.design, plan.variant.door)} §8| §7Speed §f$speed §8| §7Ping §f$ping ms", x, winY + 25, -1)
        button(g, "Back", winX + winW - 74, winY + 10, 60) { onClose() }
        val list = WaypointStore.editable(plan.name) ?: return
        val rows = RoomEditor.routes(plan.name).map { name ->
            // as a test shows it
            val shown = list.filter { RouteRules.shows(it, name) }.let { if (DungeonWaypoints.hideLong) WaypointRules.withoutLong(listOf(it)).first() else it }
            val steps = NextStep.steps(shown)
            val all = RouteTimes.book.all(RouteKey(DungeonWaypoints.editPackId, plan.name, name, plan.variant.key, speed, ping))
            val cover = RouteCover.of(plan.name, name)
            Row(name, all, all.lastOrNull { it.steps == RouteSeries.signature(steps) }, cover?.label ?: "§8-", cover?.covered ?: 0)
        }
        scrolled(g, x, winY + 42, w, winH - 52) { top -> secrets(g, rows, x, routes(g, rows, x, top, w) + 14, w) }
    }

    private fun series(r: Row): RouteSeries? {
        val older = r.all.filter { it !== r.now }.asReversed()
        return back[r.name]?.takeIf { it > 0 }?.let { older.getOrNull(it - 1) } ?: r.now
    }

    private fun routes(g: GuiGraphicsExtractor, rows: List<Row>, x: Int, top: Int, w: Int): Int {
        val names = w - 7 * COL
        fun line(y: Int, cells: List<String>) = cells.forEachIndexed { i, c ->
            if (i == 0) g.text(font, fit(c, names - 8), x + 5, y, -1) else g.centeredText(font, c, x + names + (i - 1) * COL + COL / 2, y, -1)
        }
        line(top + 2, listOf("§7Route", "§7Secrets", "§aBest", "§6Gold", "§7Last", "§7Per Secret", "§7Runs"))
        val fastest = rows.mapNotNull { r -> series(r)?.totals?.minOrNull() }.minOrNull()
        var y = top + 15
        for (r in rows) {
            val s = series(r)
            val best = s?.totals?.minOrNull()
            val older = r.all.count { it !== r.now }
            val at = back[r.name] ?: 0
            g.fill(x, y, x + w, y + BUTTON_H, if (best != null && best == fastest) 0x3055FF55 else 0x0CFFFFFF)
            line(y + 4, listOf(r.name, if (at > 0) "§8-" else r.secrets, "§a" + RouteTimes.text(best), "§6" + RouteTimes.text(s?.let { RouteSeries.gold(it.totals) }), RouteTimes.text(s?.lastTotal),
                if (best == null || r.covered == 0 || at > 0) "§8-" else RouteTimes.text(best / r.covered), "${s?.totals?.size ?: 0}"))
            if (older > 0) button(g, if (at == 0) "Now" else "§eOlder $at", x + w - COL + 6, y, COL - 6, "The times of this route before its steps changed: $older version${if (older == 1) "" else "s"}. Click to go back one, right click to come forward.", on = at > 0) {
                back[r.name] = (at + if (it) -1 else 1).mod(older + 1)
            }
            y += BUTTON_H + 2
        }
        if (rows.any { r -> series(r)?.totals.orEmpty().size in 1 until RouteSeries.GOLD_FROM }) { g.text(font, "§8Gold comes after ${RouteSeries.GOLD_FROM} whole runs.", x, y + 3, -1); y += 14 }
        return y
    }

    // when each secret was behind you in the best run
    private fun secrets(g: GuiGraphicsExtractor, rows: List<Row>, x: Int, top: Int, w: Int): Int {
        g.text(font, "§lTime To Each Secret §r§8best run of each route", x, top, -1)
        var y = top + 14
        val timed = rows.mapNotNull { r ->
            val s = series(r)?.takeIf { it.best.size == it.steps.size } ?: return@mapNotNull null
            r to s.steps.indices.filter { s.steps[it].startsWith("SECRET@") }.map { s.best[it] }
        }
        if (timed.isEmpty()) { g.text(font, "§7No whole run yet from this door at this speed and ping.", x + 5, y, -1); return y + 12 }
        for ((r, times) in timed) {
            g.text(font, fit(r.name, 110), x + 5, y + 2, -1)
            if (times.isEmpty()) g.text(font, "§8no secret on this route", x + 120, y + 2, -1)
            val per = ((w - 120) / 52).coerceAtLeast(1)
            times.forEachIndexed { i, ms -> g.text(font, "§b${i + 1} §f${RouteTimes.text(ms)}", x + 120 + i % per * 52, y + 2 + i / per * 11, -1) }
            y += ((times.size + per - 1) / per).coerceAtLeast(1) * 11 + 4
        }
        return y
    }

    private companion object { const val COL = 62 }
}
