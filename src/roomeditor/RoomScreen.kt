package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.adm.features.ModuleManager
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointStore
import com.engineerclient.EngineerClient
import com.engineerclient.dungeon.SecretWaypoints
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.engineerclient.p3sim.Fight
import com.engineerclient.p3sim.Sim
import com.engineerclient.p3sim.SimServer
import com.engineerclient.p3sim.SimWorld
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import kotlin.math.max

// One room: photo and facts, its routes, and every door you can come in by with the route it shows.
class RoomScreen(private val room: String, previous: Screen?) : RoomUi(room, previous) {
    private var builds = false
    private var deleting: String? = null

    private val here get() = RoomEditor.plan?.name == room

    // asking for a route's name, over the rest
    // fresh = no route may have it yet
    private class Naming(val title: String, var typed: String = "", val fresh: Boolean = false, val then: (String) -> Unit)
    private var naming: Naming? = null

    override fun init() {
        super.init()
        if (WaypointStore.editable(room) == null) WaypointStore.reloadIfChanged()
        val n = naming ?: return
        val box = EditBox(font, width / 2 - 100, height / 2 - 12, 200, 16, Component.literal(n.title))
        box.setMaxLength(32)
        box.value = n.typed
        box.setResponder { n.typed = it }
        addRenderableWidget(box)
        setInitialFocus(box)
    }

    override fun draw(g: GuiGraphicsExtractor) {
        naming?.let { n ->
            g.centeredText(font, "§l${n.title}", width / 2, height / 2 - 30, -1)
            button(g, "Done", width / 2 - 100, height / 2 + 12, 98) { named() }
            button(g, "Cancel", width / 2 + 2, height / 2 + 12, 98) { ask(null) }
            return
        }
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
        scrolled(g, rx, winY + 10, rw, winH - 20) { top ->
            if (testing) test(g, rx, top, rw) else doors(g, pack, rx, marks(g, pack, rx, routes(g, pack, rx, top, rw) + 8, rw) + 2, rw)
        }
    }

    // what you do in the room now, or how it opens
    private fun left(g: GuiGraphicsExtractor, x: Int) {
        val half = (LEFT_W - 4) / 2
        val x2 = x + half + 4
        var y = winY + winH - 10 - BUTTON_H
        fun up() { y -= BUTTON_H + 4 }
        button(g, "All Rooms", x, y, half) { mc.gui.setScreen(previous as? RoomListScreen ?: RoomListScreen(previous)) }
        if (RoomEditor.active) button(g, "Leave", x2, y, half, "Closes the editor's world, back to the Engineer Client menu.") { SimWorld.leave() }
        if (!here) return
        g.centeredText(font, if (testing) "§a§lTEST" else "§6§lCREATE", x + LEFT_W / 2, winY + 174, -1)
        if (testing) {
            up()
            button(g, "§6Back To Create", x, y, LEFT_W, "Where you were, with the blocks you had broken. Key: ${RoomEditor.keyName(RoomEditorModule.testKey)}") { mc.gui.setScreen(null); RoomEditor.toggleTest() }
            up()
            button(g, "§aRestart", x, y, LEFT_W, "An untouched room, from where this try began. Key: ${RoomEditor.keyName(RoomEditorModule.testFromKey)}") { mc.gui.setScreen(null); RoomEditor.testFromHere() }
            return
        }
        up()
        val lines = DungeonWaypoints.routeLines
        button(g, "Restore Blocks", x, y, half, "Every block you broke while creating comes back.") { RoomEditor.restoreBlocks() }
        button(g, "Lines: ${if (lines == DungeonWaypoints.RouteLines.OFF) "§7Off" else if (lines == DungeonWaypoints.RouteLines.ROOM_EDITOR) "§aHere" else "§aAlways"}", x2, y, half, "Joins the route's steps. Full line: you warp there. Dashed: on foot. Always: in real dungeons too.") {
            DungeonWaypoints.routeLines = DungeonWaypoints.RouteLines.entries[(lines.ordinal + 1) % 3]
        }
        up()
        button(g, "Other Routes: ${onOff(RoomEditorModule.otherRoutes.value)}", x, y, LEFT_W, "The steps of the room's other routes too, see-through. They can't be changed from there.") { RoomEditorModule.otherRoutes.value = !RoomEditorModule.otherRoutes.value }
        up()
        stepper(g, "Fly Speed ${RoomEditorModule.flySpeed.value.toInt()}%", x, y, LEFT_W, "How fast you fly while creating. Right click: 50 at once.") { up, right -> RoomEditor.setFlySpeed(RoomEditorModule.flySpeed.value.toInt() + (if (up) 1 else -1) * (if (right) 50 else 10)) }
        up()
        button(g, "Undo", x, y, half, "Takes back your last change to this room's waypoints, routes or doors. In the room: ${RoomEditor.keyName(RoomEditorModule.undoKey)}") { RoomEditor.undo(room, false) }
        button(g, "Redo", x2, y, half, "In the room: ${RoomEditor.keyName(RoomEditorModule.redoKey)}") { RoomEditor.undo(room, true) }
        up()
        button(g, "§aTest This Route", x, y, LEFT_W, "On foot from the door, the room as in a run. Key: ${RoomEditor.keyName(RoomEditorModule.testKey)}") { mc.gui.setScreen(null); RoomEditor.toggleTest() }
    }

