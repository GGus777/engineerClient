package com.adm.features.impl.dungeon.dungeonwaypoints

import com.mojang.blaze3d.platform.InputConstants
import com.adm.AdmMod.mc
import com.adm.events.InputEvent
import com.adm.events.RenderExtractEvent
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.map.tile.DungeonRoom
import com.adm.features.impl.dungeon.map.tile.MapCheckmark
import com.adm.features.impl.render.Etherwarp
import com.adm.utils.Color
import com.adm.utils.Color.Companion.multiplyAlphaRgba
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
import com.engineerclient.roomeditor.RoomClip
import com.engineerclient.roomeditor.RoomEditor
import com.engineerclient.roomeditor.RoomEditorModule
import com.engineerclient.roomeditor.RoomMarks
import com.engineerclient.roomeditor.RoomPhotos
import com.engineerclient.roomeditor.RoomTools
import com.engineerclient.roomeditor.RouteCover
import com.engineerclient.roomeditor.RouteView
import com.engineerclient.roomeditor.WaypointScreen
import com.adm.utils.skyblock.dungeon.DungeonUtils
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

internal object WaypointView {
    private var room: DungeonRoom? = null
    private var builtFrom: List<List<DungeonWaypoint>>? = null
    private var builtLong = false
    private var shown: List<DungeonWaypoint> = emptyList()

    // Highlight Next Step. Opacity of the other steps in %, 0 = off; looks go with shown, null = off
    private var builtFade = 0
    private var looks: Array<NextStep.Look>? = null
    private var ownNext: DungeonWaypoint? = null

    private class Line(val a: Vec3, val b: Vec3, val rgba: Int, val walk: Boolean)
    private var lines: List<Line> = emptyList()
    private var boxesLines = false

    // Room Editor, Show Other Routes: theirs, only to look at
    private var others: List<DungeonWaypoint> = emptyList()
    private var othersOf: String? = null
    private var othersRoom: DungeonRoom? = null
    private var othersRevision = -1
    private var boxesOthers: List<DungeonWaypoint> = emptyList()

    private fun others(room: DungeonRoom): List<DungeonWaypoint> {
        if (!RoomEditor.editing || !RoomEditorModule.otherRoutes.value) return emptyList()
        if (room !== othersRoom || RoomEditor.route != othersOf || othersRevision != WaypointStore.revision) {
            othersRoom = room; othersOf = RoomEditor.route; othersRevision = WaypointStore.revision
            others = RouteRules.others(WaypointStore.editable(room).orEmpty(), othersOf).map { it.copy(blockPos = room.getRealCoords(it.blockPos), aabb = room.getRealAABB(it.aabb)) }
        }
        return others
    }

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
    private var labelRgba = IntArray(8)

    fun visible(room: DungeonRoom): List<DungeonWaypoint> {
        val source = RouteView.shown(room)
        val noLong = hidesLong()
        val fade = if (highlights()) DungeonWaypoints.laterOpacity else 0
        if (room === this.room && source === builtFrom && noLong == builtLong && fade == builtFade) return shown
        builtFade = fade
        ownNext = null
        builtFrom = source
        builtLong = noLong
        this.room = room
        // set: same waypoint in two packs drawn once
        val set = LinkedHashSet<DungeonWaypoint>()
        val joined = ArrayList<Line>()
        val packs = if (noLong) WaypointRules.withoutLong(source) else source
        val all = if (fade == 0) emptyList() else packs.flatten()
        val looked = HashMap<DungeonWaypoint, NextStep.Look>()
        for ((i, list) in packs.withIndex()) {
            val numbers = WaypointRules.numbers(list)
            val way = if (fade == 0) null else way(room, i, source)
            val next = way?.next(list)
            val listLooks = if (way == null) null else NextStep.looks(list, next, all)
            for (w in list) {
                val copy = w.copy(blockPos = room.getRealCoords(w.blockPos), aabb = room.getRealAABB(w.aabb), order = numbers[w], isClicked = way?.gone(w) ?: w.isClicked)
                set += copy
                if (listLooks != null) looked.merge(copy, listLooks[w] ?: NextStep.Look.PLAIN, ::maxOf)
                if (w === next && RouteView.packs[i] == DungeonWaypoints.editPackId) ownNext = copy
            }
            WaypointRules.legs(list) { way?.gone(it) ?: it.isClicked }.mapTo(joined) {
                val rgba = if (way == null || it.target === next) it.to.color.rgba else it.to.color.multiplyAlphaRgba(fade / 100f)
                Line(anchor(room, it.from), anchor(room, it.to), rgba, it.walk)
            }
        }
        lines = joined
        room.waypoints = set
        shown = if (set.isEmpty()) emptyList() else set.toList()
        looks = if (fade == 0) null else Array(shown.size) { looked.getValue(shown[it]) }
        return shown
    }

