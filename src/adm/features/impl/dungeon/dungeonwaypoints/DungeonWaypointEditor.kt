package com.adm.features.impl.dungeon.dungeonwaypoints

import com.mojang.blaze3d.platform.InputConstants
import com.adm.AdmMod.mc
import com.adm.events.InputEvent
import com.adm.events.RenderExtractEvent
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.features.impl.dungeon.map.tile.MapCheckmark
import com.adm.features.impl.render.Etherwarp
import com.adm.utils.Color
import com.adm.utils.Color.Companion.withAlpha
import com.adm.utils.center
import com.adm.utils.devMessage
import com.adm.utils.getBlockBounds
import com.adm.utils.modMessage
import com.adm.utils.render.BoxBatch
import com.adm.utils.render.BoxStyle
import com.adm.utils.render.drawText
import com.engineerclient.render.overlay.BoxBatchKeys
import com.engineerclient.render.overlay.OverlayKeys
import com.engineerclient.render.overlay.OverlayLayer
import com.engineerclient.render.overlay.OverlayOwner
import com.engineerclient.p3sim.SimItems
import com.engineerclient.roomeditor.RoomEditor
import com.engineerclient.roomeditor.RoomPhotos
import com.engineerclient.roomeditor.RouteView
import com.adm.utils.skyblock.dungeon.DungeonUtils
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

internal object WaypointView {
    private var room: DungeonRoom? = null
    private var builtFrom: List<DungeonWaypoint>? = null
    private var builtLong = false
    private var shown: List<DungeonWaypoint> = emptyList()

    // retained room waypoint boxes: rebuilt when the shown list (identity) or global depth changes
    private val boxesLayer = OverlayLayer(OverlayOwner.ROOM_WAYPOINTS, "room")
    private var boxesFor: List<DungeonWaypoint>? = null
    private var boxesNoDepth = false
    private var boxesVer = 0L

    private var labelsFor: List<DungeonWaypoint>? = null
    private var labelScale = 0f
    private var labelNumbered = false
    private var labelCount = 0
    private var labelText = arrayOfNulls<String>(8)
    private var labelPos = arrayOfNulls<Vec3>(8)
    private var labelDepth = BooleanArray(8)

    fun visible(room: DungeonRoom): List<DungeonWaypoint> {
        val source = RouteView.shown(room)
        val noLong = hidesLong()
        if (room === this.room && source === builtFrom && noLong == builtLong) return shown
        builtFrom = source
        builtLong = noLong
        this.room = room
        // set: same waypoint in two packs drawn once
        val set = LinkedHashSet<DungeonWaypoint>()
        source.forEach { if (!(noLong && it.long == true)) set += it.copy(blockPos = room.getRealCoords(it.blockPos), aabb = room.getRealAABB(it.aabb)) }
        room.waypoints = set
        shown = if (set.isEmpty()) emptyList() else set.toList()
        return shown
    }

    private fun hidesLong() = DungeonWaypoints.hideLong && !RoomEditor.here

    // as the packs hold them (visible = copies in world coordinates)
    fun active(room: DungeonRoom): List<DungeonWaypoint> = RouteView.shown(room).let { l -> if (hidesLong()) l.filter { it.long != true } else l }
    fun shows(room: DungeonRoom, w: DungeonWaypoint): Boolean = active(room).any { it === w }

    fun render(event: RenderExtractEvent) {
        val room = DungeonUtils.currentRoom ?: return
        // the frame a room photo is taken from
        if (!DungeonUtils.inClear || RoomPhotos.taking) return
        val list = visible(room)
        if (list.isNotEmpty() && !(DungeonWaypoints.hideWhenDone && room.checkmark == MapCheckmark.GREEN)) {
            val noDepth = DungeonWaypoints.disableDepth
            if (boxesFor !== list || boxesNoDepth != noDepth) { boxesFor = list; boxesNoDepth = noDepth; boxesVer++ }
            boxesLayer.draw(event, OverlayKeys.versioned(OverlayKeys.L_ROOM_WAYPOINTS, boxesVer)) { batch -> fillBoxes(batch, list, noDepth) }

            val scale = DungeonWaypoints.titleScale
            val numbered = DungeonWaypoints.numberEtherwarps
            if (labelsFor !== list || labelScale != scale || labelNumbered != numbered) fillLabels(list, scale, numbered)
            for (i in 0 until labelCount) event.drawText(labelText[i]!!, labelPos[i]!!, scale, labelDepth[i])
        }
        if (DungeonWaypoints.editing) WaypointEditor.drawCursor(event)
    }

    private fun fillBoxes(boxes: BoxBatch, list: List<DungeonWaypoint>, noDepth: Boolean) {
        for (w in list) {
            if (w.isClicked || w.color.isTransparent) continue
            val box = w.aabb.move(w.blockPos)
            val depth = w.depth && !noDepth
            if (w.filled) boxes.filled(box, w.color, depth = depth) else boxes.outline(box, w.color, depth = depth)
        }
    }

    private fun fillLabels(list: List<DungeonWaypoint>, scale: Float, numbered: Boolean) {
        labelsFor = list
        labelScale = scale
        labelNumbered = numbered
        if (labelText.size < list.size) {
            labelText = arrayOfNulls(list.size)
            labelPos = arrayOfNulls(list.size)
            labelDepth = BooleanArray(list.size)
        }
        var n = 0
        var warp = 0
        for (w in list) {
            if (w.type == WaypointType.ETHERWARP) warp++
            val title = if (w.order != null) w.title?.let { "§b${w.order} §r$it" } ?: "§b${w.order}" else if (numbered && w.type == WaypointType.ETHERWARP) w.title?.let { "§6$warp §r$it" } ?: "§6$warp" else w.title ?: continue
            if (w.isClicked) continue
            labelText[n] = title
            labelPos[n] = w.blockPos.center.add(0.0, 0.1 * scale, 0.0)
            labelDepth[n] = w.depth
            n++
        }
        labelCount = n
    }
}

