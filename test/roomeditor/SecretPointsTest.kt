package com.engineerclient.roomeditor

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.WaypointRules
import com.adm.utils.Colors
import com.engineerclient.dungeonpack.pack.secrets.SecretPack
import com.engineerclient.dungeonpack.pack.secrets.SecretType
import com.engineerclient.roomeditor.SecretPoints.Point
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SecretPointsTest {
    private val white = Colors.WHITE
    private fun at(x: Int) = BlockPos(x, 70, 0)
    private fun wp(x: Int, type: WaypointType? = null, kind: SecretKind? = null, route: String? = null) =
        DungeonWaypoint(at(x), Colors.MINECRAFT_RED, true, true, AABB(at(0)), "mine", type, secretKind = kind, route = route, order = route?.let { 1 })

    @Test fun yoursWithoutATypeGetOneAndKeepTheRest() {
        val old = wp(1)
        val made = SecretPoints.merge(listOf(old), listOf(Point(SecretKind.CHEST, at(1)), Point(SecretKind.BAT, at(30))), white)
        assertEquals(1 to 1, made.added to made.typed)
        assertEquals(old.copy(type = WaypointType.SECRET, secretKind = SecretKind.CHEST), made.list[0])
        assertTrue(made.list[1].isSecret && made.list[1].secretKind == SecretKind.BAT && made.list[1].route == null)
    }

    @Test fun aSecondTimeAddsNothing() {
        for ((id, d) in SecretPack.bundled.designs) {
            val points = SecretPoints.of(d)
            val once = SecretPoints.merge(emptyList(), points, white)
            assertEquals(points.size, once.added, id)
            val twice = SecretPoints.merge(once.list, points, white)
            assertEquals(0 to 0, twice.added to twice.typed, id)
        }
    }

    @Test fun routesAndOtherTypesAreLeftAlone() {
        val l = listOf(wp(1, route = "A"), wp(1, WaypointType.ETHERWARP))
        val made = SecretPoints.merge(l, listOf(Point(SecretKind.CHEST, at(1))), white)
        assertEquals(1 to 0, made.added to made.typed)
        for (i in l.indices) assertSame(l[i], made.list[i])
    }

    @Test fun everyCountedSecretIsMarked() {
        var n = 0
        for ((id, d) in SecretPack.bundled.designs) {
            val points = SecretPoints.of(d)
            for (s in SecretSpots.counted(d)) { n++; assertTrue(points.any { it.pos == BlockPos(s.pos.x, s.pos.y, s.pos.z) }, "$id ${s.id}") }
            if (d.sites.any { it.type == SecretType.KEY }) assertEquals(1, points.count { it.kind == SecretKind.KEY_SOCKET }, id)
        }
        println("[SECRETPOINTS] secrets=$n points=${SecretPack.bundled.designs.values.sumOf { SecretPoints.of(it).size }}")
        assertTrue(n >= 400)
    }

    @Test fun aKeyInOneOfTwoPlacesTakesBothAway() {
        val list = SecretPoints.merge(emptyList(), SecretPoints.of(assertNotNull(SecretPack.bundled.design("Redstone_Key"))), white).list
        val keys = list.filter { it.secretKind == SecretKind.KEY }
        assertEquals(2, keys.size)
        assertEquals(listOf(keys[1]), WaypointRules.linked(list, keys[0]))
        assertEquals(listOf(keys[0]), WaypointRules.linked(list, keys[1]))
    }

    @Test fun theRoutesStepIsTheOneDone() {
        val shared = wp(1, WaypointType.SECRET, SecretKind.CHEST)
        val step = wp(1, WaypointType.SECRET, SecretKind.CHEST, "A")
        for (l in listOf(listOf(shared, step), listOf(step, shared))) {
            val taken = WaypointRules.taken(l, SecretKind.CLICKED, at(1)) { 0 }
            assertSame(step, taken[0])
            assertSame(shared, taken[1])
        }
        // another bat close by isn't it
        val far = wp(9, WaypointType.SECRET, SecretKind.BAT, "A")
        val near = wp(1, WaypointType.SECRET, SecretKind.BAT)
        assertEquals(listOf(near), WaypointRules.taken(listOf(far, near), SecretKind.BATS, at(1)) { 100 })
    }

    @Test fun aRouteIsNotCoveredByWhatIsAlwaysShown() {
        val sites = listOf(RouteCover.Site(SecretKind.CHEST, at(1)))
        assertEquals(0, RouteCover.cover(listOf(wp(1, WaypointType.SECRET, SecretKind.CHEST)), "A", 1, sites).covered)
        assertEquals(1, RouteCover.cover(listOf(wp(1, WaypointType.SECRET, SecretKind.CHEST)), null, 1, sites).covered)
        assertEquals(1, RouteCover.cover(listOf(wp(1)), "A", 1, sites).covered, "without a type: as before")
    }
}