    fun highlights() = !DungeonWaypoints.editing && when (DungeonWaypoints.highlightNext) {
        DungeonWaypoints.HighlightNextStep.OFF -> false
        DungeonWaypoints.HighlightNextStep.ROOM_EDITOR -> RoomEditor.here
        DungeonWaypoints.HighlightNextStep.EVERYWHERE -> true
    }

    private fun way(room: DungeonRoom, i: Int, source: List<List<DungeonWaypoint>>): RouteProgress =
        NextStep.way(room.data?.name.orEmpty(), RouteView.packs[i], source[i].firstOrNull { it.route != null }?.route)

    // the edit pack's, numbered as shown; null = no more, or not highlighted
    fun nextStep(room: DungeonRoom): DungeonWaypoint? { visible(room); return ownNext }

    // the edit pack's route and what it shows, whatever is highlighted
    fun ownWay(room: DungeonRoom): Pair<RouteProgress, List<DungeonWaypoint>>? = ways(room).getOrNull(RouteView.packs.indexOf(DungeonWaypoints.editPackId))
    fun current(room: DungeonRoom): DungeonWaypoint? = ownWay(room)?.let { (way, list) -> way.next(list) }

    // as of the last frame
    fun nextDrawn(room: DungeonRoom): DungeonWaypoint? = if (room === this.room) ownNext else null

    fun source(room: DungeonRoom) = RouteView.shown(room)

    // each pack's route with what it shows
    fun ways(room: DungeonRoom): List<Pair<RouteProgress, List<DungeonWaypoint>>> {
        val source = RouteView.shown(room)
        return (if (hidesLong()) WaypointRules.withoutLong(source) else source).mapIndexed { i, list -> way(room, i, source) to list }
    }

    // where you stand for a landing or walk point, else the middle of its box
    private fun anchor(room: DungeonRoom, w: DungeonWaypoint): Vec3 {
        val pos = room.getRealCoords(w.blockPos)
        if (w.type?.warps == true || w.type == WaypointType.WALK) return Vec3(pos.x + 0.5, pos.y + 1.05, pos.z + 0.5)
        return room.getRealAABB(w.aabb).move(pos).center
    }

    private fun showsLines() = when (DungeonWaypoints.routeLines) {
        DungeonWaypoints.RouteLines.OFF -> false
        DungeonWaypoints.RouteLines.ROOM_EDITOR -> RoomEditor.here
        DungeonWaypoints.RouteLines.EVERYWHERE -> true
    }

    private fun hidesLong() = DungeonWaypoints.hideLong && !RoomEditor.editing

    // as the packs hold them (visible = copies in world coordinates)
    fun active(room: DungeonRoom): List<DungeonWaypoint> = RouteView.shown(room).let { packs -> if (hidesLong()) WaypointRules.withoutLong(packs) else packs }.flatten()
    fun shows(room: DungeonRoom, w: DungeonWaypoint): Boolean = active(room).any { it === w }

