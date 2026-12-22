package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.clickgui.settings.impl.label
import com.adm.features.ModuleManager
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointView
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.utils.Color
import com.engineerclient.EngineerClient
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import kotlin.math.sqrt

// One waypoint of the edit pack: everything it holds. Each click is saved at once, the text when the page closes.
class WaypointScreen(private val room: DungeonRoom, private val list: MutableList<DungeonWaypoint>, private var w: DungeonWaypoint) : RoomUi("Waypoint", null) {
    override val winW get() = 440
    override val winH get() = if (RoomEditor.editing) 286 + 2 * ROW else 286

    private var text = w.title.orEmpty()
    private var newType = ""
    private var gone = false
    private var sure = false
    // the step it was before it lost its number here
    private var place: Int? = null
    private val firstColor = w.color.rgba
    private var nameBox: EditBox? = null

    override fun init() {
        super.init()
        val box = EditBox(font, rx, winY + 40, RIGHT_W, 16, Component.literal("Text"))
        box.setMaxLength(256)
        box.setHint(Component.literal("§8Text shown in the world"))
        box.value = text
        box.setResponder { text = it }
        addRenderableWidget(box)
        val name = EditBox(font, winX + 10, winY + winH - 26, LEFT_W - 44, 16, Component.literal("New type"))
        name.setMaxLength(24)
        name.setHint(Component.literal("§8New type"))
        name.value = newType
        name.setResponder { newType = it }
        addRenderableWidget(name)
        nameBox = name
    }

    private val rx get() = winX + 10 + LEFT_W + 14

    // the pack may have been read again or switched meanwhile
    private fun index(): Int = if (gone || WaypointStore.editable(room) !== list) -1 else list.indexOfFirst { it === w }

    private fun lost() {
        gone = true
        EngineerClient.msg("§cYour waypoints changed meanwhile, open this one again.")
        onClose()
    }

    private fun change(to: (DungeonWaypoint) -> DungeonWaypoint) {
        val i = index()
        if (i < 0) return lost()
        sure = false
        w = to(w)
        list[i] = w
        WaypointStore.roomEdited(room)
    }

    // RouteRules puts changed copies in the same places
    private fun reorder(rule: () -> Boolean) {
        val i = index()
        if (i < 0) return lost()
        sure = false
        if (!rule()) return
        w = list[i]
        WaypointStore.roomEdited(room)
    }

    private fun setNumbered(on: Boolean) {
        w.order?.let { place = it }
        reorder { RouteRules.setNumbered(list, w, on, place) }
    }

    private fun setType(type: WaypointType, custom: CustomType? = null) {
        if (index() < 0) return lost()
        val was = DungeonWaypoints.numbered(w.type, w.custom)
        val now = custom?.numbered ?: WaypointRules.numbered(type)
        // the next one placed is of this type too
        DungeonWaypoints.nextType(type)
        if (custom != null) { DungeonWaypoints.nextCustom = custom.name; DungeonWaypoints.color = Color(custom.rgba); DungeonWaypoints.filled = custom.filled }
        if (type == (w.type ?: WaypointType.NONE) && custom?.name == w.custom) return
        // one change to undo, the number with it
        val made = w.copy(type = type.takeIf { t -> t != WaypointType.NONE }, custom = custom?.name, color = DungeonWaypoints.color.copy(),
            filled = custom?.filled ?: w.filled, secretKind = w.secretKind.takeIf { type == WaypointType.SECRET })
        list[index()] = made
        w = made
        sure = false
        // else the player's own choice stays; a walk point is nothing off the line
        if (was != now || type == WaypointType.WALK) {
            val i = index()
            w.order?.let { place = it }
            RouteRules.setNumbered(list, w, now, place)
            w = list[i]
        }
        WaypointStore.roomEdited(room)
    }

    override fun draw(g: GuiGraphicsExtractor) {
        g.text(font, fit("§lWaypoint §r§7${WaypointRules.typeName(w)}", LEFT_W), winX + 10, winY + 10, -1)
        scrolled(g, winX + 10, winY + 26, LEFT_W, winH - 58) { top -> types(g, winX + 10, top) }
        button(g, "Add", winX + 10 + LEFT_W - 40, winY + winH - 26, 40, "Makes a type with this name, and this waypoint's color, fill and numbering.") { addType() }
        details(g)
    }