    private fun stepper(g: GuiGraphicsExtractor, label: String, x: Int, y: Int, w: Int, about: String, change: (up: Boolean, right: Boolean) -> Unit) {
        button(g, "-", x, y, 20, about) { change(false, it) }
        g.centeredText(font, label, x + w / 2, y + 4, -1)
        button(g, "+", x + w - 20, y, 20, about) { change(true, it) }
    }

    private val testing get() = here && RoomEditor.testing

    private fun onOff(on: Boolean) = if (on) "§aOn" else "§7Off"

    private fun speed(to: Int) {
        RoomEditorModule.speed.value = to.coerceIn(100, 750)
        SimServer.run("room speed") { SimServer.player?.let { p -> Sim.asPlayer(p) { Fight.applySpeed(p) } } }
    }

    // the page of a test: which route, from where, under what conditions
    private fun test(g: GuiGraphicsExtractor, x: Int, top: Int, w: Int): Int {
        val list = WaypointStore.editable(room)!!
        val shown = RoomEditor.shownRoute
        var y = top
        g.text(font, "§lRoute To Test", x, y + 4, -1)
        y += BUTTON_H + 4
        for (name in RoomEditor.routes(room)) {
            val on = name == shown
            g.fill(x, y, x + w, y + BUTTON_H, if (on) 0x3055FF55 else 0x0CFFFFFF)
            val facts = " §8${list.count { it.route == name }} steps" + (RouteCover.of(room, name)?.let { " ${it.label}" } ?: "") + if (name == RoomEditor.runRoute()) " §7this door's" else ""
            g.text(font, fit(name, w - 60 - font.width(facts)) + facts, x + 5, y + 4, if (on) GREEN else -1)
            button(g, if (on) "§aTesting" else "Test", x + w - 50, y, 50, "Tries it from the door. The route you edit stays the same.") { mc.gui.setScreen(null); RoomEditor.tryRoute(name) }
            y += BUTTON_H + 2
        }
        RoomBar.warning(shown, RoomEditor.runRoute())?.let { g.text(font, "$it§e.", x, y + 3, -1); y += 14 }
        y += 8
        g.text(font, "§lStart", x, y + 4, -1)
        y += BUTTON_H + 4
        val steps = shown?.let { RouteRules.steps(list, it) }.orEmpty()
        val from = RoomEditor.startStep
        val cols = max(1, w / 96)
        val cw = (w + 4) / cols - 4
        button(g, "Door", x, y, cw, "From the door you come in by.", on = from == null) { mc.gui.setScreen(null); shown?.let(RoomEditor::tryRoute) ?: RoomEditor.testFromHere() }
        for ((i, s) in steps.withIndex()) {
            val at = i + 1
            button(g, "§b${s.order} §r${WaypointRules.typeName(s)}", x + at % cols * (cw + 4), y + at / cols * (BUTTON_H + 3), cw, "From this step, or the last place before it you stand on.", on = s === from) { mc.gui.setScreen(null); RoomEditor.testFrom(s) }
        }
        y += (steps.size / cols + 1) * (BUTTON_H + 3) + 8
        g.text(font, "§lTest Settings", x, y + 4, -1)
        y += BUTTON_H + 4
        val half = (w - 6) / 2
        val x2 = x + half + 6
        with(RoomEditorModule) {
            stepper(g, "Speed ${speed.value.toInt()}", x, y, half, "Your SkyBlock speed. Right click: 100 at once.") { up, right -> speed(speed.value.toInt() + (if (up) 1 else -1) * (if (right) 100 else 10)) }
            stepper(g, "Ping ${ping.value.toInt()} ms", x2, y, half, "Delays the answer to your items, like playing on Hypixel with that ping. Right click: 50 at once.") { up, right -> ping.value = (ping.value.toInt() + (if (up) 1 else -1) * (if (right) 50 else 10)).coerceIn(0, 300) }
            y += BUTTON_H + 4
            button(g, "Mobs: ${onOff(mobs.value)}", x, y, half, "The room's usual mobs, standing still where one real run had them.") { RoomEditor.toggleMobs() }
            button(g, "Open Doors: ${if (testDoors.value) "§aAll" else "§7Entry only"}", x2, y, half, "Counts from the next try.") { testDoors.value = !testDoors.value }
        }
        y += BUTTON_H + 12
        g.text(font, "§lLast Try", x, y + 4, -1)
        button(g, "Compare Routes", x + w - 100, y, 100, "The times of the room's routes against each other, from this door.") { RoomEditor.plan?.let { mc.gui.setScreen(RouteCompareScreen(it, this)) } }
        y += BUTTON_H + 4
        val last = RouteTimer.last?.takeIf { it.key.room == room }
        if (last == null) { g.text(font, "§7The time starts when you first move and ends at the last step.", x, y, -1); return y + 12 }
        val run = last.run
        val said = "§f${last.route}§7: " + (if (run.ended) "§f${RouteTimes.text(run.length)}" else "stopped before the end") + RouteTimer.left(last).takeIf { run.ended }.orEmpty()
        for (l in font.split(Component.literal(said), w)) { g.text(font, l, x, y, -1); y += 11 }
        return y
    }

