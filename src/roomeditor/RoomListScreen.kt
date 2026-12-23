package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.ModuleManager
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.dungeonpack.pack.rooms.RoomDesign
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import kotlin.math.max
import kotlin.math.min

class RoomListScreen(previous: Screen?) : RoomUi("Room Editor", previous) {
    private var search = ""
    private var view = RoomListView.read(RoomEditorModule.listView.value)
    private var total = 0
    private var sections: List<RoomListView.Section<RoomDesign>> = emptyList()
    private var filledAt = -1
    private var box: EditBox? = null

    override fun init() {
        super.init()
        if (!WaypointStore.loaded) WaypointStore.reloadIfChanged()
        val box = EditBox(font, winX + 90, winY + 9, 150, 16, Component.literal("Search"))
        box.setHint(Component.literal("§8Search a room"))
        box.value = search
        box.setResponder { search = it; scroll = 0; fill() }
        addRenderableWidget(box)
        setInitialFocus(box)
        this.box = box
        fill()
    }

    private fun keep(to: RoomListView) {
        view = to
        RoomEditorModule.listView.value = to.save()
    }

    private fun show(to: RoomListView) {
        keep(to)
        scroll = 0
        fill()
    }

    // a filter does nothing to a search, so it ends it
    private fun pick(to: RoomListView) {
        box?.value = ""
        show(to)
    }

    private fun fill() {
        val pack = SecretWaypoints.pack ?: return
        filledAt = WaypointStore.revision
        val rooms = pack.designs.distinctBy { it.name }.map { d ->
            RoomListView.Room(d, d.name, RoomTag.of(d.type, d.shape), d.shape, secrets(d), RoomEditor.routes(d.name).size, RoomMarks.of(d.name).isNotEmpty())
        }
        sections = view.find(rooms, search)
        total = sections.sumOf { it.rooms.size }
    }

    override fun draw(g: GuiGraphicsExtractor) {
        g.text(font, "§lRoom Editor", winX + 10, winY + 13, -1)
        val top = filters(g)
        val pack = SecretWaypoints.pack ?: return g.centeredText(font, "Loading rooms...", width / 2, height / 2, GREY)
        if (filledAt != WaypointStore.revision) fill()
        val count = "$total room${if (total == 1) "" else "s"}"
        g.text(font, "§7$count", winX + winW - 12 - font.width(count), winY + 13, -1)
        if (total == 0) return g.centeredText(font, if (view.toFix && search.isBlank()) "No room to fix here. Set a key in Waypoints > Mark Room To Fix" else "No room found", width / 2, height / 2, GREY)
        val x0 = winX + 10
        val w = winW - 24
        val cols = max(1, (w + GAP) / (CARD_W + GAP))
        // known before drawing: a part folded near the end leaves no empty frame
        contentH = sections.sumOf { partHeight(it.rooms.size, it.title != null, folded(it), cols) }
        scrolled(g, x0, top, w, winY + winH - 8 - top) { from ->
            var y = from
            for (s in sections) {
                val start = y
                val closed = folded(s)
                if (s.title != null) y += TITLE_H
                val stuck = s.title != null && !closed && start < top
                if (!closed) {
                    for ((i, d) in s.rooms.withIndex()) {
                        val cy = y + i / cols * (CARD_H + GAP)
                        if (cy + CARD_H < top || cy > winY + winH) continue
                        card(g, pack, d, x0 + i % cols * (CARD_W + GAP), cy, if (stuck) top + TITLE_H else top)
                    }
                }
                y = start + partHeight(s.rooms.size, s.title != null, closed, cols)
                // after its rooms, which go under it. The next part pushes it out
                if (s.title != null && y > top) title(g, s.key, s.title, closed, x0, if (stuck) min(top, y - TITLE_H) else start, w, stuck, start - from)
            }
            y
        }
    }

    private fun folded(s: RoomListView.Section<*>) = s.title != null && search.isBlank() && s.key in view.closed

    // at = where its part starts in the list
    private fun title(g: GuiGraphicsExtractor, key: String, title: String, closed: Boolean, x: Int, y: Int, w: Int, stuck: Boolean, at: Int) {
        // from a little above: scaled, the cut lets a line of the photos through
        if (stuck) g.fill(x, y - 2, x + w, y + TITLE_H, 0xFF121216.toInt())
        // folded from further down, the list stays on it
        val folds = search.isBlank()
        val hot = area(x, y, w, TITLE_H) { if (search.isBlank()) { scroll = min(scroll, at); keep(view.fold(key)) } } && folds
        val color = if (hot) ACCENT else -1
        // the font's own arrows are hardly seen
        if (folds) for (i in 0..3) if (closed) g.fill(x + 2 + i, y + 3 + i, x + 3 + i, y + 10 - i, color) else g.fill(x + i, y + 5 + i, x + 7 - i, y + 6 + i, color)
        val text = "§l$title"
        val tx = if (folds) x + 11 else x
        g.text(font, text, tx, y + 3, color)
        g.fill(tx + font.width(text) + 6, y + 7, x + w, y + 8, if (hot) 0x60FFFFFF else 0x30FFFFFF)
    }

