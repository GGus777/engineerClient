package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.engineerclient.dungeonpack.pack.secrets.SecretPack
import com.engineerclient.dungeonpack.pack.secrets.SecretSpawn
import com.engineerclient.dungeonpack.pack.secrets.SecretType
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RoomSecretsTest {
    private val pack = RoomPack.load(Path.of("src/resources/assets/engineerclient/dungeonpack/packs"))!!
    private val secrets = SecretPack.bundled
    // one plan per way the room can be turned
    private val plans = pack.designs.map { it.name }.distinct().flatMap { n ->
        RoomVariants.variants(pack, n).map { assertNotNull(RoomPlan.of(pack, n, it, true), n) }.distinctBy { it.instance.placement.quarterTurns.mod(4) }
    }.filter { secrets.design(it.instance.design.id) != null }

    private val edited = plans.associateWith { p -> p.edits.associate { BlockPos(it.x, it.y, it.z) to it.state } }
    private fun at(plan: RoomPlan, p: BlockPos): String = edited.getValue(plan)[p] ?: plan.instance.stateAt(p.x, p.y, p.z) ?: "minecraft:air"
    private fun design(plan: RoomPlan) = secrets.design(plan.instance.design.id)!!

    @Test fun everySecretHasAFreePlace() {
        val blocked = sortedSetOf<String>()
        var n = 0
        for (plan in plans) {
            val cleared = SecretSpots.cleared(plan.instance, design(plan)).filterTo(HashSet()) { SecretSpots.isBaked(at(plan, it)) }
            for (s in SecretSpots.of(plan.instance, design(plan))) {
                n++
                if (s.pos !in cleared && at(plan, s.pos) != "minecraft:air") blocked += "${plan.name} ${s.id} ${s.type} ${at(plan, s.pos)}"
            }
        }
        println("[ROOMSECRETS] plans=${plans.size} secrets=$n blocked=$blocked")
        assertEquals(emptySet<String>(), blocked)
    }

    @Test fun theCountReachesTheRoomsTotal() {
        val short = plans.distinctBy { it.name }.filter { p -> SecretSpots.of(p.instance, design(p)).count { it.counts } != design(p).max }.map { it.name }.toSortedSet()
        println("[ROOMSECRETS] short=$short")
        // the pack doesn't know all of theirs
        assertTrue(short.size <= 9, "$short")
        assertFalse("Golden Oasis" in short)
    }

    @Test fun aLockedChestHasItsLeverInTheRoom() {
        var n = 0
        for (plan in plans) for (s in SecretSpots.of(plan.instance, design(plan))) if (s.type == SecretType.LOCKED_CHEST) {
            assertTrue("lever" in at(plan, assertNotNull(s.lever, "${plan.name} ${s.id}")), "${plan.name} ${s.id} ${at(plan, s.lever)}")
            n++
        }
        assertTrue(n >= 47)
    }

    @Test fun aSecretComesFromItsMeasuredDistance() {
        val s = plans.flatMap { SecretSpots.of(it.instance, design(it)) }.first { it.spawn == SecretSpawn.APPROACH && it.radius >= 5 }
        val corner = Vec3(s.pos.x.toDouble(), s.pos.y.toDouble(), s.pos.z.toDouble())
        assertTrue(SecretSpots.near(s, corner.add(s.radius, 0.0, 0.0)))
        assertFalse(SecretSpots.near(s, corner.add(s.radius + 0.01, 0.0, 0.0)))
    }

    @Test fun aKeyRoomHasAPlaceForTheKeyAndSomethingToOpen() {
        var n = 0
        for (plan in plans) {
            val key = design(plan).key ?: continue
            n++
            assertTrue(at(plan, RoomSpots.world(plan.instance, key.socket)).let { "redstone_block" in it || it == "minecraft:air" }, plan.name)
            assertTrue(key.cells.any { (p, _) -> at(plan, RoomSpots.world(plan.instance, p)) != "minecraft:air" }, plan.name)
        }
        assertTrue(n >= 3)
    }
}
