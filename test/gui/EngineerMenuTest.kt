package com.engineerclient.gui

import com.engineerclient.p3sim.SimExit
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EngineerMenuTest {
    private val sim = Any()
    private val server = Any()

    @Test fun leavingTheSimOpensTheMenuOnce() {
        val exit = SimExit()
        assertFalse(exit.tick(sim, inSim = true, onExit = false))
        // "Saving world"
        assertFalse(exit.tick(null, inSim = false, onExit = false))
        assertTrue(exit.tick(null, inSim = false, onExit = true))
        // Back leads to the title screen, which stays
        assertFalse(exit.tick(null, inSim = false, onExit = true))
    }

    @Test fun startingTheGameOrLeavingAnotherWorldDoesNot() {
        val exit = SimExit()
        assertFalse(exit.tick(null, inSim = false, onExit = true))
        exit.tick(server, inSim = false, onExit = false)
        assertFalse(exit.tick(null, inSim = false, onExit = true))
    }

    @Test fun aServerJoinedAfterTheSimForgetsIt() {
        val exit = SimExit()
        exit.tick(sim, inSim = true, onExit = false)
        exit.tick(server, inSim = false, onExit = false)
        assertFalse(exit.tick(null, inSim = false, onExit = true))
        // the same after a way out that never got to a menu
        exit.tick(sim, inSim = true, onExit = false)
        exit.tick(null, inSim = false, onExit = false)
        exit.tick(server, inSim = false, onExit = false)
        assertFalse(exit.tick(null, inSim = false, onExit = true))
    }

    @Test fun aSimServerStoppedBeforeItsWorldIsGoneStillCounts() {
        val exit = SimExit()
        exit.tick(sim, inSim = true, onExit = false)
        exit.tick(sim, inSim = false, onExit = false)
        assertTrue(exit.tick(null, inSim = false, onExit = true))
    }

    // Minecraft leaves a server for its list, not the title screen
    @Test fun aPartysGuestsComeBackToTheMenuToo() {
        assertTrue("screen is JoinMultiplayerScreen" in Path.of("src/p3sim/P3Sim.kt").readText().substringAfter("exit.tick(").substringBefore("setScreen"))
    }

    // execute runs at once on the client thread, while the closing screen is still the current one
    @Test fun closingTheScreensLetsGoOfTheirPhotos() {
        assertTrue("mc.schedule" in Path.of("src/roomeditor/RoomUi.kt").readText().substringAfter("override fun removed()").substringBefore("RoomImages.clear()"))
    }

    @Test fun aPhotoCountsOnlyOnceItIsOnDisk() {
        val s = Path.of("src/roomeditor/RoomPhotos.kt").readText()
        assertFalse("have +=" in s.substringAfter("private fun take(").substringBefore("private fun save("))
        assertTrue("have +=" in s.substringAfter("private fun save(").substringAfter("Files.move("))
        // and only of the world it was asked in
        assertTrue("w.level !== mc.level" in s.substringAfter("fun onWorldDrawn()").substringBefore("take("))
    }

    // P3Sim can't load without the game, so its source is read
    @Test fun theTitleScreenHasOneButtonForAll() {
        val title = Path.of("src/p3sim/P3Sim.kt").readText().substringAfter("if (screen is TitleScreen)").substringBefore("// Esc menu")
        assertEquals(listOf("Engineer Client", "Join Hypixel"), Regex("Component\\.literal\\(\"([^\"]+)\"\\)").findAll(title).map { it.groupValues[1] }.toList())
    }
}
