package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.map.roomTypeColor
import com.adm.features.impl.dungeon.map.tile.RoomData
import com.adm.features.impl.dungeon.map.tile.RoomType
import com.adm.features.impl.render.ClickGUIModule
import com.engineerclient.dungeonpack.pack.rooms.RoomDesign
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import kotlin.math.max
import kotlin.math.min

// Shared by the Engineer Client menu, the room list and a room's page: window, buttons (what is drawn is what can be clicked), photo, room as on the dungeon map.
abstract class RoomUi(title: String, protected val previous: Screen?) : Screen(Component.literal(title)) {
    private class Hit(val x: Int, val y: Int, val w: Int, val h: Int, val click: (right: Boolean) -> Unit)

    private val hits = ArrayList<Hit>()
    private var clipTop = Int.MIN_VALUE
    private var clipBottom = Int.MAX_VALUE
    private var clipLeft = Int.MIN_VALUE
    private var clipRight = Int.MAX_VALUE
    protected var scroll = 0
    protected var contentH = 0
    protected var viewH = 0
    protected var mouseX = 0
    protected var mouseY = 0
    private var tip: String? = null

    // EC's Click GUI Size, less on a screen too small for the window. width and height are in it too
    private var zoom = 1f

    override fun init() {
        val w = mc.window.guiScaledWidth; val h = mc.window.guiScaledHeight
        zoom = min(ClickGUIModule.clickGuiScale / mc.window.guiScale, min(w / 620f, h / 340f))
        width = (w / zoom).toInt(); height = (h / zoom).toInt()
    }

    private fun local(e: MouseButtonEvent) = MouseButtonEvent(e.x() / zoom, e.y() / zoom, e.buttonInfo())

    protected open val winW get() = min(640, width - 16)
    protected open val winH get() = min(350, height - 16)
    protected val winX get() = (width - winW) / 2
    protected val winY get() = (height - winH) / 2

