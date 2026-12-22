package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.DoorKind
import com.engineerclient.dungeonpack.pack.Rot
import com.engineerclient.dungeonpack.pack.rooms.Placement
import com.engineerclient.dungeonpack.pack.rooms.RoomDesign
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.engineerclient.dungeonpack.rooms.DoorGeometry
import com.engineerclient.dungeonpack.rooms.Edit
import com.engineerclient.dungeonpack.rooms.RegionEdits
import com.engineerclient.dungeonpack.rooms.RoomInstance
import com.engineerclient.dungeonpack.rooms.Slot

// The one room the Room Editor builds, where Hypixel could have put it: map scan and room names work as in a run. Pure; blocks go in by RoomBuild.
class RoomPlan(val name: String, val variant: RoomVariant, val instance: RoomInstance, val edits: List<Edit>, val spawn: Spawn) {
    class Spawn(val x: Double, val y: Double, val z: Double, val yaw: Float)

    companion object {
        // first tile (1,1): a gap to every side, and a 1x4 still fits
        private const val AT = 1
        private const val FLOOR = 69
        private const val INSIDE = 4

        // null = the pack has no blocks for it
        fun of(pack: RoomPack, name: String, variant: RoomVariant, allDoors: Boolean): RoomPlan? {
            val design = pack.design(variant.version.design) ?: return null
            val volume = pack.volumeFor(design, variant.version.variant) ?: return null
            val rot = if (design.rotations.isEmpty() || Rot.SOUTH in design.rotations) Rot.SOUTH else design.rotations.first()
            val placement = design.place(rot, Placement.tilesFor(design.shape, rot, AT, AT))
            val room = RoomInstance(design, volume, placement)
            val open = if (allDoors) RoomVariants.doors(design) else listOf(variant.door)
            val doors = LinkedHashMap<Slot, DoorKind>()
            for (d in open) d.slot(placement)?.let { doors[it] = kind(design) }
            return RoomPlan(name, variant, room, RegionEdits.build(listOf(room), doors, keepSecrets = true), spawn(room, variant.door))
        }

        private fun kind(design: RoomDesign) = if (design.type == "entrance") DoorKind.ENTRANCE else DoorKind.NORMAL

        private fun spawn(room: RoomInstance, door: RoomDoor): Spawn {
            val p = room.placement
            val (x, z) = door.spot(p)
            val (dx, dz, yaw) = when (DoorGeometry.turn(door.side, p.quarterTurns)) {
                'N' -> Triple(0, INSIDE, 0f)
                'S' -> Triple(0, -INSIDE, 180f)
                'E' -> Triple(-INSIDE, 0, 90f)
                else -> Triple(INSIDE, 0, -90f)
            }
            val sx = x + dx
            val sz = z + dz
            val y = (FLOOR..FLOOR + 40).firstOrNull { !room.isSolid(sx, it, sz) && !room.isSolid(sx, it + 1, sz) } ?: FLOOR
            return Spawn(sx + 0.5, y.toDouble(), sz + 0.5, yaw)
        }
    }
}
