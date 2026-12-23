package com.adm.features.impl.dungeon.dungeonwaypoints

import com.engineerclient.dungeon.BossWaypoints
import com.engineerclient.hud.EngineerHudCache
import com.engineerclient.roomeditor.RoomEditor
import com.engineerclient.roomeditor.RoomListScreen
import com.engineerclient.roomeditor.RoomMark
import com.engineerclient.roomeditor.RoomMarks
import com.engineerclient.roomeditor.RoomPhotos
import com.engineerclient.roomeditor.RouteHud
import com.engineerclient.roomeditor.RouteTimer
import com.engineerclient.roomeditor.RouteView
import com.github.stivais.commodore.parsers.CommandParsable
import com.mojang.blaze3d.platform.InputConstants
import com.adm.clickgui.settings.RenderableSetting.Companion.withDependency
import com.adm.clickgui.settings.impl.*
import com.adm.events.*
import com.adm.events.core.EventBus
import com.adm.events.core.EventPriority
import com.adm.events.core.on
import com.adm.events.core.onReceive
import com.adm.events.core.onSend
import com.adm.features.Module
import com.adm.features.impl.render.TemporaryWaypoints
import com.adm.utils.Color
import com.adm.utils.Colors
import com.adm.utils.modMessage
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.roomeditor.CustomType
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.phys.AABB

