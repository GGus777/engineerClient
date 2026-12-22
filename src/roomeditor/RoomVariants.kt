package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.DungeonFrame
import com.engineerclient.dungeonpack.pack.Tile
import com.engineerclient.dungeonpack.pack.doors.DoorPack
import com.engineerclient.dungeonpack.pack.rooms.Placement
import com.engineerclient.dungeonpack.pack.rooms.RoomDesign
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.engineerclient.dungeonpack.rooms.DoorGeometry
import com.engineerclient.dungeonpack.rooms.Slot

// A side of a room a door can be on, in the room's own (canonical) frame: same key however the room is turned.
data class RoomDoor(val tile: Tile, val side: Char) {
    val key: String get() = "${tile.x},${tile.z},$side"

    // null = grid edge
    fun slot(p: Placement): Slot? {
        val t = p.worldTileOf(tile.x, tile.z)
        return DoorGeometry.slotOf(t.x, t.z, DoorGeometry.turn(side, p.quarterTurns))
    }

    // block column in the gap, middle of the opening
    fun spot(p: Placement): Pair<Int, Int> {
        val t = p.worldTileOf(tile.x, tile.z)
        val cx = DungeonFrame.tileCentre(t.x)
        val cz = DungeonFrame.tileCentre(t.z)
        return when (DoorGeometry.turn(side, p.quarterTurns)) {
            'N' -> cx to cz - 16
            'S' -> cx to cz + 16
            'E' -> cx + 16 to cz
            else -> cx - 16 to cz
        }
    }
}

// One recorded build of a room: a design, or a design with a recorded patch. id is what packs save.
data class RoomVersion(val design: String, val variant: String?) {
    val id: String get() = if (variant == null) design else "$design/$variant"
}

// A room as you can come into it: door + build. The build is left out of the key of rooms that only have one.
data class RoomVariant(val door: RoomDoor, val version: RoomVersion, val single: Boolean) {
    val key: String get() = if (single) door.key else "${door.key}@${version.id}"
}

object RoomVariants {
    private val SIDES = mapOf('N' to "North", 'E' to "East", 'S' to "South", 'W' to "West")

    // farthest from the middle of a doorway that still counts as walking in through it
    private const val REACH = 7.0

    // sides seen with a door in recorded runs; a room with none recorded offers every outer side
    fun doors(design: RoomDesign, pack: DoorPack = DoorPack.bundled): List<RoomDoor> {
        val seen = design.slots.filter { it.open || pack.side(design.id, it.tile.x, it.tile.z, it.side)?.open != null }
        return seen.ifEmpty { design.slots }.map { RoomDoor(it.tile, it.side) }.distinct()
    }

    // "state" patches (a puzzle's random start, a flipped lever) are not builds
    fun versions(pack: RoomPack, name: String): List<RoomVersion> = pack.designsByName(name).flatMap { d ->
        listOf(RoomVersion(d.id, null)) + d.variants.filter { it.kind == "recorded" }.map { RoomVersion(d.id, it.id) }
    }

    fun variants(pack: RoomPack, name: String, doors: DoorPack = DoorPack.bundled): List<RoomVariant> {
        val versions = versions(pack, name)
        return versions.flatMap { v -> doors(pack.design(v.design)!!, doors).map { RoomVariant(it, v, versions.size == 1) } }
    }

    // Tiles a build doesn't change have the base build's core, so one that names another build decides. null = no known core.
    fun versionOf(pack: RoomPack, name: String, cores: Collection<Int>): RoomVersion? {
        val versions = versions(pack, name)
        val found = cores.mapNotNull { pack.designByCore(it) }
            .map { c -> RoomVersion(c.design, c.variant).takeIf { it in versions } ?: RoomVersion(c.design, null) }.filter { it in versions }
        return found.firstOrNull { it != versions.first() } ?: found.firstOrNull()
    }

    // Doorway (x, z) is standing in, null if none is near (leapt or warped in).
    fun doorAt(design: RoomDesign, placement: Placement, x: Double, z: Double, pack: DoorPack = DoorPack.bundled): RoomDoor? =
        doors(design, pack).map { d -> d to d.spot(placement).let { (dx, dz) -> Math.hypot(dx + 0.5 - x, dz + 0.5 - z) } }
            .filter { it.second <= REACH }.minByOrNull { it.second }?.first

    // The door between this room and the one I was in: I stand in it, or the map has it (warped through); without one (first room, leapt), the one I stand in.
    fun doorFrom(design: RoomDesign, placement: Placement, from: List<Tile>, x: Double, z: Double, pack: DoorPack = DoorPack.bundled, joined: (Tile, Tile) -> Boolean): RoomDoor? {
        fun far(d: RoomDoor) = d.spot(placement).let { (dx, dz) -> Math.hypot(dx + 0.5 - x, dz + 0.5 - z) }
        val shared = doors(design, pack).filter { d ->
            val s = d.slot(placement) ?: return@filter false
            DungeonFrame.slotTiles(s.axis, s.tx, s.tz).let { (a, b) -> (a in from || b in from) && (far(d) <= REACH || joined(a, b)) }
        }
        return shared.minByOrNull(::far) ?: doorAt(design, placement, x, z, pack)
    }

    fun label(design: RoomDesign, door: RoomDoor): String {
        val side = SIDES[door.side] ?: "?"
        val same = design.slots.filter { it.side == door.side }.sortedWith(compareBy({ it.tile.x }, { it.tile.z }))
        return if (same.size <= 1) "$side door" else "$side door ${same.indexOfFirst { it.tile == door.tile } + 1}"
    }
}