    // noted in a run with the key of Waypoints > Mark Room To Fix, or in a test with Mark Step To Fix
    private fun marks(g: GuiGraphicsExtractor, pack: RoomPack, x: Int, top: Int, w: Int): Int {
        val marks = RoomMarks.of(room)
        if (marks.isEmpty()) return top
        var y = top
        g.text(font, "§lTo Fix", x, y + 4, -1)
        y += BUTTON_H + 4
        val all = RoomVariants.variants(pack, room)
        for (m in marks) {
            val v = all.firstOrNull { it.key == m.variant } ?: all.firstOrNull { it.door.key == m.variant?.substringBefore('@') }
            val door = v?.let { pack.design(it.version.design) }?.let { RoomVariants.label(it, v.door) }
            g.fill(x, y, x + w, y + BUTTON_H, 0x30FFAA00)
            g.text(font, fit("§6To fix§r " + listOfNotNull(door ?: "door not known", m.route?.let { "route $it" }, m.step).joinToString(" §8|§r "), w - 100), x + 5, y + 4, -1)
            if (here && m.pos != null) button(g, "Go", x + w - 92, y, 44, "Takes you to that step, on its route.") { mc.gui.setScreen(null); RoomEditor.goToMark(m) }
            else button(g, "Open", x + w - 92, y, 44, "Opens the room from that door, on that route.") {
                val at = v ?: all.first()
                RoomEditor.open(room, at, m.route?.takeIf { it in RoomEditor.routes(room) } ?: RoomEditor.assigned(room, at.key) ?: RoomEditor.assigned(room, at.door.key) ?: RouteRules.fallback(WaypointStore.editable(room).orEmpty()))
            }
            button(g, "Done", x + w - 46, y, 46, "Takes the note off.") { RoomMarks.remove(m) }
            y += BUTTON_H + 2
        }
        return y + 6
    }