    fun render(event: RenderExtractEvent) {
        val room = DungeonUtils.currentRoom ?: return
        // the frame a room photo is taken from
        if (!DungeonUtils.inClear || RoomPhotos.taking) return
        val list = visible(room)
        val others = others(room)
        if ((list.isNotEmpty() || others.isNotEmpty()) && !(DungeonWaypoints.hideWhenDone && room.checkmark == MapCheckmark.GREEN)) {
            val noDepth = DungeonWaypoints.disableDepth
            val withLines = showsLines()
            if (boxesFor !== list || boxesNoDepth != noDepth || boxesLines != withLines || boxesOthers !== others) { boxesOthers = others; boxesFor = list; boxesNoDepth = noDepth; boxesLines = withLines; boxesVer++ }
            boxesLayer.draw(event, OverlayKeys.versioned(OverlayKeys.L_ROOM_WAYPOINTS, boxesVer)) { batch ->
                fillBoxes(batch, list, looks, noDepth)
                for (w in others) if (!w.color.isTransparent) batch.outline(w.aabb.move(w.blockPos), w.color.multiplyAlphaRgba(0.25f), depth = w.depth && !noDepth)
                if (withLines) for (l in lines) if (l.walk) dashes(batch, l) else batch.segment(l.a, l.b, l.rgba)
            }

            val scale = DungeonWaypoints.titleScale
            val numbered = DungeonWaypoints.numberEtherwarps
            if (labelsFor !== list || labelScale != scale || labelNumbered != numbered) fillLabels(list, scale, numbered)
            for (i in 0 until labelCount) event.drawText(labelText[i]!!, labelPos[i]!!, scale, labelDepth[i], labelRgba[i])
        }
        if (DungeonWaypoints.editing) WaypointEditor.drawCursor(event)
        if (RoomEditor.editing) { RouteCover.drawMissing(event, room); RoomMarks.draw(event, room) }
    }

    private fun fillBoxes(boxes: BoxBatch, list: List<DungeonWaypoint>, looks: Array<NextStep.Look>?, noDepth: Boolean) {
        for ((i, w) in list.withIndex()) {
            if (w.isClicked || w.color.isTransparent) continue
            val box = w.aabb.move(w.blockPos)
            val depth = w.depth && !noDepth
            when (looks?.get(i)) {
                NextStep.Look.FADED -> {
                    val rgba = w.color.multiplyAlphaRgba(builtFade / 100f)
                    if (w.filled) boxes.filled(box, rgba, depth) else boxes.outline(box, rgba, depth = depth)
                    continue
                }
                NextStep.Look.NEXT -> {
                    if (w.filled) boxes.filled(box, w.color, depth) else boxes.filled(box.inflate(0.00005), w.color.multiplyAlphaRgba(0.3f), depth)
                    boxes.outline(box, w.color, depth = depth)
                    continue
                }
                else -> {}
            }
            if (w.filled) boxes.filled(box, w.color, depth = depth) else boxes.outline(box, w.color, depth = depth)
        }
    }

    private fun dashes(boxes: BoxBatch, l: Line) {
        val way = l.b.subtract(l.a)
        val n = (way.length() / 0.6).toInt().coerceIn(1, 100)
        for (i in 0 until n) boxes.segment(l.a.add(way.scale(i.toDouble() / n)), l.a.add(way.scale((i + 0.55) / n)), l.rgba)
    }

