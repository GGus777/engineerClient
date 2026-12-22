package com.engineerclient.roomeditor

import com.adm.clickgui.settings.impl.BooleanSetting
import com.adm.clickgui.settings.impl.KeybindSetting
import com.adm.clickgui.settings.impl.NumberSetting
import com.adm.clickgui.settings.impl.StringSetting
import com.adm.features.Category
import com.adm.features.Module
import com.engineerclient.render.PackDisabler
import com.mojang.blaze3d.platform.InputConstants

// The Room Editor's own settings: it runs on the ADS world and items, but nothing set here changes ADS, nor the other way round (P3Sim.ads). Only the class is shared.
object RoomEditorModule : Module(
    name = "Room Editor",
    category = Category.custom("Engineer Client", 860, 10),
    description = "Any dungeon room in a singleplayer world, to place waypoints and routes in and try them. /roomeditor opens it. Only ever active in that world.",
    key = null,
) {
    val openKey by KeybindSetting("Open Keybind", InputConstants.UNKNOWN, "Opens the list of rooms; in the editor, the room's page.").onPress { RoomEditor.openScreen() }
    val testKey = +KeybindSetting("Test Keybind", InputConstants.KEY_M, "In the editor: switches between creating (flying) and testing the route on foot from the door.").onPress { RoomEditor.toggleTest() }
    val undoKey = +KeybindSetting("Undo Keybind", InputConstants.KEY_U, "While editing: takes back your last change to this room's waypoints and routes.").onPress { if (RoomEditor.editing) RoomEditor.undoHere(false) }
    val redoKey = +KeybindSetting("Redo Keybind", InputConstants.KEY_Y, "While editing: does again what you just undid.").onPress { if (RoomEditor.editing) RoomEditor.undoHere(true) }
    val insertKey = +KeybindSetting("Insert Keybind", InputConstants.KEY_I, "While editing, looking at a step: the next ones you place go right after it. Anywhere else: they go last again.").onPress { if (RoomEditor.editing) RoomEditor.insertHere() }
    val testFromKey = +KeybindSetting("Test From Step Keybind", InputConstants.KEY_J, "While editing, looking at a step: tries the route from there, what comes before it done. In a test: starts it again from the same place.").onPress { RoomEditor.testFromHere() }
    val missing = +BooleanSetting("Missing Secrets", true, desc = "While editing a route: names the room's secrets no waypoint of the route is on, where they are.")
    val clipKey = +KeybindSetting("Fly Through Walls Keybind", InputConstants.KEY_V, "While creating: lets you fly through blocks, or stops it. Off each time a room is opened.").onPress { RoomEditor.toggleClip() }
    val flySpeed = +NumberSetting("Fly Speed", 100, 20..400, 10, unit = "%", desc = "How fast you fly while creating.")
    val nextRouteKey = +KeybindSetting("Next Route Keybind", InputConstants.KEY_N, "While creating: edits the room's next route. In a test: tries it.").onPress { RoomEditor.nextRoute() }
    val otherRoutes = +BooleanSetting("Show Other Routes", false, desc = "While creating: the steps of the room's other routes too, see-through. They can't be changed from there.")
    val fixKey = +KeybindSetting("Mark Step To Fix Keybind", InputConstants.KEY_K, "In a test: notes the step you are at, to find it again while creating. Changes nothing. Again: takes the note back.").onPress { RoomMarks.markStep() }
    val breakerRegen = +NumberSetting("Dungeonbreaker Regen", 11.0, 1.0..30.0, 0.5, unit = "s", desc = "In a test: how long a broken block stays broken (Hypixel: ~11 s).")
    val breakerRefill = +NumberSetting("Dungeonbreaker Refill", 3, 1..10, 1, unit = "/s", desc = "In a test: charges back each second (20 max).")
    val breakerInfinite = +BooleanSetting("Infinite Charges In Tests", false, desc = "The Dungeonbreaker never runs out in a test either. While editing it never does.")
    val speed = +NumberSetting("Speed", 500, 100..750, 10, desc = "Your Skyblock speed in a test, without Black Cat (which adds 100).")
    val ping = +NumberSetting("Simulated Ping", 0, 0..300, 10, unit = "ms", desc = "In a test: delays the answer to your items by this much, like playing on Hypixel with that ping. None while creating.")
    val mobs = +BooleanSetting("Mobs", false, desc = "In a test: the room's usual mobs, standing still where one real run had them.")
    val termDamage = +NumberSetting("Terminator Damage", 2.0, 0.1..50.0, 0.1, unit = "M", desc = "In a test: what each Terminator arrow takes off a mob (F7 health). It depends on your class and gear: 2M is a guess. The Hyperion takes ~34M, as recorded.")
    val testDoors = +BooleanSetting("All Doors In Tests", false, desc = "In a test: opens every door of the room, not only the one you come in by. While creating they are all open.")
    // RoomListView: how the list of rooms was left
    val listView = +StringSetting("Room List View", "", length = 256, desc = "", placeholder = "").hide()
    val vanillaItems = +PackDisabler.simSetting("Room Editor")
}