    // where the rooms begin under it
    private fun filters(g: GuiGraphicsExtractor): Int {
        var x = winX + 246
        fun chip(label: String, about: String?, on: Boolean = false, y: Int, click: (Boolean) -> Unit) {
            val w = font.width(label) + 12
            button(g, label, x, y, w, about, on, click)
            x += w + 4
        }
        val y1 = winY + 9
        chip("Sort: ${view.sort.label}", "What the rooms are ordered by, in each type when several are shown. Click: next. Right click: previous.", y = y1) { back ->
            show(view.copy(sort = RoomSort.entries[(view.sort.ordinal + if (back) -1 else 1).mod(RoomSort.entries.size)]))
        }
        chip(if (view.sort == RoomSort.NAME) (if (view.down) "Z-A" else "A-Z") else if (view.down) "Descending" else "Ascending", "Turns the order round.", y = y1) { show(view.copy(down = !view.down)) }

        chip(SecretPoints.label, SecretPoints.ABOUT, SecretPoints.asked, y1) { SecretPoints.click() }

        val y2 = y1 + BUTTON_H + 4
        val resetW = font.width("Reset") + 12
        val resetX = winX + winW - 12 - resetW
        if (view != RoomListView.DEFAULT || search.isNotEmpty()) button(g, "Reset", resetX, y2, resetW, "Every room again, by name.") { pick(RoomListView.DEFAULT) }
        else {
            g.fill(resetX, y2, resetX + resetW, y2 + BUTTON_H, 0x0CFFFFFF)
            g.centeredText(font, "Reset", resetX + resetW / 2, y2 + 4, 0xFF606060.toInt())
        }
        x = winX + 10
        for (c in RoomCategory.entries) chip(c.label, view.about(c), view.on(c), y2) { right -> pick(if (right) view.only(c) else view.toggle(c)) }
        x += 8
        chip("Routes: ${view.routes.label}", "Only rooms with a route, or without one. Click: next.", view.routes != RouteFilter.ANY, y2) { back ->
            pick(view.copy(routes = RouteFilter.entries[(view.routes.ordinal + if (back) -1 else 1).mod(RouteFilter.entries.size)]))
        }
        chip("To Fix", "Only rooms you marked in a run. The tag goes once their notes are done.", view.toFix, y2) { pick(view.copy(toFix = !view.toFix)) }

        val y3 = y2 + BUTTON_H + 4
        val open = RoomCategory.entries.filter { c -> c.tags.size > 1 && view.on(c) }
        if (open.isEmpty()) return y3 + 2
        x = winX + 10
        for (c in open) {
            for (t in c.tags) chip(t.label, "Click: takes it out or puts it back. Right click: only this one, again for all.", t in view.tags, y3) { right -> pick(if (right) view.only(t) else view.toggle(t)) }
            x += 8
        }
        return y3 + BUTTON_H + 6
    }

    override fun removed() {
        super.removed()
        SecretPoints.leave()
        ModuleManager.saveModule(RoomEditorModule)
    }

    private fun card(g: GuiGraphicsExtractor, pack: RoomPack, d: RoomDesign, x: Int, y: Int, under: Int) {
        val hot = area(x, y, CARD_W, CARD_H) { mc.gui.setScreen(RoomScreen(d.name, this)) } && mouseY >= under
        g.fill(x, y, x + CARD_W, y + CARD_H, if (hot) 0x30FFFFFF else 0x12FFFFFF)
        photo(g, pack, d, x + 4, y + 4, CARD_W - 8, PHOTO_H)
        g.centeredText(font, fit(d.name, CARD_W - 6), x + CARD_W / 2, y + PHOTO_H + 8, -1)
        g.centeredText(font, about(d), x + CARD_W / 2, y + PHOTO_H + 19, GREY)
        val n = RoomEditor.routes(d.name).size
        g.centeredText(font, (if (RoomMarks.of(d.name).isEmpty()) "" else "§6to fix §8| ") + if (n == 0) "§8no route" else "§a$n route${if (n == 1) "" else "s"}", x + CARD_W / 2, y + PHOTO_H + 30, -1)
    }

}

private const val CARD_W = 117
private const val PHOTO_H = 62
private const val CARD_H = PHOTO_H + 42
private const val GAP = 6
private const val TITLE_H = 16

internal fun partHeight(rooms: Int, titled: Boolean, folded: Boolean, cols: Int): Int =
    (if (titled) TITLE_H else 0) + if (folded) 0 else (rooms + cols - 1) / cols * (CARD_H + GAP) + if (titled) GAP else 0
