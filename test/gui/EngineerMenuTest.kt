package com.engineerclient.gui

import com.engineerclient.p3sim.SimExit
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EngineerMenuTest {
    @Test fun leavingTheSimOpensTheMenuOnce() {
        val exit = SimExit()
        assertFalse(exit.tick(inWorld = true, inSim = true, onTitle = false))
        // "Saving world"
        assertFalse(exit.tick(inWorld = false, inSim = false, onTitle = false))
        assertTrue(exit.tick(inWorld = false, inSim = false, onTitle = true))
        // Back leads to the title screen, which stays
        assertFalse(exit.tick(inWorld = false, inSim = false, onTitle = true))
    }

    @Test fun startingTheGameOrLeavingAnotherWorldDoesNot() {
        val exit = SimExit()
        assertFalse(exit.tick(inWorld = false, inSim = false, onTitle = true))
        exit.tick(inWorld = true, inSim = false, onTitle = false)
        assertFalse(exit.tick(inWorld = false, inSim = false, onTitle = true))
    }

    @Test fun aServerJoinedAfterTheSimForgetsIt() {
        val exit = SimExit()
        exit.tick(inWorld = true, inSim = true, onTitle = false)
        exit.tick(inWorld = true, inSim = false, onTitle = false)
        assertFalse(exit.tick(inWorld = false, inSim = false, onTitle = true))
    }

    // P3Sim can't load without the game, so its source is read
    @Test fun theTitleScreenHasOneButtonForAll() {
        val title = Path.of("src/p3sim/P3Sim.kt").readText().substringAfter("if (screen is TitleScreen)").substringBefore("// Esc menu")
        assertEquals(listOf("Engineer Client", "Join Hypixel"), Regex("Component\\.literal\\(\"([^\"]+)\"\\)").findAll(title).map { it.groupValues[1] }.toList())
    }
}
