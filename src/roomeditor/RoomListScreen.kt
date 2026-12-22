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

class RoomListScreen(previous: Screen?) : RoomUi("Room Editor", previous) {
    private var search = ""
    private var view = RoomListView.read(RoomEditorModule.listView.value)
    private var total = 0
    private var sections: List<RoomListView.Section<RoomDesign>> = emptyList()
    private var filledAt = -1

    override fun init() {
        super.init()
        if (!WaypointStore.loaded) WaypointStore.reloadIfChanged()
        val box = EditBox(font, winX + 90, winY + 9, 150, 16, Component.literal("Search"))
        box.setHint(Component.literal("§8Search a room"))
        box.value = search
        box.setResponder { search = it; scroll = 0; fill() }
        addRenderableWidget(box)
        setInitialFocus(box)
        fill()
    }

    private fun show(to: RoomListView) {
        view = to
        RoomEditorModule.listView.value = to.save()
        scroll = 0
        fill()
    }

    private fun fill() {
        val pack = SecretWaypoints.pack ?: return
        filledAt = WaypointStore.revision
        val rooms = pack.designs.distinctBy { it.name }.filter { it.name.contains(search.trim(), ignoreCase = true) }.map { d ->
            RoomListView.Room(d, d.name, RoomTag.of(d.type, d.shape), d.shape, secrets(d), RoomEditor.routes(d.name).size, RoomMarks.of(d.name).isNotEmpty())
        }
        sections = view.sections(rooms)
        total = sections.sumOf { it.rooms.size }
    }

    override fun draw(g: GuiGraphicsExtractor) {
        g.text(font, "§lRoom Editor", winX + 10, winY + 13, -1)
        val top = filters(g)
        val pack = SecretWaypoints.pack ?: return g.centeredText(font, "Loading rooms...", width / 2, height / 2, GREY)
        if (filledAt != WaypointStore.revision) fill()
        val count = "$total room${if (total == 1) "" else "s"}"
        g.text(font, "§7$count", winX + winW - 12 - font.width(count), winY + 13, -1)
        if (total == 0) return g.centeredText(font, if (view.toFix) "No room to fix here. Set a key in Waypoints > Mark Room To Fix" else "No room found", width / 2, height / 2, GREY)
        val x0 = winX + 10
        val w = winW - 24
        val cols = max(1, (w + GAP) / (CARD_W + GAP))
        scrolled(g, x0, top, w, winY + winH - 8 - top) { from ->
            var y = from
            for (s in sections) {
                s.title?.let { title ->
                    g.text(font, "§l$title", x0, y + 3, -1)
                    val after = x0 + font.width("§l$title") + 6
                    g.fill(after, y + 7, x0 + w, y + 8, 0x30FFFFFF)
                    y += TITLE_H
                }
                for ((i, d) in s.rooms.withIndex()) {
                    val cy = y + i / cols * (CARD_H + GAP)
                    if (cy + CARD_H < winY || cy > winY + winH) continue
                    card(g, pack, d, x0 + i % cols * (CARD_W + GAP), cy)
                }
                y += (s.rooms.size + cols - 1) / cols * (CARD_H + GAP) + if (s.title == null) 0 else GAP
            }
            y
        }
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
        chip("Sort: ${view.sort.label}", "What the rooms are ordered by. Size and Type cut the list in titled parts. Click: next. Right click: previous.", y = y1) { back ->
            show(view.copy(sort = RoomSort.entries[(view.sort.ordinal + if (back) -1 else 1).mod(RoomSort.entries.size)]))
        }
        chip(if (view.sort == RoomSort.NAME) (if (view.down) "Z-A" else "A-Z") else if (view.down) "Descending" else "Ascending", "Turns the order round.", y = y1) { show(view.copy(down = !view.down)) }
        if (view != RoomListView()) chip("Reset", "Every room again, by name.", y = y1) { show(RoomListView()) }

        val y2 = y1 + BUTTON_H + 4
        x = winX + 10
        for (c in RoomCategory.entries) chip(c.label, if (c == RoomCategory.ALWAYS) "The rooms every run has: Entrance, Blood and Fairy." else null, c.tags.any { it in view.tags }, y2) { show(view.toggle(c)) }
        x += 8
        chip("Routes: ${view.routes.label}", "Only rooms with a route, or without one. Click: next.", view.routes != RouteFilter.ANY, y2) { back ->
            show(view.copy(routes = RouteFilter.entries[(view.routes.ordinal + if (back) -1 else 1).mod(RouteFilter.entries.size)]))
        }
        chip("To Fix", "Only rooms you marked in a run. The tag goes once their notes are done.", view.toFix, y2) { show(view.copy(toFix = !view.toFix)) }

        val y3 = y2 + BUTTON_H + 4
        val open = RoomCategory.entries.filter { c -> c.tags.size > 1 && c.tags.any { it in view.tags } }
        if (open.isEmpty()) return y3 + 2
        x = winX + 10
        for (c in open) {
            for (t in c.tags) chip(t.label, "Click one to see only it, others to add them.", t in view.tags, y3) { show(view.toggle(t)) }
            x += 8
        }
        return y3 + BUTTON_H + 6
    }

    override fun removed() {
        super.removed()
        ModuleManager.saveModule(RoomEditorModule)
    }

    private fun card(g: GuiGraphicsExtractor, pack: RoomPack, d: RoomDesign, x: Int, y: Int) {
        val hot = area(x, y, CARD_W, CARD_H) { mc.gui.setScreen(RoomScreen(d.name, this)) }
        g.fill(x, y, x + CARD_W, y + CARD_H, if (hot) 0x30FFFFFF else 0x12FFFFFF)
        photo(g, pack, d, x + 4, y + 4, CARD_W - 8, PHOTO_H)
        g.centeredText(font, fit(d.name, CARD_W - 6), x + CARD_W / 2, y + PHOTO_H + 8, -1)
        g.centeredText(font, about(d), x + CARD_W / 2, y + PHOTO_H + 19, GREY)
        val n = RoomEditor.routes(d.name).size
        g.centeredText(font, (if (RoomMarks.of(d.name).isEmpty()) "" else "§6to fix §8| ") + if (n == 0) "§8no route" else "§a$n route${if (n == 1) "" else "s"}", x + CARD_W / 2, y + PHOTO_H + 30, -1)
    }

    private companion object {
        const val CARD_W = 117
        const val PHOTO_H = 62
        const val CARD_H = PHOTO_H + 42
        const val GAP = 6
        const val TITLE_H = 16
    }
}