    private fun fillLabels(list: List<DungeonWaypoint>, scale: Float, numbered: Boolean) {
        labelsFor = list
        labelScale = scale
        labelNumbered = numbered
        if (labelText.size < list.size) {
            labelText = arrayOfNulls(list.size)
            labelPos = arrayOfNulls(list.size)
            labelDepth = BooleanArray(list.size)
            labelRgba = IntArray(list.size)
        }
        var n = 0
        var warp = 0
        // the text shader leaves out what is under a tenth
        val faded = ((builtFade / 100f).coerceAtLeast(0.12f) * 255).toInt() shl 24 or 0xFFFFFF
        for ((i, w) in list.withIndex()) {
            if (w.type == WaypointType.ETHERWARP) warp++
            val label = WaypointRules.label(w, w.order)
            val title = if (w.order == null && numbered && w.type == WaypointType.ETHERWARP) label?.let { "§6$warp §r$it" } ?: "§6$warp" else label ?: continue
            if (w.isClicked) continue
            labelText[n] = title
            labelPos[n] = w.blockPos.center.add(0.0, 0.1 * scale, 0.0)
            labelDepth[n] = w.depth
            labelRgba[n] = if (looks?.get(i) == NextStep.Look.FADED) faded else -1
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
        if (key.type != InputConstants.Type.MOUSE || mc.gui.screen() != null) return
        if (key.value == InputConstants.MOUSE_BUTTON_MIDDLE) return middleClick(event)
        val right = key.value == InputConstants.MOUSE_BUTTON_RIGHT
        if (right || key.value == InputConstants.MOUSE_BUTTON_LEFT) RoomTools.held()?.let { event.cancel(); return RoomTools.click(it, right) }
        if (key.value != InputConstants.MOUSE_BUTTON_RIGHT) return
        // Room Editor: a right click uses the item in hand
        if (RoomEditor.editing) return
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
        val old = ownAt(room, own, rel)
        if (DungeonWaypoints.allowTextEdit && mc.player?.isCrouching == true) {
            val box = room.getRelativeAABB(boxAt(pos))
            mc.gui.setScreen(TextPromptScreen("Waypoint Name") { text ->
                mc.gui.setScreen(null)
                // the pack may have been read again or switched while typing
                if (WaypointStore.editable(room) !== own) return@TextPromptScreen modMessage("§cYour waypoints changed meanwhile, try again.")
                val at = own.indexOfFirst { it === old }
                val made = newWaypoint(rel, box, text)
                if (old != null && at >= 0) own[at] = made.copy(route = old.route, order = old.order, entries = old.entries, fallback = old.fallback, long = old.long, hideText = old.hideText, link = old.link)
                else RoomEditor.addStep(name, own, made, route, numbersNext())
                devMessage("Added waypoint with $text at $rel")
                WaypointStore.roomEdited(room)
            })
            return
        }
        if (old != null && RoomEditor.removeStep(name, own, old)) {
            devMessage("Removed waypoint at $rel")
        } else {
            RoomEditor.addStep(name, own, newWaypoint(rel, room.getRelativeAABB(boxAt(pos))), route, numbersNext())
            devMessage("Added waypoint at $rel")
        }
        WaypointStore.roomEdited(room)
    }

    // on one of the edit pack's waypoints: its page. In the Room Editor, anywhere else: a new one
    private fun middleClick(event: InputEvent) {
        if (!DungeonWaypoints.editing) return
        if (RoomEditor.editing) event.cancel()
        val room = DungeonUtils.currentRoom ?: return
        val pos = target() ?: return
        val own = WaypointStore.editable(room) ?: return
        val rel = room.getRelativeCoords(pos)
        if (RoomEditor.editing) RoomEditor.moving?.let { return moveTo(room, own, it, pos, rel) }
        val old = ownAt(room, own, rel)
        // a route takes its own step on an always shown secret; that one's page: while editing Always Shown
        val secretOfAll = RoomEditor.editing && RoomEditor.route != null && old?.route == null && old?.isSecret == true && old.secretKind != null
        if (old != null && !secretOfAll) {
            event.cancel()
            mc.gui.setScreen(WaypointScreen(room, own, old))
        } else if (!secretOfAll && WaypointView.visible(room).any { it.blockPos == pos }) {
            modMessage("§eThat waypoint belongs to another active pack. Switch edit packs to change it.")
        } else if (RoomEditor.editing) {
            RoomEditor.addStep(room.data?.name ?: return, own, newWaypoint(rel, room.getRelativeAABB(boxAt(pos))), RouteView.routeOf(room), numbersNext())
            WaypointStore.roomEdited(room)
        }
    }

    private fun ownAt(room: DungeonRoom, own: List<DungeonWaypoint>, rel: BlockPos) =
        own.filter { it.blockPos == rel && WaypointView.shows(room, it) }.maxByOrNull { if (it.route != null) 1 else 0 }

    // keeps its text, link, number and look; a box or kind of secret taken from the old block is the new one's
    private fun moveTo(room: DungeonRoom, own: MutableList<DungeonWaypoint>, w: DungeonWaypoint, pos: BlockPos, rel: BlockPos) {
        if (rel != w.blockPos && WaypointView.visible(room).any { it.blockPos == pos }) return modMessage("§cThere is a waypoint here already.")
        RoomEditor.moving = null
        if (rel == w.blockPos) return modMessage("§7Not moved.")
        val fitted = fitted(room, w)
        val to = w.copy(
            blockPos = rel, aabb = if (fitted) room.getRelativeAABB(blockBox(pos)) else w.aabb,
            secretKind = if (w.isSecret) secretKindAt(pos) ?: w.secretKind else w.secretKind,
        )
        val others = WaypointView.active(room).filter { o -> own.none { it === o } }
        if (!WaypointRules.move(own, w, to, others)) return modMessage("§cYour waypoints changed meanwhile, try again.")
        if (w.isSecret && others.any { it.link == w.blockPos } && others.none { it.isSecret && it.blockPos == w.blockPos }) modMessage("§eAnother active pack has a waypoint linked to this secret: that link stays where it was.")
        WaypointStore.roomEdited(room)
    }

    private fun fitted(room: DungeonRoom, w: DungeonWaypoint) = room.getRelativeAABB(blockBox(room.getRealCoords(w.blockPos))) == w.aabb

    fun copyAtTarget(cut: Boolean) {
        val room = DungeonUtils.currentRoom ?: return
        val own = WaypointStore.editable(room) ?: return
        val w = target()?.let { ownAt(room, own, room.getRelativeCoords(it)) } ?: return modMessage("§7Look at a waypoint of your pack to ${if (cut) "cut" else "copy"} it.")
        RoomTools.clip = RoomClip(w, fitted(room, w), if (w.route != null) w.order != null else DungeonWaypoints.numbered(w.type, w.custom))
        RoomEditor.moving = null
        if (cut) {
            if (!RoomEditor.removeStep(room.data?.name ?: return, own, w)) return
            WaypointStore.roomEdited(room)
        }
        modMessage("§7${if (cut) "Cut" else "Copied"}: §f${RoomTools.clipName()}")
    }

    fun pasteAtTarget() {
        val clip = RoomTools.clip ?: return modMessage("§7Nothing copied yet.")
        val room = DungeonUtils.currentRoom ?: return
        val own = WaypointStore.editable(room) ?: return
        val pos = target() ?: return
        if (WaypointView.visible(room).any { it.blockPos == pos }) return modMessage("§cThere is a waypoint here already.")
        RoomEditor.addStep(room.data?.name ?: return, own, clip.on(room.getRelativeCoords(pos), room.getRelativeAABB(blockBox(pos)), secretKindAt(pos)), RouteView.routeOf(room), clip.numbered)
        WaypointStore.roomEdited(room)
    }

    fun insertAtTarget() {
        val room = DungeonUtils.currentRoom ?: return
        val own = WaypointStore.editable(room) ?: return
        RoomEditor.insertAfter(room.data?.name ?: return, own, target()?.let { ownAt(room, own, room.getRelativeCoords(it)) })
    }

    fun stepAtTarget(room: DungeonRoom, own: List<DungeonWaypoint>): DungeonWaypoint? = target()?.let { ownAt(room, own, room.getRelativeCoords(it)) }?.takeIf { it.order != null }

    private fun numbersNext(): Boolean = with(DungeonWaypoints) { numbered(waypointType, nextCustom) }

    private fun secretKindAt(pos: BlockPos): SecretKind? = when (mc.level?.getBlockState(pos)?.block) {
        is ChestBlock -> SecretKind.CHEST
        is LeverBlock -> SecretKind.LEVER
        is AbstractSkullBlock -> if (DungeonUtils.isRedstoneKey(pos)) SecretKind.KEY else SecretKind.ESSENCE
        net.minecraft.world.level.block.Blocks.REDSTONE_BLOCK -> SecretKind.KEY_SOCKET
        else -> null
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
        rel, DungeonWaypoints.color.copy(), DungeonWaypoints.filled, DungeonWaypoints.depthCheck, box, title?.ifBlank { null },
        DungeonWaypoints.waypointType.takeIf { it != WaypointType.NONE },
        secretKind = if (DungeonWaypoints.waypointType == WaypointType.SECRET) DungeonUtils.currentRoom?.let { secretKindAt(it.getRealCoords(rel)) } else null,
        custom = DungeonWaypoints.nextCustom,
    )

    private fun blockBox(pos: BlockPos): AABB = pos.getBlockBounds() ?: AABB(BlockPos.ZERO)

    private fun boxAt(pos: BlockPos): AABB = with(DungeonWaypoints) {
        if (useBlockSize) blockBox(pos)
        else AABB(BlockPos.ZERO).inflate((sizeX - 1.0) / 2.0, (sizeY - 1.0) / 2.0, (sizeZ - 1.0) / 2.0)
    }
}
