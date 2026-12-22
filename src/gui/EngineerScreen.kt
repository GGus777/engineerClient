package com.engineerclient.gui

import com.engineerclient.EngineerClient.mc
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.dungeonpack.pack.rooms.RoomDesign
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.engineerclient.p3sim.P3Sim
import com.engineerclient.p3sim.SimWorld
import com.engineerclient.roomeditor.RoomImages
import com.engineerclient.roomeditor.RoomListScreen
import com.engineerclient.roomeditor.RoomPhotos
import com.engineerclient.roomeditor.RoomUi
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import kotlin.math.min

/** The title screen's Engineer Client button: what can be played without a server, a card each, looking like the Room Editor's pages. */
class EngineerScreen(previous: Screen?) : RoomUi("Engineer Client", previous) {
    override val winH get() = min(TOP + CARD_H + 10, height - 16)

    private var pack: RoomPack? = null
    private var rooms: List<RoomDesign> = emptyList()

    override fun draw(g: GuiGraphicsExtractor) {
        g.text(font, "§lEngineer Client", winX + 10, winY + 12, -1)
        val now = SecretWaypoints.pack
        if (now != null && now !== pack) {
            pack = now
            // rooms you have a photo of first
            rooms = now.designs.distinctBy { it.name }.sortedWith(compareBy({ RoomPhotos.file(it.name) == null }, { it.name }))
        }
        val w = (winW - 20 - 2 * GAP) / 3
        val x = winX + 10
        val y = winY + TOP
        card(g, x, y, w, "ADS", P3Sim.FULL_NAME, "The F7 boss, alone or with your party.", { px, py, pw -> ads(g, px, py, pw) }) { SimWorld.open() }
        card(g, x + w + GAP, y, w, "Room Editor", if (rooms.isEmpty()) "Loading rooms..." else "${rooms.size} rooms", "Create and edit the routes of any dungeon room.", { px, py, pw -> room(g, 0, px, py, pw) }) { mc.gui.setScreen(RoomListScreen(this)) }
        card(g, x + 2 * (w + GAP), y, w, "Clear Practice", "Coming soon", "Run your routes like in a real dungeon.", { px, py, pw -> room(g, 1, px, py, pw) }, null)
    }

    // open null = not there yet
    private fun card(g: GuiGraphicsExtractor, x: Int, y: Int, w: Int, name: String, facts: String, about: String, picture: (Int, Int, Int) -> Unit, open: (() -> Unit)?) {
        val hot = open != null && area(x, y, w, CARD_H) { open() }
        g.fill(x, y, x + w, y + CARD_H, if (hot) 0x30FFFFFF else 0x12FFFFFF)
        picture(x + 4, y + 4, w - 8)
        if (open == null) g.fill(x + 4, y + 4, x + w - 4, y + 4 + PHOTO_H, 0xB0121216.toInt())
        if (hot) g.fill(x, y + CARD_H - 2, x + w, y + CARD_H, ACCENT)
        val mid = x + w / 2
        g.centeredText(font, "§l$name", mid, y + PHOTO_H + 11, if (open == null) GREY else -1)
        g.centeredText(font, fit(facts, w - 8), mid, y + PHOTO_H + 24, if (open == null) GREY else ACCENT)
        for ((i, line) in font.split(Component.literal(about), w - 16).take(2).withIndex()) g.text(font, line, mid - font.width(line) / 2, y + PHOTO_H + 40 + i * 10, GREY)
    }

    // the arena's photo once you have been there; its menu's star till then (the bare texture: there may be no items before a world)
    private fun ads(g: GuiGraphicsExtractor, x: Int, y: Int, w: Int) {
        if (RoomPhotos.file(RoomPhotos.ADS) != null) return picture(g, RoomImages.photo(RoomPhotos.ADS), x, y, w, PHOTO_H)
        g.fill(x, y, x + w, y + PHOTO_H, 0x30000000)
        g.blit(RenderPipelines.GUI_TEXTURED, STAR, x + w / 2 - 24, y + PHOTO_H / 2 - 24, 0f, 0f, 48, 48, 48, 48)
    }

    private fun room(g: GuiGraphicsExtractor, i: Int, x: Int, y: Int, w: Int) {
        photo(g, pack ?: return, rooms.getOrNull(i) ?: return, x, y, w, PHOTO_H)
    }

    private companion object {
        val STAR: Identifier = Identifier.withDefaultNamespace("textures/item/nether_star.png")
        const val TOP = 32
        const val PHOTO_H = 108
        const val CARD_H = PHOTO_H + 66
        const val GAP = 6
    }
}
