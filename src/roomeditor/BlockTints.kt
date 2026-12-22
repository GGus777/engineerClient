package com.engineerclient.roomeditor

import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

// Average colour of a block's vanilla texture, for the room pictures (RoomPicture). Read from the game's own jar: no loaded model needed, works off-thread and in tests.
object BlockTints {
    // 0xRRGGBB; -1 = drawn as nothing
    class Tint(val top: Int, val side: Int)

    private const val DIR = "/assets/minecraft/textures/block/"
    private val NOTHING = Tint(-1, -1)
    private val UNKNOWN = Tint(0x7D7D7D, 0x7D7D7D)
    private val HIDDEN = setOf("air", "cave_air", "void_air", "barrier", "light", "structure_void", "tripwire", "moving_piston")
    // grey textures the game tints, blocks drawn as entities, and names no rule below finds
    private val FIXED = mapOf(
        "water" to 0x3F62C4, "lava" to 0xE0701A, "vine" to 0x4A7A2C, "short_grass" to 0x5E9A38, "tall_grass" to 0x5E9A38, "fern" to 0x5E9A38, "large_fern" to 0x5E9A38,
        "lily_pad" to 0x2F7A2F, "grass_block" to 0x6AA044, "redstone_wire" to 0xB01010, "chest" to 0xB07A2A, "trapped_chest" to 0xB07A2A, "ender_chest" to 0x1E3A3A,
        "player_head" to 0xD8B48A, "player_wall_head" to 0xD8B48A, "skeleton_skull" to 0xC8C8C8, "skeleton_wall_skull" to 0xC8C8C8,
        "wither_skeleton_skull" to 0x303030, "wither_skeleton_wall_skull" to 0x303030, "oak_leaves" to 0x4C8A2C, "jungle_leaves" to 0x3E8A1E, "acacia_leaves" to 0x5A8A2A,
        "dark_oak_leaves" to 0x3A6A1E, "birch_leaves" to 0x6A8A4A, "spruce_leaves" to 0x4A6A4A, "fire" to 0xF09020, "snow" to 0xF4FAFA,
    )
    private val TAILS = listOf("_stairs", "_slab", "_wall", "_fence_gate", "_fence", "_button", "_pressure_plate", "_carpet", "_stained_glass_pane", "_pane", "_wall_banner", "_banner", "_bed", "_wall_sign", "_sign")

    private val known = ConcurrentHashMap<String, Tint>()

    fun of(state: String): Tint = known.computeIfAbsent(state.substringBefore('[').removePrefix("minecraft:"), ::find)

    private fun find(name: String): Tint {
        if (name in HIDDEN) return NOTHING
        FIXED[name]?.let { return Tint(it, it) }
        for (n in names(name)) {
            val whole = average(n)
            val top = average("${n}_top") ?: whole
            val side = average("${n}_side") ?: whole ?: average("${n}_front") ?: top
            if (side != null) return Tint(top ?: side, side)
        }
        return UNKNOWN
    }

    private fun names(name: String): List<String> = buildList {
        val plain = name.removePrefix("infested_").removePrefix("waxed_")
        add(plain)
        if (plain.startsWith("smooth_")) add(plain.removePrefix("smooth_"))
        for (tail in TAILS) if (plain.endsWith(tail)) {
            val base = plain.removeSuffix(tail)
            addAll(listOf(base, "${base}s", "${base}_planks", "${base}_block", "${base}_wool", "${base}_stained_glass"))
            if (base.startsWith("smooth_")) add(base.removePrefix("smooth_"))
        }
        if (plain.endsWith("_wood")) add(plain.removeSuffix("_wood") + "_log")
        if ("piston" in plain) add("piston")
        if ("torch" in plain) add(plain.replace("wall_", ""))
        if ("anvil" in plain) add("anvil")
    }

    private fun average(texture: String): Int? {
        val stream = BlockTints::class.java.getResourceAsStream("$DIR$texture.png") ?: return null
        val image = stream.use { ImageIO.read(it) } ?: return null
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (y in 0 until minOf(image.height, image.width)) for (x in 0 until image.width) {
            val c = image.getRGB(x, y)
            if ((c ushr 24) < 128) continue
            r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; n++
        }
        if (n == 0L) return null
        return ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }
}