    private fun types(g: GuiGraphicsExtractor, x: Int, top: Int): Int {
        val half = (LEFT_W - 4) / 2
        var y = top
        fun cell(i: Int, label: String, about: String?, on: Boolean, click: (Boolean) -> Unit) {
            button(g, label, x + i % 2 * (half + 4), y, half, about, on, click)
            if (i % 2 == 1) y += ROW
        }
        val own = w.custom
        WaypointType.entries.forEachIndexed { i, t -> cell(i, t.label, ABOUT[t], own == null && t == (w.type ?: WaypointType.NONE)) { setType(t) } }
        if (WaypointType.entries.size % 2 == 1) y += ROW
        val customs = DungeonWaypoints.customTypes.value.toList()
        if (customs.isEmpty()) return y
        g.text(font, "§7Your types", x, y + 5, -1)
        y += ROW
        customs.forEachIndexed { i, t -> cell(i, t.name, "${t.name}. Right click: takes the type off this list. Waypoints that have it keep it.", own == t.name) { right -> if (right) dropType(t) else setType(WaypointType.NONE, t) } }
        return if (customs.size % 2 == 1) y + ROW else y
    }

    private fun addType() {
        val name = newType.trim()
        if (name.isEmpty()) return
        val types = DungeonWaypoints.customTypes
        val made = CustomType(name, w.color.rgba, w.filled, if (w.route != null) w.order != null else DungeonWaypoints.numbered(w.type, w.custom))
        types.value.removeAll { it.name.equals(name, true) }
        types.value.add(made)
        types.markChanged()
        newType = ""
        setType(WaypointType.NONE, made)
        if (!gone) rebuildWidgets()
    }

    private fun dropType(t: CustomType) {
        DungeonWaypoints.customTypes.value.remove(t)
        DungeonWaypoints.customTypes.markChanged()
        if (DungeonWaypoints.nextCustom == t.name) DungeonWaypoints.nextType(WaypointType.NONE)
    }

    private fun details(g: GuiGraphicsExtractor) {
        val half = (RIGHT_W - 4) / 2
        val x2 = rx + half + 4
        var y = winY + 10
        val p = w.blockPos
        g.text(font, fit(w.route?.let { "§7Route §f$it" } ?: "§7Always shown", RIGHT_W), rx, y, -1)
        val step = WaypointRules.numbers(list)[w]?.let { "§7Step §b$it§8, in" } ?: "§8In"
        g.text(font, "$step the room: ${p.x}, ${p.y}, ${p.z}", rx, y + 12, -1)
        // the text box
        y = winY + 60
        toggle(g, "Show Text", w.hideText != true, rx, y, half, "Off: only the number is shown, the text stays saved.") { change { it.copy(hideText = if (it.hideText == true) null else true) } }
        toggle(g, "Long", w.long == true, x2, y, half, "Goes with Hide Long Secrets. So do the waypoints linked to it.") { change { it.copy(long = if (it.long == true) null else true) } }
        y += ROW
        if (w.route != null) {
            val walk = w.type == WaypointType.WALK
            toggle(g, if (walk) "On the Line" else "Numbered", w.order != null, rx, y, half, if (walk) "Off: the route's line doesn't pass by it." else "Off: shown with the route, but no step of it: no number, no line.") { setNumbered(w.order == null) }
            if (w.order != null) {
                button(g, "Earlier", x2, y, half / 2 - 1, "One place earlier in the route. Walk points count too.") { reorder { RouteRules.move(list, w, -1) } }
                button(g, "Later", x2 + half / 2 + 1, y, half - half / 2 - 1, "One place later in the route. Walk points count too.") { reorder { RouteRules.move(list, w, 1) } }
            }
        } else g.text(font, "§8Numbers need a route", rx, y + 4, -1)
        y += ROW
        link(g, y)
        y += ROW
        toggle(g, "Filled", w.filled, rx, y, half, null) { change { it.copy(filled = !it.filled) } }
        toggle(g, "Through Walls", !w.depth, x2, y, half, null) { change { it.copy(depth = !it.depth) } }
        y += ROW + 2
        y += colors(g, y)
        if (w.isSecret) {
            g.text(font, "§7Kind of secret", rx, y + 4, -1)
            y += 16
            val third = (RIGHT_W - 8) / 3
            SecretKind.entries.forEachIndexed { i, k ->
                button(g, k.label, rx + i % 3 * (third + 4), y + i / 3 * ROW, third, "Goes away when you take this kind of secret here. None chosen: any kind.", on = w.secretKind == k) { change { it.copy(secretKind = if (it.secretKind == k) null else k) } }
            }
        }
        if (RoomEditor.editing) {
            val y3 = winY + winH - 26 - ROW
            button(g, "Move", rx, y3, half, "Then middle click its new place. Text, link and number stay.") { leaveFor { RoomEditor.moving = w } }
            if (w.order != null && w.route == RoomEditor.route) button(g, "Test From Here", rx, y3 - ROW, RIGHT_W, "Tries the route from this step, or from the last place before it you stand on. Secrets before it count as taken. Key: ${RoomEditor.keyName(RoomEditorModule.testFromKey)}") { leaveFor { RoomEditor.testFrom(w) } }
            if (w.order != null && w.route == RoomEditor.route) button(g, "Insert After", x2, y3, half, "The next steps you place go right after this one. Key: ${RoomEditor.keyName(RoomEditorModule.insertKey)}") {
                leaveFor { RoomEditor.insertAfter(room.data?.name ?: return@leaveFor, list, w) }
            }
        }
        val bottom = winY + winH - 26
        button(g, if (sure) "§cSure?" else "§cDelete", rx, bottom, half) {
            if (!sure) { sure = true; return@button }
            if (index() < 0) return@button lost()
            gone = true
            RoomEditor.removeStep(room.data?.name ?: return@button, list, w)
            WaypointStore.roomEdited(room)
            onClose()
        }
        button(g, "Done", x2, bottom, half) { onClose() }
    }

