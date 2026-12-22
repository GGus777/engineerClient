package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.mobs.MobPack
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import net.minecraft.core.BlockPos
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoomMechanicsTest {
    private val dir = Path.of("src/resources/assets/engineerclient/dungeonpack/packs")
    private val pack = RoomPack.load(dir)!!
    private val plans = pack.designs.map { it.name }.distinct().map { n -> assertNotNull(RoomPlan.of(pack, n, RoomVariants.variants(pack, n).first(), true), n) }

    private fun at(plan: RoomPlan, p: BlockPos): String =
        plan.edits.lastOrNull { it.x == p.x && it.y == p.y && it.z == p.z }?.state ?: plan.instance.stateAt(p.x, p.y, p.z) ?: "minecraft:air"

    @Test fun everyMechanismHasItsLeverAndSomethingToOpen() {
        val noLever = ArrayList<String>()
        val nothing = ArrayList<String>()
        var n = 0
        for (plan in plans) for (l in plan.instance.design.levers) {
            val pos = RoomSpots.world(plan.instance, l.pos)
            val opens = RoomSpots.opens(plan.instance, pos) ?: continue
            n++
            assertEquals(l.opens.size, opens.size)
            if ("lever" !in at(plan, pos)) noLever += "${plan.name}@${l.pos}=${at(plan, pos)}"
            if (opens.all { at(plan, it) == "minecraft:air" }) nothing += "${plan.name}@${l.pos}"
        }
        println("[ROOMLEVERS] levers=$n noLever=$noLever nothing=$nothing")
        assertEquals(listOf("Tic Tac Toe"), noLever.map { it.substringBefore('@') }, "a mechanism's lever is in the built room; that one is the puzzle's own")
        assertEquals(emptyList(), nothing, "a mechanism has blocks to open")
        assertTrue(n >= 45, "$n")
    }

    @Test fun anyOtherBlockOpensNothing() {
        val plan = plans.first { it.instance.design.levers.any { l -> l.opens.isNotEmpty() } }
        assertNull(RoomSpots.opens(plan.instance, RoomSpots.world(plan.instance, plan.instance.design.levers.first().pos).above()))
    }

    @Test fun cryptsAndWallsAreToldApart() {
        var crypts = 0
        var walls = 0
        for (plan in plans) {
            val d = plan.instance.design
            for (g in d.crypts) {
                val cells = g.map { RoomSpots.world(plan.instance, it) }
                val b = assertNotNull(RoomSpots.boom(plan.instance, cells.first()), plan.name)
                if (cells.first() in b.cells && b.crypt) crypts++
                val m = RoomSpots.cryptMiddle(cells)
                assertTrue(m.x > cells.minOf { it.x } && m.x < cells.maxOf { it.x } + 1 && m.z > cells.minOf { it.z } && m.z < cells.maxOf { it.z } + 1, plan.name)
            }
            for (g in d.superboomWalls) if (!assertNotNull(RoomSpots.boom(plan.instance, RoomSpots.world(plan.instance, g.first())), plan.name).crypt) walls++
        }
        println("[ROOMBOOM] crypts=$crypts/${plans.sumOf { it.instance.design.crypts.size }} walls=$walls/${plans.sumOf { it.instance.design.superboomWalls.size }}")
        assertEquals(plans.sumOf { it.instance.design.crypts.size }, crypts)
        assertEquals(plans.sumOf { it.instance.design.superboomWalls.size }, walls)
    }

    // ADR: 0.2 a tick after a short hang, about 6.3 blocks down when it goes
    @Test fun openedBlocksDropAsRecorded() {
        assertEquals(0.0, RoomMechanics.drop(6))
        assertEquals(1.0, RoomMechanics.drop(12), 1e-9)
        assertEquals(6.2, RoomMechanics.drop(39), 0.3)
    }

    @Test fun healthReadsAsOnHypixel() {
        assertEquals("512.6k", MobTagText.hp(512_600.0))
        assertEquals("1.3M", MobTagText.hp(1_300_000.0))
        assertEquals("1M", MobTagText.hp(1_000_000.0))
        assertEquals("999.9k", MobTagText.hp(999_999.0))
        assertEquals("0", MobTagText.hp(0.0))
        val undead = assertNotNull(MobPack.load(dir)!!.archetypes.firstOrNull { it.id == "crypt_undead" })
        assertEquals("§2\uE084§r§6\uE083 §r§cCrypt Undead§r §a512.6k§r§c❤", MobTagText.of(undead, 512_600.0, 512_600.0))
        assertEquals("§e", MobTagText.of(undead, 200_000.0, 512_600.0)!!.substringAfter("Undead§r ").take(2))
    }
}