object DungeonWaypoints : Module(
    name = "Waypoints",
    description = "Room, boss and party waypoints."
) {
    var allowEdits by BooleanSetting("Allow Edits", false, desc = "Allows you to edit waypoints.")
    val allowTextEdit by BooleanSetting("Allow Text Edit", false, desc = "Allows you to set the text of a waypoint while sneaking.").withDependency { allowEdits }

    val titleScale by NumberSetting("Title Scale", 1f, 0.1..4.0, increment = 0.1f, desc = "The scale of the titles of waypoints.")
    val disableDepth by BooleanSetting("Global Depth", false, desc = "Disables depth testing for all waypoints.")
    val hideWhenDone by BooleanSetting("Hide In Green Rooms", false, desc = "Hides a room's waypoints once its checkmark is green.")
    val numberEtherwarps by BooleanSetting("Number Etherwarps", false, desc = "Labels etherwarp waypoints with their order in the room.")

    val hideLong by BooleanSetting("Hide Long Secrets", false, desc = "Hides the waypoints marked long (middle click one with Allow Edits on), and those linked to them.")
    private val roomEditor by ActionSetting("Room Editor & Routes", desc = "Every room with its routes and which door shows which. Opens a room in a singleplayer world to place steps in.") {
        mc.gui.setScreen(RoomListScreen(mc.gui.screen()))
    }

    enum class RouteLines { OFF, ROOM_EDITOR, EVERYWHERE }
    var routeLines by SelectorSetting("Route Lines", RouteLines.ROOM_EDITOR, desc = "Joins a route's steps in order: a full line where you warp or teleport to the next step, a dashed one where you go on foot.")

    enum class HighlightNextStep { OFF, ROOM_EDITOR, EVERYWHERE }
    val highlightNext by SelectorSetting("Highlight Next Step", HighlightNextStep.ROOM_EDITOR, desc = "Makes the next step of the route stand out and fades the others. Follows you by what you take, break, blow up and where you stand, also when the server lags. Secrets you haven't taken never fade. Room Editor: while you try a route. Off while editing.")
    val laterOpacity by NumberSetting("Later Steps Opacity", 35, 10..100, 1, desc = "How visible the other steps of the route stay.", unit = "%").withDependency { highlightNext != HighlightNextStep.OFF }
    private val nextStepKey = +KeybindSetting("Next Step", InputConstants.UNKNOWN, "While creating in the Room Editor: takes you to the route's next step. Never in a test or a run, where the steps follow you.").onPress { RoomEditor.goToStep(true) }
    private val previousStepKey = +KeybindSetting("Previous Step", InputConstants.UNKNOWN, "While creating in the Room Editor: takes you to the step before.").onPress { RoomEditor.goToStep(false) }

    private val nextRouteKey = +KeybindSetting("Next Route", InputConstants.UNKNOWN, "In a dungeon: shows this room's next route instead, till the end of the run.").onPress { if (mc.gui.screen() == null) RouteView.nextRoute() }
    private val markKey = +KeybindSetting("Mark Room To Fix", InputConstants.UNKNOWN, "In a dungeon: notes this room, the door you came in by and the step you are at, to find them again under To Fix in the Room Editor. Again: takes the note back.").onPress { if (mc.gui.screen() == null) RoomMarks.markHere() }
    internal val marks = +ListSetting("Rooms To Fix", mutableListOf<RoomMark>())
    private val routeHud by HUD("Route HUD", "In a dungeon: the route shown in this room, and its next step with Highlight Next Step on Everywhere.") {
        RouteHud.draw(this, it)
    }.withStateHash { RouteHud.hash() }

    val roomPhotos by BooleanSetting("Room Photos", true, desc = "Takes the Room Editor's photo of a room, without the hand and HUD, the first time you stand in it with a clear view. Kept in config/adm/room-photos.")

    // the Room Editor has its own edit and test modes
    val editing: Boolean get() = if (RoomEditor.here) RoomEditor.editing else allowEdits

    private val editorHud by HUD("Editor HUD", "The waypoint you're placing or looking at. In the Room Editor also whether you are creating or testing, the route, the next step and the keys.", false) {
        EditorHud.draw(this, it)
    }.withStateHash { EngineerHudCache.tickWhile(RoomEditor.here || editing && DungeonUtils.currentRoom != null) }

    private val splitsHud by HUD("Route Splits HUD", "In a test of the Room Editor: the time of each step and of the whole route, against your last, your best 10% and your best.", true, 10, 120) {
        RouteTimer.draw(this, it)
    }.withStateHash { RouteTimer.hash() }.also { it.value.enabled = true } // a HUD you can switch off starts off

    private val settingsDropDown by DropdownSetting("Next Waypoint Settings", desc = "Shows settings for the next waypoint you place.")
    var waypointType by SelectorSetting("Waypoint Type", WaypointType.NONE, desc = "The type of waypoint you want to place.").withDependency { settingsDropDown }
    var color by ColorSetting("Color", Colors.MINECRAFT_GREEN, true, desc = "The color of the next waypoint you place.").withDependency { settingsDropDown }
    var filled by BooleanSetting("Filled", false, desc = "If the next waypoint you place should be 'filled'.").withDependency { settingsDropDown }
    var depthCheck by BooleanSetting("Depth check", false, desc = "Whether the next waypoint you place should have a depth check.").withDependency { settingsDropDown }
    var useBlockSize by BooleanSetting("Use block size", true, desc = "Use the size of the block you click for waypoint size.").withDependency { settingsDropDown }
    var sizeX by NumberSetting("Size X", 1.0, .1..5.0, 0.01, desc = "The X size of the next waypoint you place.").withDependency { !useBlockSize && settingsDropDown }
    var sizeY by NumberSetting("Size Y", 1.0, .1..5.0, 0.01, desc = "The Y size of the next waypoint you place.").withDependency { !useBlockSize && settingsDropDown }
    var sizeZ by NumberSetting("Size Z", 1.0, .1..5.0, 0.01, desc = "The Z size of the next waypoint you place.").withDependency { !useBlockSize && settingsDropDown }

    private val editModeSettings by DropdownSetting("Edit Mode Settings", desc = "Shows color settings for the cyclable edit-mode presets.")
    private var presetNone by ColorSetting("None Color", Colors.MINECRAFT_GREEN, true, "Color for \"None\" Waypoints").withDependency { editModeSettings }
    private var presetNormal by ColorSetting("Normal Color", Colors.MINECRAFT_RED, true, "Color for Normal Waypoints").withDependency { editModeSettings }
    private var presetSecret by ColorSetting("Secret Color", Colors.MINECRAFT_BLUE, true, "Color for cyclable preset 3.").withDependency { editModeSettings }
    private var presetEtherwarp by ColorSetting("Etherwarp Color", Colors.MINECRAFT_GOLD, true, "Color for cyclable preset 4.").withDependency { editModeSettings }
    private var presetTp by ColorSetting("Tp Color", Colors.MINECRAFT_AQUA, true, "Color for Tp Waypoints").withDependency { editModeSettings }
    private var presetBreakwarp by ColorSetting("Breakwarp Color", Colors.MINECRAFT_YELLOW, true, "Color for Breakwarp Waypoints").withDependency { editModeSettings }
    private var presetBreak by ColorSetting("Break Color", Colors.MINECRAFT_DARK_AQUA, true, "Color for Break Waypoints").withDependency { editModeSettings }
    private var presetSuperboom by ColorSetting("Superboom Color", Colors.MINECRAFT_DARK_RED, true, "Color for Superboom Waypoints").withDependency { editModeSettings }
    private var presetCrypt by ColorSetting("Crypt Color", Colors.MINECRAFT_GRAY, true, "Color for Crypt Waypoints").withDependency { editModeSettings }
    private var presetPrince by ColorSetting("Prince Color", Colors.MINECRAFT_DARK_PURPLE, true, "Color for Prince Waypoints").withDependency { editModeSettings }
    private var presetBatKill by ColorSetting("Bat Kill Color", Colors.MINECRAFT_LIGHT_PURPLE, true, "Color for Bat Kill Waypoints").withDependency { editModeSettings }
    private var presetWalk by ColorSetting("Walk Color", Colors.WHITE, true, "Color for Walk Waypoints").withDependency { editModeSettings }
    private var cycleWaypointType by KeybindSetting("Cycle Waypoint", InputConstants.UNKNOWN, "Keybind to cycle the waypoint type.").withDependency { editModeSettings }
        .onPress { if (editing) cycleType() }

    var selectedPackIds by ListSetting("Selected Waypoint Packs", mutableListOf<String>())
    var editPackId by StringSetting("Edit Waypoint Pack", "", length = 256, desc = "", placeholder = "").hide()

    val customTypes = +ListSetting("Custom Waypoint Types", mutableListOf<CustomType>())
    // custom type of the next waypoint, only with waypointType NONE
    internal var nextCustom: String? = null
        get() = field.takeIf { waypointType == WaypointType.NONE }

    private val resetButton by ActionSetting("Reset Current Room", desc = "Resets the waypoints for the current room.") {
        val room = DungeonUtils.currentRoom ?: return@ActionSetting modMessage("§cRoom not found!")
        val own = WaypointStore.editable(room)
        if (own.isNullOrEmpty()) return@ActionSetting modMessage("§cCurrent room does not have any editable waypoints!")
        own.clear()
        WaypointStore.roomEdited(room)
        modMessage("§aSuccessfully reset current room!")
    }

    val bossOutside by BooleanSetting("Boss Waypoints Outside Boss", false, desc = "Also shows boss waypoints outside the boss room.")
    private val bossManager by ActionSetting("Boss Waypoint Manager", desc = "List, edit, switch off, import and export boss waypoints.") {
        BossWaypoints.openScreen(mc.gui.screen())
    }

    val partyWaypoints by BooleanSetting("Party Waypoints", true, desc = "Adds waypoints from coordinates party members send.")
    val allChatWaypoints by BooleanSetting("From All Chat", false, desc = "Also from coordinates sent in all and co-op chat.").withDependency { partyWaypoints }
    val personalWaypoints by BooleanSetting("Personal Waypoints", false, desc = "Also from coordinates you send.").withDependency { partyWaypoints }
    val chatWaypointSeconds by NumberSetting("Chat Waypoint Duration", 60, 5..600, 5, desc = "How long a chat waypoint stays.", unit = "s").withDependency { partyWaypoints }
    val removeOnArrival by BooleanSetting("Remove On Arrival", true, desc = "A chat waypoint goes once you are within 5 blocks.").withDependency { partyWaypoints }
    val randomChatColor by BooleanSetting("Random Waypoint Color", true, desc = "Each chat waypoint gets its own color.").withDependency { partyWaypoints }
    val chatWaypointColor by ColorSetting("Chat Waypoint Color", Colors.MINECRAFT_GOLD, true, desc = "Color of chat waypoints.").withDependency { partyWaypoints && !randomChatColor }

    init {
        // Boss waypoint commands register on load even when off.
        BossWaypoints
        TemporaryWaypoints

        onReceive<ClientboundPlayerPositionPacket>(gate = com.adm.events.core.GateState.CLEAR) { SecretWaypoints.onTeleport(this) }
        // whatever key it is on, and held down too. Only looked at
        onSend<ServerboundUseItemPacket>(gate = com.adm.events.core.GateState.CLEAR) { SecretWaypoints.aimEtherwarp() }
        on<SecretPickupEvent.Interact> { SecretWaypoints.onClick(blockPos) }
        on<SecretPickupEvent.Item> { SecretWaypoints.onItem(entity.id, entity.blockPosition()) }
        on<SecretPickupEvent.Bat> { SecretWaypoints.onBat(BlockPos.containing(packet.x, packet.y, packet.z), packet.sound.value() == SoundEvents.BAT_DEATH) }
        on<BlockUpdateEvent>(gate = com.adm.events.core.GateState.CLEAR) {
            SecretWaypoints.onBlock(pos, old, updated)
            StepWatch.onBlock(pos, old, updated)
        }
        onReceive<ClientboundBlockEventPacket>(gate = com.adm.events.core.GateState.CLEAR) { if (block is ChestBlock && b0 == 1 && b1 > 0) SecretWaypoints.onLid(pos) }
        on<MessageEvent.Chat>(chat = com.adm.events.core.ChatKeys.exact("That chest is locked!")) { if (message == "That chest is locked!") SecretWaypoints.onLocked() }

        on<LevelEvent.Load> {
            if (!WaypointStore.loaded) WaypointStore.reloadIfChanged()
            forgetRun()
        }
        on<LevelEvent.Unload> { mc.execute { RouteTimer.forget() } }
        on<RoomEnterEvent> { RouteView.onEnter(room) }
        on<TickEvent.End> { RoomPhotos.tick(); RoomEditor.clientTick(); StepWatch.tick(); RouteTimer.tick() }

        on<LocationChangeEvent> { if (DungeonUtils.inDungeons) WaypointStore.reloadIfChanged() }

        // gate: WaypointView.render returns at once unless inClear
        on<RenderExtractEvent>(EventPriority.HIGHEST, gate = com.adm.events.core.GateState.CLEAR) { WaypointView.render(this) }
        on<InputEvent> { WaypointEditor.onInput(this) }
    }

    internal fun cycleType() {
        nextType(WaypointType.entries[(waypointType.ordinal + 1) % WaypointType.entries.size])
        modMessage("§aWaypoint type changed to §c${waypointType.label}§a.")
    }

    internal fun nextType(type: WaypointType) {
        nextCustom = null
        waypointType = type
        color = colorOf(type).copy()
    }

    internal fun numbered(type: WaypointType?, custom: String?): Boolean =
        customTypes.value.firstOrNull { it.name == custom }?.numbered ?: WaypointRules.numbered(type)

    internal fun colorOf(type: WaypointType): Color = when (type) {
        WaypointType.NONE -> presetNone
        WaypointType.NORMAL -> presetNormal
        WaypointType.SECRET -> presetSecret
        WaypointType.ETHERWARP -> presetEtherwarp
        WaypointType.TP -> presetTp
        WaypointType.BREAKWARP -> presetBreakwarp
        WaypointType.BREAK -> presetBreak
        WaypointType.SUPERBOOM -> presetSuperboom
        WaypointType.CRYPT -> presetCrypt
        WaypointType.PRINCE -> presetPrince
        WaypointType.BAT_KILL -> presetBatKill
        WaypointType.WALK -> presetWalk
    }

    @CommandParsable
    enum class WaypointType {
        NONE, NORMAL, SECRET, ETHERWARP, TP, BREAKWARP, BREAK, SUPERBOOM, CRYPT, PRINCE, BAT_KILL, WALK;

        // you land on it from afar (Route Lines: full line)
        val warps get() = this == ETHERWARP || this == TP || this == BREAKWARP
    }

    // names = saved. KEY_SOCKET = where the Redstone Key goes: that counts, not picking it up
    enum class SecretKind(private val shown: String? = null) {
        CHEST, ITEM, BAT, ESSENCE, LEVER, KEY("Redstone Key"), KEY_SOCKET;

        override fun toString() = shown ?: name

        companion object {
            val CLICKED = setOf(CHEST, ESSENCE, LEVER, KEY, KEY_SOCKET)
            val ITEMS = setOf(ITEM)
            val BATS = setOf(BAT)
        }
    }

    // Field names+order = saved pack format.
    data class DungeonWaypoint(
        val blockPos: BlockPos, val color: Color, val filled: Boolean,
        val depth: Boolean, val aabb: AABB, val title: String? = null,
        var type: WaypointType? = null, @Transient var isClicked: Boolean = false,
        // RouteRules. All null (= not written) without routes. order = step from 1; entries = RoomVariant keys the route is for; fallback = the route of every other variant.
        val route: String? = null, val order: Int? = null, val entries: List<String>? = null, val fallback: Boolean? = null,
        val long: Boolean? = null,
        // WaypointRules. secretKind: of a SECRET; custom = a type of the player's own, by name; link = position of the secret waypoint it goes away with.
        val secretKind: SecretKind? = null, val custom: String? = null, val hideText: Boolean? = null, val link: BlockPos? = null,
    ) {
        inline val isSecret: Boolean get() = type == WaypointType.SECRET
    }

    override fun onEnable() {
        super.onEnable()
        EventBus.subscribe(BossWaypoints)
        EventBus.subscribe(TemporaryWaypoints)
    }

    private fun forgetRun() {
        WaypointStore.clearClicks()
        SecretWaypoints.forget()
        StepWatch.clear()
        RouteView.clear()
        RoomMarks.forgetRun()
        RouteTimer.forget()
    }

    override fun onDisable() {
        super.onDisable()
        // off, it doesn't hear of the next world
        forgetRun()
        EventBus.unsubscribe(BossWaypoints)
        EventBus.unsubscribe(TemporaryWaypoints)
    }

    override fun onKeybind() {
        allowEdits = !allowEdits
        modMessage("Waypoint editing ${if (allowEdits) "§aenabled" else "§cdisabled"}§r!")
    }
}
