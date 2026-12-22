package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.mobs.MobPack
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RoomMobPlanTest {
    private val dir = Path.of("src/resources/assets/engineerclient/dungeonpack/packs")
    private val pack = RoomPack.load(dir)!!
    private val mobs = MobPack.load(dir)!!
    private val names = pack.designs.map { it.name }.distinct()

    private fun plan(name: String) = assertNotNull(RoomPlan.of(pack, name, RoomVariants.variants(pack, name).first(), true), name)

    @Test fun everyMobStandsInItsRoom() {
        val none = ArrayList<String>()
        for (n in names) {
            val plan = plan(n)
            val p = plan.instance.placement
            val d = plan.instance.design
            for (pick in 0 until RoomMobPlan.layouts(mobs, n).coerceAtLeast(1)) {
                val spots = RoomMobPlan.of(mobs, plan, pick)
                for (s in spots) assertTrue(
                    s.x in p.originX until p.originX + p.boxW && s.z in p.originZ until p.originZ + p.boxD && s.y in d.y0 until d.y0 + d.h,
                    "$n #$pick ${s.arch.id} at ${s.x},${s.y},${s.z}",
                )
                if (pick == 0 && spots.isEmpty()) none += n
            }
        }
        println("[ROOMMOBS] rooms=${names.size} noMobs=$none")
        assertEquals(names.filter { mobs.room(it) == null || it == "Entrance" }, none, "only rooms the pack does not know are empty")
    }

    @Test fun minibossRoomsHaveOneOnEveryPick() {
        for (b in mobs.minibosses) {
            val plan = plan(b.room)
            for (pick in 0 until RoomMobPlan.layouts(mobs, b.room))
                assertTrue(RoomMobPlan.of(mobs, plan, pick).any { it.arch.index == b.arch || it.arch.cls == "miniboss" }, "${b.room} #$pick")
        }
    }
}
