package com.engineerclient.roomeditor

import com.engineerclient.p3sim.BreakerLog
import org.objectweb.asm.ClassReader
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import java.nio.file.Path
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoomEditorModeTest {
    private val regen = 220

    @Test fun classicComesBackAfterTheDelayPermanentNever() {
        val log = BreakerLog<String>(20)
        log.add("classic", 0, stays = false)
        log.add("permanent", 0, stays = true)
        assertEquals(emptyList(), log.due(regen - 1, regen))
        assertEquals(listOf("classic"), log.due(regen, regen))
        assertEquals(emptyList(), log.due(100_000, regen))
        assertEquals(listOf("permanent"), log.all)
    }

    @Test fun the21stClassicBreakSendsTheOldestBackEarly() {
        val log = BreakerLog<Int>(20)
        for (i in 1..21) log.add(i, 10, stays = false)
        assertEquals(emptyList(), log.due(50, regen))
        assertEquals(listOf(1), log.due(51, regen))
        assertEquals((2..21).toList(), log.due(10 + regen, regen))
    }

    @Test fun permanentBreaksDoNotPushClassicOnesOut() {
        val log = BreakerLog<Int>(20)
        log.add(0, 0, stays = false)
        for (i in 1..50) log.add(i, 0, stays = true)
        assertEquals(emptyList(), log.due(regen - 1, regen))
        assertEquals(listOf(0), log.due(regen, regen))
    }

    @Test fun bringingAllBackEmptiesBothModes() {
        val log = BreakerLog<Int>(20)
        log.add(1, 0, stays = false)
        log.add(2, 0, stays = true)
        assertEquals(listOf(1, 2), log.takeAll())
        assertEquals(emptyList(), log.takeAll())
        assertEquals(emptyList(), log.due(100_000, regen))
    }

    // P3Sim can't load without the game, so its source is read: what the editor's world asks goes through ads { }
    @Test fun adsSettingsDoNotReachTheEditorNorTheReverse() {
        val lines = Path.of("src/p3sim/P3Sim.kt").readLines()
        for (name in listOf("speed", "ping", "jitter", "shortbowCooldown", "lava", "lagPreset", "mageAll", "breakerRefill", "breakerRegen", "breakerInfinite",
            "breakerPerma", "realMasks", "phoenix", "wornMask", "terrorAtTerms", "vanillaItems")) {
            val at = lines.indexOfFirst { Regex("^\\s*(@JvmStatic )?val $name: ").containsMatchIn(it) }
            assertTrue(at >= 0 && "ads({" in lines[at] + lines[at + 1], name)
        }
        for (name in listOf("setPhoenix", "setWornMask")) assertTrue("ads({" in lines.first { "fun $name(" in it }, name)
    }

    // the modules name each other: one that loads another while it loads itself could find it null
    @Test fun modulesDoNotLoadInACircle() {
        val modules = listOf("com/engineerclient/p3sim/P3Sim", "com/engineerclient/roomeditor/RoomEditorModule", "com/engineerclient/roomeditor/RoomEditor", "com/engineerclient/render/PackDisabler")
        fun loads(name: String): Set<String> {
            val node = ClassNode()
            javaClass.classLoader.getResourceAsStream("$name.class")!!.use { ClassReader(it).accept(node, 0) }
            return node.methods.filter { it.name == "<clinit>" || it.name == "<init>" }.flatMap { it.instructions }.mapNotNull {
                when (it) { is MethodInsnNode -> it.owner; is FieldInsnNode -> it.owner; else -> null }
            }.filterTo(HashSet()) { it in modules && it != name }
        }
        val pack = "com/engineerclient/render/PackDisabler"
        assertEquals(emptySet(), loads(pack))
        for (m in modules - pack) assertEquals(emptySet(), loads(m) - pack, m)
        assertEquals(setOf(pack), loads(modules[0]), "the check sees what a module loads")
    }
}