    private fun routes(g: GuiGraphicsExtractor, pack: RoomPack, x: Int, top: Int, w: Int): Int {
        val list = WaypointStore.editable(room)!!
        var y = top
        g.text(font, "§lRoutes", x, y + 4, -1)
        button(g, "+ New Route", x + w - 80, y, 80, "Names a route, then opens the room to place its steps.") { ask("New Route") { name -> RoomEditor.newRoute(room, name); edit(pack, name) } }
        if (!here) button(g, "Undo", x + w - 168, y, 40, "Takes back your last change to this room's waypoints, routes or doors. In the room: ${RoomEditor.keyName(RoomEditorModule.undoKey)}") { RoomEditor.undo(room, false) }
        if (!here) button(g, "Redo", x + w - 124, y, 40, "In the room: ${RoomEditor.keyName(RoomEditorModule.redoKey)}") { RoomEditor.undo(room, true) }
        y += BUTTON_H + 4
        val fallback = RouteRules.fallback(list)
        for (name in RoomEditor.routes(room)) {
            val steps = list.count { it.route == name }
            val on = here && RoomEditor.route == name
            g.fill(x, y, x + w, y + BUTTON_H, if (on) 0x3055FF55 else 0x0CFFFFFF)
            val cover = RouteCover.of(room, name)
            val facts = " §8$steps step${if (steps == 1) "" else "s"}" + (cover?.let { " ${it.label}" } ?: "")
            if (cover != null) area(x, y, w - 222, BUTTON_H, cover.about) {}
            g.text(font, fit(name, w - 230 - font.width(facts)) + facts, x + 5, y + 4, if (on) GREEN else -1)
            button(g, "Name", x + w - 220, y, 40, "Gives the route another name. Its doors stay.") {
                ask("Rename $name", name, fresh = true) { to -> RoomEditor.renameRoute(room, name, to) }
            }
            button(g, "Copy", x + w - 176, y, 38, "Makes another route with the same steps, to change for another door.") {
                ask("Copy Of $name", RouteRules.freeName(RoomEditor.routes(room), name.take(28)), fresh = true) { to -> RoomEditor.duplicateRoute(room, name, to) }
            }
            button(g, if (on) "§aEditing" else "Edit", x + w - 134, y, 48, "Middle clicks in the room place steps of this route.") { edit(pack, name) }
            if (steps > 0) button(g, "Default", x + w - 82, y, 48, "The route of every door without one of its own.", on = name == fallback) { RouteRules.setFallback(list, name); WaypointStore.roomEdited(room) }
            button(g, if (deleting == name) "§cSure?" else "§cX", x + w - 30, y, 30, "Deletes the route and its $steps steps.") {
                if (deleting != name) { deleting = name; return@button }
                deleting = null
                RoomEditor.forgetDraft(room, name)
                list.removeIf { it.route == name }
                WaypointStore.roomEdited(room)
                if (RoomEditor.route == name) RoomEditor.route = null
            }
            y += BUTTON_H + 2
        }
        val shared = list.count { it.route == null }
        val on = here && RoomEditor.route == null
        g.fill(x, y, x + w, y + BUTTON_H, if (on) 0x3055FF55 else 0x0CFFFFFF)
        g.text(font, fit("Always Shown", w - 230) + " §8$shared", x + 5, y + 4, -1)
        button(g, if (on) "§aEditing" else "Edit", x + w - 134, y, 48, "Middle clicks in the room place waypoints every route shows.") { edit(pack, null) }
        button(g, "Secrets", x + w - 182, y, 44, "Marks this room's secrets here, those not marked yet.") { SecretPoints.addTo(listOf(room)) }
        if (shared > 0) button(g, "To Route", x + w - 82, y, 82, "Makes one route of these $shared waypoints, in the order they were placed.") {
            ask("Route Name") { name -> WaypointStore.editable(room)?.let { RoomEditor.adopt(room, it, name); WaypointStore.roomEdited(room) } }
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
        if (here) {
            if (RoomEditor.testing) RoomEditor.toggleTest()
            RoomEditor.route = route
            return
        }
        val all = RoomVariants.variants(pack, room)
        // from a door that shows this route, if one does
        RoomEditor.open(room, all.firstOrNull { route != null && (RoomEditor.assigned(room, it.key) ?: RoomEditor.assigned(room, it.door.key)) == route } ?: all.first(), route)
    }

    private fun ask(title: String, typed: String = "", fresh: Boolean = false, then: (String) -> Unit) = ask(Naming(title, typed, fresh, then))

    private fun ask(n: Naming?) { naming = n; rebuildWidgets() }

    private fun named() {
        val n = naming ?: return
        val name = n.typed.trim()
        if (name.isEmpty()) return
        // renamed to what it was
        if (n.title == "Rename $name") return ask(null)
        // a route without steps may take the shared waypoints
        if (WaypointStore.editable(room)?.any { it.route == name } == true || n.fresh && name in RoomEditor.routes(room)) return EngineerClient.msg("§cThis room already has a route named $name.")
        ask(null)
        n.then(name)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (naming != null) when (event.key) {
            InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> { named(); return true }
            InputConstants.KEY_ESCAPE -> { ask(null); return true }
        }
        return super.keyPressed(event)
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
