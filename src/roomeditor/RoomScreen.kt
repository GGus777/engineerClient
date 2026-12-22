package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.ModuleManager
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.TextPromptScreen
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.engineerclient.EngineerClient
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.engineerclient.p3sim.Fight
import com.engineerclient.p3sim.P3Sim
import com.engineerclient.p3sim.Sim
import com.engineerclient.p3sim.SimServer
import com.engineerclient.p3sim.SimWorld
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import kotlin.math.max

// One room: photo and facts, its routes, and every door you can come in by with the route it shows.
class RoomScreen(private val room: String, previous: Screen?) : RoomUi(room, previous) {
    private var builds = false
    private var deleting: String? = null

    private val here get() = RoomEditor.plan?.name == room

    override fun init() { if (WaypointStore.editable(room) == null) WaypointStore.reloadIfChanged() }

    override fun draw(g: GuiGraphicsExtractor) {
        val pack = SecretWaypoints.pack ?: return g.centeredText(font, "Loading rooms...", width / 2, height / 2, GREY)
        val design = pack.designsByName(room).firstOrNull() ?: return g.centeredText(font, "No such room: $room", width / 2, height / 2, GREY)
        val x = winX + 10
        val y = winY + 10
        photo(g, pack, design, x, y, LEFT_W, 107)
        if (here) button(g, "New Photo", x + LEFT_W - 60, y, 60, "Takes the room's photo from where you stand and look.") { mc.gui.setScreen(null); RoomPhotos.retake(room) }
        g.centeredText(font, "§l$room", x + LEFT_W / 2, y + 126, -1)
        g.centeredText(font, about(design), x + LEFT_W / 2, y + 138, GREY)
        g.centeredText(font, "§8Pack: ${fit(DungeonWaypoints.editPackId, LEFT_W - 40)}", x + LEFT_W / 2, y + 150, -1)
        left(g, x)

        val rx = x + LEFT_W + 12
        val rw = winX + winW - 14 - rx
        if (WaypointStore.editable(room) == null) return g.centeredText(font, "Loading waypoints...", rx + rw / 2, height / 2, GREY)
        scrolled(g, rx, winY + 10, rw, winH - 20) { top -> doors(g, pack, rx, routes(g, pack, rx, top, rw) + 10, rw) }
    }

    private fun left(g: GuiGraphicsExtractor, x: Int) {
        val half = (LEFT_W - 4) / 2
        var y = winY + winH - 10 - BUTTON_H
        button(g, "All Rooms", x, y, half) { mc.gui.setScreen(previous as? RoomListScreen ?: RoomListScreen(previous)) }
        if (RoomEditor.active) button(g, "Back To ADS", x + half + 4, y, half, "Leaves the editor for the boss simulator.") { mc.gui.setScreen(null); SimWorld.rebuild(null) }
        y -= BUTTON_H + 4
        button(g, "Mobs: ${onOff(P3Sim.roomMobs.value)}", x, y, half, "The room's usual mobs, standing still where one real run had them.") { RoomEditor.toggleMobs() }
        button(g, "All Doors: ${onOff(P3Sim.roomAllDoors.value)}", x + half + 4, y, half, "On: every door of the room is open. Off: only the one you come in by. Counts from the next time a room is opened.") { P3Sim.roomAllDoors.value = !P3Sim.roomAllDoors.value }
        y -= BUTTON_H + 4
        val speed = P3Sim.speedS.value
        button(g, "-", x, y, 20) { speed(speed - if (it) 100 else 10) }
        g.centeredText(font, "Speed $speed", x + LEFT_W / 2, y + 4, -1)
        button(g, "+", x + LEFT_W - 20, y, 20, "Your speed in a test, the ADS one. Right click: 100 at once.") { speed(speed + if (it) 100 else 10) }
        if (!here) return
        y -= BUTTON_H + 4
        button(g, if (RoomEditor.testing) "§eBack To Editing" else "§aTry The Route", x, y, LEFT_W, "Survival from the door, with your ADS items and speed. Key: ${P3Sim.roomTestKey.value.displayName.string}") {
            mc.gui.setScreen(null)
            RoomEditor.toggleTest()
        }
    }

    private fun onOff(on: Boolean) = if (on) "§aOn" else "§7Off"

    private fun speed(to: Int) {
        P3Sim.speedS.value = to.coerceIn(100, 750)
        SimServer.run("room speed") { SimServer.player?.let { p -> Sim.asPlayer(p) { Fight.applySpeed(p) } } }
    }

