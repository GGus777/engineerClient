package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.DungeonFrame
import com.engineerclient.dungeonpack.pack.rooms.RoomCore
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val AIR = "minecraft:air"

class RoomPlanTest {
    private val pack = RoomPack.load(Path.of("src/resources/assets/engineerclient/dungeonpack/packs"))!!
    private val named: Map<Int, String> = JsonParser.parseString(Files.readString(Path.of("src/resources/assets/engineerclient/rooms.json"))).asJsonArray
        .flatMap { r -> r.asJsonObject.getAsJsonArray("cores").map { it.asInt to r.asJsonObject["name"].asString } }.toMap()
    private val names = pack.designs.map { it.name }.distinct()

    @Test fun everyRoomBuildsFromItsFirstVariant() {
        val unnamed = ArrayList<String>()
        val blind = ArrayList<String>()
        val falling = ArrayList<String>()
        for (n in names) {
            val v = RoomVariants.variants(pack, n)
            assertTrue(v.isNotEmpty(), n)
            assertEquals(v.size, v.map { it.key }.distinct().size, "$n keys")
            val plan = assertNotNull(RoomPlan.of(pack, n, v.first(), allDoors = true), n)
            val room = plan.instance
            val edits = HashMap<Triple<Int, Int, Int>, String>()
            for (e in plan.edits) edits[Triple(e.x, e.y, e.z)] = e.state
            fun at(x: Int, y: Int, z: Int) = edits[Triple(x, y, z)] ?: room.stateAt(x, y, z)
            val cores = room.placement.tiles().map { t -> RoomCore.ofStates { y -> at(DungeonFrame.tileCentre(t.x), y, DungeonFrame.tileCentre(t.z)) } }
            if (cores.none { named[it] == n }) unnamed += n
            // as DungeonRoom.get1x1Rotation: a corner at the height of the middle column's top
            val mid = room.placement.tiles().first()
            val roof = (140 downTo 12).first { y -> (at(DungeonFrame.tileCentre(mid.x), y, DungeonFrame.tileCentre(mid.z)) ?: AIR).let { it != AIR && it != "minecraft:gold_block" } }
            if (room.design.shape == "1x1" && listOf(0 to 0, 30 to 0, 0 to 30, 30 to 30).none { (dx, dz) ->
                    at(room.placement.originX + dx, roof, room.placement.originZ + dz)?.startsWith("minecraft:blue_terracotta") == true }) blind += n
            assertTrue(DungeonFrame.tileOf(plan.spawn.x, plan.spawn.z) in room.placement.tiles(), "$n spawn")
            val under = (1..4).any { d -> (at(plan.spawn.x.toInt() - 1, plan.spawn.y.toInt() - d, plan.spawn.z.toInt() - 1) ?: AIR) != AIR }
            if (!under) falling += n
        }
        println("[ROOMPLAN] rooms=${names.size} variants=${names.sumOf { RoomVariants.variants(pack, it).size }} unnamed=$unnamed noClay=$blind falling=$falling")
        assertEquals(emptyList(), unnamed, "the map scan names every room")
        assertEquals(emptyList(), blind, "the map scan finds every 1x1's rotation")
        assertEquals(emptyList(), falling, "every room has ground where you start")
    }

    @Test fun comingInByADoorNamesIt() {
        for (n in names) for (v in RoomVariants.variants(pack, n).filter { it.version.variant == null }) {
            val p = RoomPlan.of(pack, n, v, allDoors = false)!!
            assertEquals(v.door, RoomVariants.doorAt(p.instance.design, p.instance.placement, p.spawn.x, p.spawn.z), "$n ${v.key}")
        }
    }

    // etherwarped deep into the room: the room before says which door
    @Test fun roomBeforeNamesTheDoor() {
        for (n in names) for (v in RoomVariants.variants(pack, n).filter { it.version.variant == null }) {
            val p = RoomPlan.of(pack, n, v, allDoors = false)!!.instance
            val s = v.door.slot(p.placement)!!
            val before = DungeonFrame.slotTiles(s.axis, s.tx, s.tz).let { (a, b) -> if (a in p.placement.tiles()) b else a }
            val far = p.placement.tiles().last()
            assertEquals(v.door, RoomVariants.doorFrom(p.design, p.placement, listOf(before), DungeonFrame.tileCentre(far.x) + 0.5, DungeonFrame.tileCentre(far.z) + 0.5, joined = { a, b -> before in listOf(a, b) && v.door.tile.let { p.placement.worldTileOf(it.x, it.z) } in listOf(a, b) }), "$n ${v.key}")
        }
    }

    @Test fun middleOfARoomIsNoDoor() {
        val p = RoomPlan.of(pack, "Admin", RoomVariants.variants(pack, "Admin").first(), true)!!
        val t = p.instance.placement.tiles().first()
        assertEquals(null, RoomVariants.doorAt(p.instance.design, p.instance.placement, DungeonFrame.tileCentre(t.x) + 0.5, DungeonFrame.tileCentre(t.z) + 0.5))
    }
}