    // the text is saved first: that makes a new w
    private fun leaveFor(then: () -> Unit) {
        if (index() < 0) return lost()
        saveText()
        then()
        onClose()
    }

    private fun toggle(g: GuiGraphicsExtractor, label: String, on: Boolean, x: Int, y: Int, w: Int, about: String?, click: () -> Unit) =
        button(g, "$label: ${if (on) "§aOn" else "§7Off"}", x, y, w, about) { click() }

    private fun link(g: GuiGraphicsExtractor, y: Int) {
        val secrets = WaypointView.active(room).filter { it.isSecret && it.blockPos != w.blockPos }.distinctBy { it.blockPos }.sortedBy { it.blockPos.distSqr(w.blockPos) }
        val now = secrets.firstOrNull { it.blockPos == w.link }
        val label = if (w.link == null) "§7None" else now?.let { s -> "§f" + fit(s.title ?: WaypointRules.typeName(s), 70) + " §8${sqrt(s.blockPos.distSqr(w.blockPos)).toInt()} blocks" + (if (s.long == true) " §7long" else "") } ?: "§8not shown here"
        button(g, "Linked Secret: $label", rx, y, RIGHT_W, "Goes away with this secret waypoint: when it is taken, or hidden as a long one. Click: next, nearest first. Right click: previous.", on = now != null) { back ->
            val choices = listOf(null) + secrets.map { it.blockPos }
            val to = choices[(choices.indexOf(w.link).coerceAtLeast(0) + (if (back) -1 else 1)).mod(choices.size)]
            change { it.copy(link = to) }
        }
    }

    // two rows at most; returns their height
    private fun colors(g: GuiGraphicsExtractor, top: Int): Int {
        val row = RIGHT_W / 18
        val all = (WaypointType.entries.map { DungeonWaypoints.colorOf(it).rgba } + firstColor + DungeonWaypoints.customTypes.value.map { it.rgba }).distinct().take(row * 2)
        all.forEachIndexed { i, c ->
            val x = rx + i % row * 18
            val y = top + i / row * 18
            val hot = area(x, y, 14, 14, "This color. The ones here are its first one and your types' (Waypoints > Edit Mode Settings).") { change { it.copy(color = Color(c)) } }
            g.fill(x, y, x + 14, y + 14, if (c == w.color.rgba) -1 else if (hot) 0x80FFFFFF.toInt() else 0x30FFFFFF)
            g.fill(x + 2, y + 2, x + 12, y + 12, c or 0xFF000000.toInt())
        }
        return (all.size + row - 1) / row * 18
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key == InputConstants.KEY_RETURN || event.key == InputConstants.KEY_NUMPADENTER) { if (nameBox?.isFocused == true && newType.isNotBlank()) addType() else onClose(); return true }
        return super.keyPressed(event)
    }

    override fun removed() {
        saveText()
        super.removed()
        ModuleManager.saveConfigurations()
    }

    private fun saveText() {
        if (gone || text == w.title.orEmpty()) return
        if (index() < 0) return EngineerClient.msg("§cYour waypoints changed meanwhile, the text was not saved.")
        change { it.copy(title = text.trim().ifEmpty { null }) }
        text = w.title.orEmpty()
    }

    private companion object {
        const val LEFT_W = 172
        const val RIGHT_W = 234
        const val ROW = 19
        val ABOUT = mapOf(
            WaypointType.SECRET to "Goes away once the secret is taken.",
            WaypointType.ETHERWARP to "Goes away once you land on it.",
            WaypointType.TP to "A plain teleport (no etherwarp).",
            WaypointType.BREAKWARP to "An etherwarp through a block you break first. Goes away once you land on it.",
            WaypointType.BREAK to "A block to break with the Dungeonbreaker, and no more: to etherwarp through it, take Breakwarp.",
            WaypointType.SUPERBOOM to "A wall or block to blow up with Superboom TNT.",
            WaypointType.CRYPT to "A crypt to blow open.",
            WaypointType.PRINCE to "Not numbered unless you turn it on.",
            WaypointType.BAT_KILL to "Where to kill a nearby bat from (Hyperion, Spirit Sceptre, spray). Link it to the bat's secret.",
            WaypointType.WALK to "A place to walk through. The route's line passes by it, without a number.",
        )
    }
}
