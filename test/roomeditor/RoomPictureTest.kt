package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoomPictureTest {
    private val pack = RoomPack.load(Path.of("src/resources/assets/engineerclient/dungeonpack/packs"))!!

    // EC_ROOM_PICTURES=<folder> also writes them, to look at
    private val dir = System.getenv("EC_ROOM_PICTURES")?.let { File(it).apply { mkdirs() } }

    @Test fun viewsShowTheRoom() {
        for (d in pack.designs.distinctBy { it.shape } + pack.designs.filter { it.type != "normal" }.distinctBy { it.type }) {
            val v = RoomVariants.variants(pack, d.name).first { it.version.design == d.id }
            val p = RoomView(RoomPlan.of(pack, d.name, v, true)!!).picture(160, 90)
            assertTrue(p.argb.map { it and 0xF0F0F0 }.toSet().size > 12, d.id)
            // looking at the room, not out of it or into a wall
            assertTrue(p.argb.count { it and 0xFFFFFF == 0 } < p.argb.size / 3, "${d.id}: mostly nothing")
            dir?.let { ImageIO.write(BufferedImage(p.w, p.h, BufferedImage.TYPE_INT_RGB).apply { setRGB(0, 0, p.w, p.h, p.argb, 0, p.w) }, "png", File(it, "${d.shape}-${d.type}.png")) }
        }
    }

    @Test fun nearlyEveryBlockHasALook() {
        val states = pack.designs.flatMap { pack.volume(it)!!.palette }.distinct()
        val bare = states.filter { BlockLooks.of(it) === BlockLooks.NOTHING || BlockLooks.of(it).parts.all { p -> p.boxes.isEmpty() } }.map { it.substringBefore('[') }.distinct()
        println("[ROOMPICTURE] states=${states.size} bare=$bare")
        assertTrue(bare.size * 10 < states.map { it.substringBefore('[') }.distinct().size, "$bare")
    }

    @Test fun screenIsCroppedFlippedAndRecoloured() {
        // 6x2 screen, ABGR, bottom row first -> middle 4x2 at 2x1
        val red = 0xFF0000FF.toInt(); val blue = 0xFFFF0000.toInt(); val edge = 0xFF00FF00.toInt()
        val row = intArrayOf(edge, red, red, blue, blue, edge)
        val p = RoomPicture.ofScreen(row + row, 6, 2, 2, 1)
        assertEquals(listOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt()), p.argb.toList())
        val tall = RoomPicture.ofScreen(intArrayOf(blue, blue, red, red), 2, 2, 2, 2)
        assertEquals(listOf(0xFFFF0000.toInt(), 0xFFFF0000.toInt(), 0xFF0000FF.toInt(), 0xFF0000FF.toInt()), tall.argb.toList())
    }
}