    protected abstract fun draw(g: GuiGraphicsExtractor)

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        graphics.pose().pushMatrix()
        graphics.pose().scale(zoom, zoom)
        drawAll(graphics, (mouseX / zoom).toInt(), (mouseY / zoom).toInt(), a)
        graphics.pose().popMatrix()
    }

    private fun drawAll(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        hits.clear()
        tip = null
        this.mouseX = mouseX; this.mouseY = mouseY
        graphics.fill(winX, winY, winX + winW, winY + winH, 0xF0121216.toInt())
        graphics.fill(winX, winY, winX + winW, winY + 2, ACCENT)
        draw(graphics)
        super.extractRenderState(graphics, mouseX, mouseY, a)
        tip?.let { t ->
            val lines = font.split(Component.literal(t), 220)
            val w = lines.maxOf { font.width(it) }
            val x = min(mouseX + 8, width - w - 6)
            val y = min(mouseY + 10, height - lines.size * 10 - 6)
            graphics.fill(x - 3, y - 3, x + w + 3, y + lines.size * 10 + 2, 0xF8000000.toInt())
            lines.forEachIndexed { i, l -> graphics.text(font, l, x, y + i * 10, -1) }
        }
    }

    // what is drawn inside scrolls and is only clickable where it shows
    protected fun scrolled(g: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, body: (top: Int) -> Int) {
        viewH = h
        scroll = scroll.coerceIn(0, max(0, contentH - h))
        clipTop = y; clipBottom = y + h; clipLeft = x; clipRight = x + w
        g.enableScissor(x, y, x + w, y + h)
        contentH = body(y - scroll) - (y - scroll)
        g.disableScissor()
        clipTop = Int.MIN_VALUE; clipBottom = Int.MAX_VALUE; clipLeft = Int.MIN_VALUE; clipRight = Int.MAX_VALUE
        if (contentH > h) {
            val thumb = max(20, h * h / contentH)
            val at = y + (h - thumb) * scroll / (contentH - h)
            g.fill(x + w + 2, y, x + w + 5, y + h, 0x18FFFFFF)
            g.fill(x + w + 2, at, x + w + 5, at + thumb, ACCENT)
        }
    }

    protected fun over(x: Int, y: Int, w: Int, h: Int) = mouseX in x until x + w && mouseY in y until y + h && mouseY in clipTop until clipBottom && mouseX in clipLeft until clipRight

    protected fun area(x: Int, y: Int, w: Int, h: Int, about: String? = null, click: (right: Boolean) -> Unit): Boolean {
        hits += Hit(max(x, clipLeft), max(y, clipTop), min(x + w, clipRight) - max(x, clipLeft), min(y + h, clipBottom) - max(y, clipTop), click)
        return over(x, y, w, h).also { if (it) tip = about }
    }

    protected fun button(g: GuiGraphicsExtractor, label: String, x: Int, y: Int, w: Int, about: String? = null, on: Boolean = false, click: (right: Boolean) -> Unit) {
        val hot = area(x, y, w, BUTTON_H, about, click)
        g.fill(x, y, x + w, y + BUTTON_H, if (on) 0x6455AAFF else if (hot) 0x38FFFFFF else 0x18FFFFFF)
        g.centeredText(font, fit(label, w - 4), x + w / 2, y + 4, if (hot || on) -1 else 0xFFD0D0D0.toInt())
    }

    protected fun fit(t: String, w: Int): String = if (font.width(t) <= w) t else font.plainSubstrByWidth(t, w - font.width("...")) + "..."

    protected fun photo(g: GuiGraphicsExtractor, pack: RoomPack, design: RoomDesign, x: Int, y: Int, w: Int, h: Int) {
        picture(g, RoomImages.of(pack, design), x, y, w, h)
    }

    protected fun picture(g: GuiGraphicsExtractor, i: RoomImages.Image?, x: Int, y: Int, w: Int, h: Int) {
        if (i == null) return g.centeredText(font, "§8...", x + w / 2, y + h / 2 - 4, -1)
        val k = min(w.toFloat() / i.w, h.toFloat() / i.h)
        val dw = (i.w * k).toInt(); val dh = (i.h * k).toInt()
        g.blit(RenderPipelines.GUI_TEXTURED, i.id, x + (w - dw) / 2, y + (h - dh) / 2, 0f, 0f, dw, dh, dw, dh)
    }

    // The room as the dungeon map draws it (its colours), doors as stubs; entry = the door this card is about.
    protected fun roomOnMap(g: GuiGraphicsExtractor, design: RoomDesign, doors: List<RoomDoor>, entry: RoomDoor?, x: Int, y: Int, size: Int) {
        val nx = design.tiles.maxOf { it.x } + 1; val nz = design.tiles.maxOf { it.z } + 1
        val cell = min(20, size / max(nx, nz) - 2)
        val gap = max(2, cell / 5)
        val s = cell - gap
        val ox = x + (size - nx * cell + gap) / 2; val oy = y + (size - nz * cell + gap) / 2
        val color = roomTypeColor(data(design)?.type ?: RoomType.NORMAL).rgba
        for (t in design.tiles) {
            val px = ox + t.x * cell; val py = oy + t.z * cell
            val east = design.tiles.any { it.x == t.x + 1 && it.z == t.z }; val south = design.tiles.any { it.x == t.x && it.z == t.z + 1 }
            g.fill(px, py, px + s + (if (east) gap else 0), py + s, color)
            if (south) g.fill(px, py + s, px + s, py + cell, color)
            if (east && south && design.tiles.any { it.x == t.x + 1 && it.z == t.z + 1 }) g.fill(px + s, py + s, px + cell, py + cell, color)
        }
        for (d in doors) {
            val mine = d == entry
            val long = if (mine) gap + 2 else gap
            val half = max(1, if (mine) s / 4 else s / 6)
            val px = ox + d.tile.x * cell; val py = oy + d.tile.z * cell; val mid = s / 2
            val c = if (mine) GREEN else 0xFF8A8A8A.toInt()
            when (d.side) {
                'N' -> g.fill(px + mid - half, py - long, px + mid + half, py + (if (mine) 2 else 0), c)
                'S' -> g.fill(px + mid - half, py + s - (if (mine) 2 else 0), px + mid + half, py + s + long, c)
                'W' -> g.fill(px - long, py + mid - half, px + (if (mine) 2 else 0), py + mid + half, c)
                else -> g.fill(px + s - (if (mine) 2 else 0), py + mid - half, px + s + long, py + mid + half, c)
            }
        }
    }

    protected fun data(design: RoomDesign): RoomData? = design.baseCores.firstNotNullOfOrNull { RoomData.getRoomData(it) }

    protected fun secrets(design: RoomDesign): Int = data(design)?.maxSecrets ?: design.secrets.size

    protected fun about(design: RoomDesign): String {
        val n = secrets(design)
        return "${design.shape} · $n secret${if (n == 1) "" else "s"}"
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean = super.mouseReleased(local(event))
    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean = super.mouseDragged(local(event), dx / zoom, dy / zoom)

    override fun mouseClicked(e: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val event = local(e)
        if (super.mouseClicked(event, doubleClick)) return true
        val right = event.button() == InputConstants.MOUSE_BUTTON_RIGHT
        if (!right && event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val mx = event.x().toInt(); val my = event.y().toInt()
        val hit = hits.lastOrNull { mx in it.x until it.x + it.w && my in it.y until it.y + it.h } ?: return false
        hit.click(right)
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontal: Double, vertical: Double): Boolean {
        scroll = (scroll - (vertical * 30).toInt()).coerceIn(0, max(0, contentH - viewH))
        return true
    }

    override fun isPauseScreen() = false
    override fun onClose() { mc.gui.setScreen(previous) }

    override fun removed() {
        super.removed()
        // not execute, which runs at once: this is still the screen then
        mc.schedule { if (mc.gui.screen() !is RoomUi) RoomImages.clear() }
    }

    protected companion object {
        const val BUTTON_H = 16
        const val ACCENT = 0xFF55AAFF.toInt()
        const val GREEN = 0xFF55FF55.toInt()
        const val GREY = 0xFFA0A0A0.toInt()
    }
}
