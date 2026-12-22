package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

class RoomPictureTest {
    private val pack = RoomPack.load(Path.of("src/resources/assets/engineerclient/dungeonpack/packs"))!!

    // EC_ROOM_PICTURES=<folder> also writes them, to look at
    private val dir = System.getenv("EC_ROOM_PICTURES")?.let { File(it).apply { mkdirs() } }

    private fun save(name: String, p: RoomPicture) {
        val d = dir ?: return
        val image = BufferedImage(p.w, p.h, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, p.w, p.h, p.argb, 0, p.w)
        ImageIO.write(image, "png", File(d, "$name.png"))
    }

    @Test fun picturesShowTheRoom() {
        var slowest = 0L
        for (d in pack.designs.distinctBy { it.shape } + pack.designs.filter { it.type != "normal" }.distinctBy { it.type }) {
            val v = pack.volume(d)!!
            val from = System.nanoTime()
            val photo = RoomPicture.photo(v)
            slowest = maxOf(slowest, (System.nanoTime() - from) / 1_000_000)
            val colours = photo.argb.filter { it != 0 }.toSet().size
            assertTrue(colours > 12, "${d.id}: $colours colours")
            save("${d.shape}-${d.type}-photo", photo)
        }
        println("[ROOMPICTURE] slowest=${slowest}ms")
    }

    @Test fun nearlyEveryBlockHasAColour() {
        val names = pack.designs.flatMap { pack.volume(it)!!.palette }.map { it.substringBefore('[') }.distinct()
        val grey = names.filter { BlockTints.of(it).top == 0x7D7D7D }
        println("[ROOMPICTURE] blocks=${names.size} grey=$grey")
        assertTrue(grey.size * 20 < names.size, "$grey")
    }
}