internal object WaypointEditor {
    private var cursorBase: Color? = null
    private var cursorRgba = 0
    private var cursorColor: Color? = null

    fun drawCursor(event: RenderExtractEvent) {
        val pos = target() ?: return
        val base = DungeonWaypoints.color
        if (base !== cursorBase || base.rgba != cursorRgba) {
            cursorBase = base
            cursorRgba = base.rgba
            cursorColor = base.withAlpha(0.3f)
        }
        val style = if (DungeonWaypoints.filled) BoxStyle.FILLED else BoxStyle.OUTLINE
        val box = boxAt(pos).move(pos)
        val color = cursorColor!!
        val depth = DungeonWaypoints.depthCheck
        var key = OverlayKeys.versioned(OverlayKeys.L_WAYPOINT_CURSOR, 0L, color.rgba.toLong(), style.ordinal.toLong(), OverlayKeys.bits(depth))
        key = BoxBatchKeys.mix(BoxBatchKeys.mix(BoxBatchKeys.mix(key, box.minX), box.minY), box.minZ)
        key = BoxBatchKeys.mix(BoxBatchKeys.mix(BoxBatchKeys.mix(key, box.maxX), box.maxY), box.maxZ)
        cursorLayer.draw(event, key) { it.styled(box, color, style, depth) }
    }

    private val cursorLayer = OverlayLayer(OverlayOwner.ROOM_WAYPOINTS, "cursor")

    fun onInput(event: InputEvent) {
        val key = event.key
        if (RoomEditor.editing && key.value == InputConstants.MOUSE_BUTTON_MIDDLE && key.type == InputConstants.Type.MOUSE && mc.gui.screen() == null) {
            event.cancel()
            DungeonWaypoints.cycleType()
            return
        }
        if (key.value != InputConstants.MOUSE_BUTTON_RIGHT || key.type != InputConstants.Type.MOUSE || mc.gui.screen() != null) return
        if (RoomEditor.editing) {
            if (mc.player?.mainHandItem?.let { SimItems.isSlot9(it) } == true) return
            event.cancel()
        } else SecretWaypoints.aimEtherwarp()
        if (!DungeonWaypoints.editing) return
        val room = DungeonUtils.currentRoom ?: return
        val pos = target() ?: return
        val rel = room.getRelativeCoords(pos)
        val shownHere = WaypointView.visible(room).any { it.blockPos == pos }
        val own = WaypointStore.editable(room) ?: return
        if (shownHere && own.none { it.blockPos == rel }) {
            modMessage("§eThat waypoint belongs to another active pack. Switch edit packs to change it.")
            return
        }
        val name = room.data?.name ?: return
        val route = RouteView.routeOf(room)
        // hidden routes may have a step on this block too
        val old = own.filter { it.blockPos == rel && WaypointView.shows(room, it) }.maxByOrNull { if (it.route != null) 1 else 0 }
        if (DungeonWaypoints.allowTextEdit && mc.player?.isCrouching == true) {
            val box = room.getRelativeAABB(boxAt(pos))
            mc.gui.setScreen(TextPromptScreen("Waypoint Name") { text ->
                mc.gui.setScreen(null)
                // the pack may have been read again or switched while typing
                if (WaypointStore.editable(room) !== own) return@TextPromptScreen modMessage("§cYour waypoints changed meanwhile, try again.")
                val at = own.indexOfFirst { it === old }
                val made = newWaypoint(rel, box, text)
                if (old != null && at >= 0) own[at] = made.copy(route = old.route, order = old.order, entries = old.entries, fallback = old.fallback, long = old.long)
                else RoomEditor.addStep(name, own, made, route)
                devMessage("Added waypoint with $text at $rel")
                WaypointStore.roomEdited(room)
            })
            return
        }
        if (old != null && RoomEditor.removeStep(name, own, old)) {
            devMessage("Removed waypoint at $rel")
        } else {
            RoomEditor.addStep(name, own, newWaypoint(rel, room.getRelativeAABB(boxAt(pos))), route)
            devMessage("Added waypoint at $rel")
        }
        WaypointStore.roomEdited(room)
    }

    fun target(): BlockPos? {
        val hit = mc.hitResult
        return when {
            hit?.type == HitResult.Type.MISS -> Etherwarp.getEtherPos(mc.player?.position(), 5.0, returnEnd = true).pos
            hit is BlockHitResult -> hit.blockPos
            else -> null
        }
    }

    private fun newWaypoint(rel: BlockPos, box: AABB, title: String? = null) = DungeonWaypoint(
        rel, DungeonWaypoints.color.copy(), DungeonWaypoints.filled, DungeonWaypoints.depthCheck, box, title,
        DungeonWaypoints.waypointType.takeIf { it != WaypointType.NONE },
    )

    private fun boxAt(pos: BlockPos): AABB = with(DungeonWaypoints) {
        if (useBlockSize) pos.getBlockBounds() ?: AABB(BlockPos.ZERO)
        else AABB(BlockPos.ZERO).inflate((sizeX - 1.0) / 2.0, (sizeY - 1.0) / 2.0, (sizeZ - 1.0) / 2.0)
    }
}