    private fun routes(g: GuiGraphicsExtractor, pack: RoomPack, x: Int, top: Int, w: Int): Int {
        val list = WaypointStore.editable(room)!!
        var y = top
        g.text(font, "§lRoutes", x, y + 4, -1)
        button(g, "+ New Route", x + w - 80, y, 80, "Names a route, then opens the room to place its steps.") { ask("New Route") { name -> RoomEditor.newRoute(room, name); edit(pack, name) } }
        y += BUTTON_H + 4
        val fallback = RouteRules.fallback(list)
        for (name in RoomEditor.routes(room)) {
            val steps = list.count { it.route == name }
            val on = here && RoomEditor.route == name
            g.fill(x, y, x + w, y + BUTTON_H, if (on) 0x3055FF55 else 0x0CFFFFFF)
            g.text(font, fit(name, w - 210) + " §8$steps step${if (steps == 1) "" else "s"}", x + 5, y + 4, if (on) GREEN else -1)
            button(g, if (on) "§aEditing" else "Edit", x + w - 134, y, 48, "Clicks in the room place steps of this route.") { edit(pack, name) }
            if (steps > 0) button(g, "Default", x + w - 82, y, 48, "The route of every door without one of its own.", on = name == fallback) { RouteRules.setFallback(list, name); WaypointStore.roomEdited(room) }
            button(g, if (deleting == name) "§cSure?" else "§cX", x + w - 30, y, 30, "Deletes the route and its $steps steps.") {
                if (deleting != name) { deleting = name; return@button }
                deleting = null
                RoomEditor.forgetDraft(room, name)
                if (list.removeIf { it.route == name }) WaypointStore.roomEdited(room)
                if (RoomEditor.route == name) RoomEditor.route = null
            }
            y += BUTTON_H + 2
        }
        val shared = list.count { it.route == null }
        val on = here && RoomEditor.route == null
        g.fill(x, y, x + w, y + BUTTON_H, if (on) 0x3055FF55 else 0x0CFFFFFF)
        g.text(font, "§7Always Shown §8$shared waypoint${if (shared == 1) "" else "s"}", x + 5, y + 4, -1)
        button(g, if (on) "§aEditing" else "Edit", x + w - 134, y, 48, "Clicks in the room place waypoints every route shows.") { edit(pack, null) }
        if (shared > 0) button(g, "To Route", x + w - 82, y, 82, "Makes one route of these $shared waypoints, in the order they were placed.") {
            ask("Route Name") { name -> WaypointStore.editable(room)?.let { RoomEditor.adopt(room, it, name); WaypointStore.roomEdited(room) }; mc.gui.setScreen(this) }
        }
        return y + BUTTON_H
    }

    private fun doors(g: GuiGraphicsExtractor, pack: RoomPack, x: Int, top: Int, w: Int): Int {
        val list = WaypointStore.editable(room)!!
        val all = RoomVariants.variants(pack, room)
        val several = !all.first().single
        val byBuild = builds && several
        g.text(font, if (byBuild) "§lDoors, By Build" else "§lDoors", x, top + 4, -1)
        if (several) button(g, if (byBuild) "One Card Per Door" else "Show Builds", x + w - 100, top, 100, "This room comes in ${RoomVariants.versions(pack, room).size} builds. Give one its own route here; the others use their door's.") { builds = !builds; scroll = 0 }
        val shown = if (byBuild) all else all.distinctBy { it.door.key }
        val names = RoomEditor.routes(room)
        val fallback = RouteRules.fallback(list)
        val cols = max(1, (w + GAP) / (CARD_W + GAP))
        val y0 = top + BUTTON_H + 5
        for ((i, v) in shown.withIndex()) {
            val cx = x + i % cols * (CARD_W + GAP)
            val cy = y0 + i / cols * (CARD_H + GAP)
            val design = pack.design(v.version.design) ?: continue
            val key = if (byBuild) v.key else v.door.key
            val now = here && RoomEditor.plan?.variant?.let { it.door == v.door && (!byBuild || it.version == v.version) } == true
            g.fill(cx, cy, cx + CARD_W, cy + CARD_H, if (now) 0x3055FF55 else 0x12FFFFFF)
            val own = RoomEditor.assigned(room, key)
            val viaDoor = if (byBuild) RoomEditor.assigned(room, v.door.key) else null
            val hot = area(cx, cy, CARD_W, CARD_H - BUTTON_H - 4, "Opens the room from this door.") { RoomEditor.open(room, v, own ?: viaDoor ?: fallback) }
            if (hot) g.fill(cx, cy, cx + CARD_W, cy + CARD_H - BUTTON_H - 4, 0x18FFFFFF)
            roomOnMap(g, design, RoomVariants.doors(design), v.door, cx + (CARD_W - MAP) / 2, cy + 3, MAP)
            g.centeredText(font, fit(RoomVariants.label(design, v.door), CARD_W - 4), cx + CARD_W / 2, cy + MAP + 6, -1)
            if (byBuild) g.centeredText(font, "§8build ${RoomVariants.versions(pack, room).indexOf(v.version) + 1}", cx + CARD_W / 2, cy + MAP + 16, -1)
            val label = own ?: viaDoor?.let { "§7$it (door)" } ?: "§7Default" + (fallback?.let { ": $it" } ?: "")
            button(g, label, cx + 3, cy + CARD_H - BUTTON_H - 3, CARD_W - 6, "The route shown when you come in here. Click: next route. Right click: previous.", on = own != null) { back ->
                if (names.isEmpty()) return@button
                val choices = listOf<String?>(null) + names
                RoomEditor.assign(room, key, choices[(choices.indexOf(own) + (if (back) -1 else 1)).mod(choices.size)])
            }
        }
        return y0 + (shown.size + cols - 1) / cols * (CARD_H + GAP)
    }

    private fun edit(pack: RoomPack, route: String?) {
        mc.gui.setScreen(null)
        if (here) { RoomEditor.route = route; return }
        val all = RoomVariants.variants(pack, room)
        // from a door that shows this route, if one does
        RoomEditor.open(room, all.firstOrNull { route != null && (RoomEditor.assigned(room, it.key) ?: RoomEditor.assigned(room, it.door.key)) == route } ?: all.first(), route)
    }

    private fun ask(title: String, then: (String) -> Unit) {
        mc.gui.setScreen(TextPromptScreen(title, { mc.gui.setScreen(this) }) { text ->
            val name = text.trim()
            // a route without steps may take the shared waypoints
            val taken = WaypointStore.editable(room)?.any { it.route == name } == true
            if (taken) EngineerClient.msg("§cThis room already has a route named $name.")
            if (name.isEmpty() || taken) mc.gui.setScreen(this) else then(name)
        })
    }

    override fun removed() {
        super.removed()
        ModuleManager.saveConfigurations()
    }

    private companion object {
        const val LEFT_W = 190
        const val CARD_W = 92
        const val MAP = 58
        const val CARD_H = MAP + 48
        const val GAP = 6
    }
}
