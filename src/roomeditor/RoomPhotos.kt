package com.engineerclient.roomeditor

import com.adm.AdmMod
import com.adm.AdmMod.mc
import com.adm.features.impl.dungeon.dungeonwaypoints.DungeonWaypoints
import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.EngineerClient
import com.engineerclient.misc.DiskWrites
import com.engineerclient.p3sim.P3Sim
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.buffers.GpuBuffer
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

// The room screens' photos: the game's own picture, taken the first time you stand in a room with a clear view of it, kept in config/adm/room-photos.
// Copies the frame before the hand and the HUD are drawn: hides nothing, changes nothing, sends nothing.
object RoomPhotos {
    const val W = 640
    const val H = 360
    // no room: the ADS arena, for the Engineer Client menu
    const val ADS = "ADS"
    // ticks in the room before a photo: its chunks are drawn by then
    private const val SETTLE = 10
    private const val VIEW = 9.0

    private val folder = File(AdmMod.configFile, "room-photos")
    private val have: MutableSet<String> by lazy {
        ConcurrentHashMap.newKeySet<String>().also { s -> folder.listFiles()?.forEach { if (it.extension == "jpg") s += it.nameWithoutExtension } }
    }

    private var room: String? = null
    private var ticks = 0
    // taken at the next frame
    @Volatile private var wanted: String? = null
    // set between ticks and frames, so the whole next frame is without our waypoints
    val taking: Boolean get() = wanted != null

    private fun key(name: String) = name.lowercase().replace(Regex("[^a-z0-9]+"), "-")
    fun file(name: String): File? = key(name).takeIf { it in have }?.let { File(folder, "$it.jpg") }

    // from where you stand, over the one there is
    fun retake(name: String) { wanted = name }

    fun tick() {
        val name = if (!DungeonWaypoints.roomPhotos) null else if (P3Sim.localSim && !RoomEditor.active) ADS else if (DungeonUtils.inClear) DungeonUtils.currentRoom?.data?.name else null
        if (name != room) { room = name; ticks = 0 }
        if (name == null || key(name) in have || ++ticks < SETTLE || wanted != null) return
        if (clearView()) wanted = name
    }

    private fun clearView(): Boolean {
        val p = mc.player ?: return false
        val level = mc.level ?: return false
        if (mc.gui.screen() != null || !mc.options.cameraType.isFirstPerson || p.isSpectator) return false
        if (!p.onGround() && !RoomEditor.here || p.isCrouching || p.xRot !in -25f..25f) return false
        if (p.hasEffect(MobEffects.BLINDNESS) || p.hasEffect(MobEffects.DARKNESS)) return false
        val eye = p.eyePosition
        // middle and both sides
        for (turn in intArrayOf(0, -25, 25)) {
            val to = eye.add(net.minecraft.world.phys.Vec3.directionFromRotation(p.xRot, p.yRot + turn).scale(VIEW))
            val hit = level.clip(ClipContext(eye, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, p))
            if (hit.type != HitResult.Type.MISS) return false
        }
        return true
    }

    // render thread, world drawn, hand and HUD not yet
    @JvmStatic fun onWorldDrawn() {
        val name = wanted ?: return
        wanted = null
        EngineerClient.safely("room photo") { take(name) }
    }

    private fun take(name: String) {
        val target = mc.gameRenderer.mainRenderTarget()
        val w = target.width; val h = target.height
        val tex = target.colorTexture ?: return
        if (w <= 0 || h <= 0 || tex.format.blockSize() != 4) return
        // marked now: one try per session, a failed one is forgotten below
        have += key(name)
        val device = RenderSystem.getDevice()
        val buffer = device.createBuffer({ "Room photo" }, GpuBuffer.USAGE_MAP_READ or GpuBuffer.USAGE_COPY_DST, w.toLong() * h * 4)
        try {
            device.createCommandEncoder().copyTextureToBuffer(tex, buffer, 0L, Runnable {
                val pixels = IntArray(w * h)
                try { buffer.map(true, false).use { it.data().asIntBuffer().get(pixels) } } finally { buffer.close() }
                DiskWrites.write { save(name, RoomPicture.ofScreen(pixels, w, h, W, H)) }
            }, 0)
        } catch (t: Throwable) {
            runCatching { buffer.close() }
            throw t
        }
    }

    private fun save(name: String, p: RoomPicture) {
        folder.mkdirs()
        val image = BufferedImage(p.w, p.h, BufferedImage.TYPE_INT_RGB).also { it.setRGB(0, 0, p.w, p.h, p.argb, 0, p.w) }
        val to = File(folder, "${key(name)}.jpg")
        ImageIO.write(image, "jpg", to)
        EngineerClient.logger.info("[ROOMPHOTO][SAVED] room=${name.replace(' ', '_')} bytes=${to.length()}")
    }

    fun read(file: File): RoomPicture = ImageIO.read(file).let { RoomPicture(it.width, it.height, it.getRGB(0, 0, it.width, it.height, null, 0, it.width)) }
}
