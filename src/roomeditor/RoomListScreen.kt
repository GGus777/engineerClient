package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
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
    private enum class Show(val label: String) { ALL("All Rooms"), WITH("With Routes"), WITHOUT("Without Routes"), TO_FIX("To Fix") }

    private var search = ""
    private var show = Show.ALL
    private var rooms: List<RoomDesign> = emptyList()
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

    private fun fill() {
        val pack = SecretWaypoints.pack ?: return
        filledAt = WaypointStore.revision
        rooms = pack.designs.distinctBy { it.name }.sortedBy { it.name }.filter { d ->
            d.name.contains(search.trim(), ignoreCase = true) && when (show) {
                Show.ALL -> true
                Show.WITH -> RoomEditor.routes(d.name).isNotEmpty()
                Show.WITHOUT -> RoomEditor.routes(d.name).isEmpty()
                Show.TO_FIX -> RoomMarks.of(d.name).isNotEmpty()
            }
        }
    }

    override fun draw(g: GuiGraphicsExtractor) {
        g.text(font, "§lRoom Editor", winX + 10, winY + 13, -1)
        button(g, show.label, winX + 246, winY + 9, 90, "Which rooms are listed. Click: next.") { show = Show.entries[(show.ordinal + 1) % Show.entries.size]; scroll = 0; fill() }
        val pack = SecretWaypoints.pack ?: return g.centeredText(font, "Loading rooms...", width / 2, height / 2, GREY)
        if (filledAt != WaypointStore.revision) fill()
        g.text(font, "§7${rooms.size} rooms", winX + winW - 12 - font.width("${rooms.size} rooms"), winY + 13, -1)
        if (rooms.isEmpty()) return g.centeredText(font, if (show == Show.TO_FIX) "No room marked. Set a key in Waypoints > Mark Room To Fix" else "No room found", width / 2, height / 2, GREY)
        val x0 = winX + 10
        val cols = max(1, (winW - 20) / (CARD_W + GAP))
        scrolled(g, x0, winY + 32, winW - 24, winH - 40) { top ->
            for ((i, d) in rooms.withIndex()) {
                val y = top + i / cols * (CARD_H + GAP)
                if (y + CARD_H < winY || y > winY + winH) continue
                card(g, pack, d, x0 + i % cols * (CARD_W + GAP), y)
            }
            top + (rooms.size + cols - 1) / cols * (CARD_H + GAP)
        }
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
    }
}
