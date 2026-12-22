package com.engineerclient.roomeditor

import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.DungeonWaypoint
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.SecretKind
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints.WaypointType
import com.adm.features.impl.dungeon.dungeonwaypoints.RouteRules
import com.adm.features.impl.dungeon.dungeonwaypoints.StepSignals
import com.adm.utils.Colors
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.objectweb.asm.ClassReader
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// What creating and testing each keep to themselves.
class RoomTryTest {
    private fun map(vararg b: Pair<Long, String>) = Long2ObjectOpenHashMap<String>().also { m -> b.forEach { m.put(it.first, it.second) } }
    // 1-3 walls, 9 = the other door: open while creating (air), shut in a test
    private val built = map(1L to "stone", 2L to "stone", 3L to "brick")
    private val tried = map(1L to "stone", 2L to "stone", 3L to "brick", 9L to "door")
    private val world = map(1L to "stone", 2L to "stone", 3L to "brick")
    private val room = RoomTry(built, "air")
    private fun start(on: Long2ObjectOpenHashMap<String> = tried) = room.start(on, { world[it] ?: "air" }, { p, s -> world.put(p, s) })
    private fun end() = room.end({ world[it] ?: "air" }, { p, s -> world.put(p, s) })
    private fun at(p: Long) = world[p] ?: "air"

    @Test fun aTestStartsOnAnUntouchedRoomAndCreatingGetsItsBlocksBack() {
        world.put(1, "air")
        assertEquals(2, start())
        assertEquals(listOf("stone", "door"), listOf(at(1), at(9)))
        world.put(2, "air")
        assertEquals(3, end(), "the broken one again, the test's own back, the door open")
        assertEquals(listOf("air", "stone", "brick", "air"), listOf(at(1), at(2), at(3), at(9)))
        assertFalse(room.running)
    }

    @Test fun eachTryIsFreshAndKeepsWhatCreatingBroke() {
        world.put(1, "air")
        start()
        world.put(3, "air")
        assertEquals(1, start())
        assertEquals("brick", at(3))
        end()
        assertEquals("air", at(1))
        assertEquals("brick", at(3))
    }

    @Test fun doorsCanChangeBetweenTries() {
        start()
        start(built)
        assertEquals("air", at(9))
        end()
        assertEquals("air", at(9))
    }

    @Test fun endingWithoutATestChangesNothing() {
        world.put(1, "air")
        assertEquals(0, end())
        assertEquals("air", at(1))
    }

    @Test fun superboomTakesTheWallItIsOnNotItsNeighbour() {
        val a = listOf(BlockPos(0, 70, 0), BlockPos(1, 70, 0))
        val b = listOf(BlockPos(3, 70, 0), BlockPos(4, 70, 0))
        assertEquals(b, RoomBlast.group(listOf(a, b), BlockPos(3, 70, 0)))
        assertEquals(a, RoomBlast.group(listOf(a, b), BlockPos(0, 71, 1)))
        assertEquals(emptyList(), RoomBlast.group(listOf(a, b), BlockPos(20, 70, 0)))
        assertEquals(emptyList(), RoomBlast.group(emptyList(), BlockPos.ZERO))
    }

    @Test fun flySpeed() {
        assertEquals(0.1f, RoomEditorSpeed.fly(100))
        assertEquals(0.02f, RoomEditorSpeed.fly(1), 1e-6f)
        assertEquals(0.4f, RoomEditorSpeed.fly(9999), 1e-6f)
    }

    private fun wp(x: Int, type: WaypointType, kind: SecretKind? = null) = DungeonWaypoint(BlockPos(x, 70, 0), Colors.MINECRAFT_GREEN, false, false, AABB(BlockPos.ZERO), type = type, secretKind = kind)
    private fun spot(w: DungeonWaypoint) = StepSignals.Spot(w, w.blockPos, w.aabb.move(w.blockPos))

    @Test fun goingWhereAnItemOrBatWouldBeTakesItInATest() {
        val near = Vec3(2.0, 70.0, 0.5)
        val far = Vec3(9.0, 70.0, 0.5)
        for (w in listOf(wp(0, WaypointType.SECRET, SecretKind.ITEM), wp(0, WaypointType.SECRET, SecretKind.BAT), wp(0, WaypointType.BAT_KILL))) {
            assertTrue(StepSignals.standsIn(spot(w), near)); assertFalse(StepSignals.standsIn(spot(w), far))
        }
        // these are clicked, broken or blown up for real
        for (w in listOf(wp(0, WaypointType.SECRET, SecretKind.CHEST), wp(0, WaypointType.SECRET), wp(0, WaypointType.CRYPT))) assertFalse(StepSignals.standsIn(spot(w), near))
    }

    @Test fun stepKeysGoRoundTheRoute() {
        val l = arrayListOf<DungeonWaypoint>()
        for (x in 1..3) RouteRules.add(l, wp(x, WaypointType.TP), "A")
        val s = RouteRules.steps(l, "A")
        assertSame(s[0], RouteRules.beside(s, null, true)); assertSame(s[2], RouteRules.beside(s, null, false))
        assertSame(s[1], RouteRules.beside(s, s[0], true)); assertSame(s[0], RouteRules.beside(s, s[2], true)); assertSame(s[2], RouteRules.beside(s, s[0], false))
        assertSame(s[2], RouteRules.beside(s, s[1].copy(title = "x"), true), "edited since")
        assertNull(RouteRules.beside(emptyList(), null, true))
    }

    private fun clazz(name: String) = ClassNode().also { n -> javaClass.classLoader.getResourceAsStream("$name.class")!!.use { ClassReader(it).accept(n, 0) } }

    // vanilla: noPhysics = isSpectator(), then isSpectator() || isPassenger() takes you off the ground
    @Test fun noClipHooksTheTwoSpectatorChecksOfAPlayerTick() {
        val tick = clazz("net/minecraft/world/entity/player/Player").methods.first { it.name == "tick" && it.desc == "()V" }
        val code = tick.instructions.toList()
        val checks = code.indices.filter { (code[it] as? MethodInsnNode)?.name == "isSpectator" }
        assertEquals("noPhysics", (code[checks[0] + 1] as FieldInsnNode).name)
        assertTrue(code.subList(checks[1], checks[1] + 12).any { (it as? MethodInsnNode)?.name == "setOnGround" })
    }

    // server invisibility: nothing of it can be on outside the editor's own singleplayer world
    @Test fun noClipOnlyInTheEditorsWorld() {
        val src = Path.of("src/roomeditor/RoomEditor.kt").readText()
        assertTrue("fun clips(p: Player): Boolean = clip && p === mc.player && editing" in src)
        assertTrue("val here: Boolean get() = active && P3Sim.localSim" in src)
        assertTrue("val editing: Boolean get() = here && !testing" in src)
    }

    @Test fun pingAndClassicBreakingAreForTestsOnly() {
        val src = Path.of("src/roomeditor/RoomEditor.kt").readText()
        assertTrue("val permaBreak: Boolean get() = !testing" in src)
        assertTrue("val ping: Int get() = if (testing)" in src)
        assertTrue("ads({ RoomEditor.ping })" in Path.of("src/p3sim/P3Sim.kt").readText())
    }
}
