package com.engineerclient.roomeditor

import com.adm.AdmMod.mc
import com.engineerclient.EngineerClient
import com.engineerclient.dungeonpack.pack.rooms.RoomDesign
import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import java.util.concurrent.CompletableFuture

// Room photos as textures, made when first drawn; the oldest go past MAX, all of them when the room screens close. Client thread.
object RoomImages {
    class Image(val id: Identifier, val w: Int, val h: Int)

    private const val MAX = 60
    private val ready = LinkedHashMap<String, Image>(64, 0.75f, true)
    private val asked = HashSet<String>()

    fun of(pack: RoomPack, design: RoomDesign): Image? {
        ready[design.id]?.let { return it }
        if (!asked.add(design.id)) return null
        CompletableFuture.supplyAsync { RoomPicture.photo(pack.volume(design) ?: error("no blocks")) }.whenComplete { p, t ->
            mc.execute {
                if (p == null) EngineerClient.logger.warn("[ROOMEDITOR][NO_PHOTO] design=${design.id}", t)
                else if (design.id in asked) ready[design.id] = upload(design.id, p)
                while (ready.size > MAX) drop(ready.keys.first())
            }
        }
        return null
    }

    private fun upload(design: String, p: RoomPicture): Image {
        val image = NativeImage(p.w, p.h, true)
        for (y in 0 until p.h) for (x in 0 until p.w) image.setPixel(x, y, p.argb[y * p.w + x])
        val id = Identifier.fromNamespaceAndPath("engineerclient", "room_photo/" + design.lowercase().replace(Regex("[^a-z0-9_.-]"), "_"))
        mc.textureManager.register(id, DynamicTexture({ "ec_room_photo" }, image))
        return Image(id, p.w, p.h)
    }

    private fun drop(design: String) {
        ready.remove(design)?.let { mc.textureManager.release(it.id) }
        asked.remove(design)
    }

    fun clear() {
        ready.keys.toList().forEach(::drop)
        asked.clear()
    }
}
