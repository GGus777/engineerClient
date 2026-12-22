package com.engineerclient.roomeditor

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.awt.image.BufferedImage
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

// Vanilla block models and textures, read from the game's own jar (as BlockModels bakes them, minus uvlock): off-thread and in tests, no loaded game needed.
object BlockLooks {
    class Texture(val w: Int, val h: Int, val argb: IntArray) {
        fun at(u: Double, v: Double): Int = argb[(v * h).toInt().coerceIn(0, h - 1) * w + (u * w).toInt().coerceIn(0, w - 1)]
    }

    // uv in 0..1; turn = quarter turns of the picture
    class Face(val texture: Texture, val u0: Double, val v0: Double, val u1: Double, val v1: Double, val turn: Int, val tint: Int)

    // box in 0..1, one face per side (DOWN UP NORTH SOUTH WEST EAST), turned `angle` degrees round `axis` at o
    class Box(val from: DoubleArray, val to: DoubleArray, val faces: Array<Face?>, val axis: Int, val angle: Double, val o: DoubleArray, val shade: Boolean)

    // boxes in model space; the block is that turned x then y quarter turns
    class Part(val boxes: List<Box>, val x: Int, val y: Int)
    class Look(val parts: List<Part>, val full: Boolean)

    val NOTHING = Look(emptyList(), false)
    private const val ASSETS = "/assets/minecraft/"
    private val HIDDEN = setOf("air", "cave_air", "void_air", "barrier", "light", "structure_void", "moving_piston", "tripwire")
    private val SIDES = listOf("down", "up", "north", "south", "west", "east")

    private val looks = ConcurrentHashMap<String, Look>()
    private val textures = ConcurrentHashMap<String, Texture>()
    private val none = Texture(1, 1, intArrayOf(0))

    fun of(state: String): Look = looks.computeIfAbsent(state) { runCatching { read(it) }.getOrDefault(NOTHING) }

    private fun json(path: String): JsonObject? =
        BlockLooks::class.java.getResourceAsStream("$ASSETS$path.json")?.reader()?.use { JsonParser.parseReader(it).asJsonObject }

    private fun texture(id: String): Texture = textures.computeIfAbsent(id.removePrefix("minecraft:")) { name ->
        val image = BlockLooks::class.java.getResourceAsStream("${ASSETS}textures/$name.png")?.use { ImageIO.read(it) } ?: return@computeIfAbsent none
        // animated: first frame
        val h = if (image.height > image.width && image.height % image.width == 0 && name.startsWith("block/")) image.width else image.height
        val argb = BufferedImage(image.width, h, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().apply { drawImage(image, 0, 0, null); dispose() } }.getRGB(0, 0, image.width, h, null, 0, image.width)
        Texture(image.width, h, argb)
    }

    private fun read(state: String): Look {
        val name = state.substringBefore('[').removePrefix("minecraft:")
        if (name in HIDDEN) return NOTHING
        val props = state.substringAfter('[', "").removeSuffix("]").split(',').filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        special(name, props)?.let { return it }
        val file = json("blockstates/$name") ?: return NOTHING
        val picked = ArrayList<JsonObject>()
        fun add(e: JsonElement) { picked += if (e.isJsonArray) e.asJsonArray[0].asJsonObject else e.asJsonObject }
        file["variants"]?.asJsonObject?.entrySet()?.firstOrNull { (k, _) -> k.isEmpty() || k.split(',').all { c -> props[c.substringBefore('=')].let { it == null || it == c.substringAfter('=') } } }?.let { add(it.value) }
        file["multipart"]?.asJsonArray?.forEach { p -> if (p.asJsonObject["when"]?.let { holds(it.asJsonObject, props) } != false) add(p.asJsonObject["apply"]) }
        val parts = picked.mapNotNull { v ->
            val boxes = model(v["model"].asString, tintOf(name)) ?: return@mapNotNull null
            Part(boxes, (v["x"]?.asInt ?: 0) / 90, (v["y"]?.asInt ?: 0) / 90)
        }
        return Look(parts, parts.any { p -> p.boxes.any { b -> b.angle == 0.0 && b.from.all { it <= 0.0 } && b.to.all { it >= 1.0 } && b.faces.all { f -> f != null && f.texture.argb.all { (it ushr 24) > 250 } } } })
    }

    private fun holds(c: JsonObject, props: Map<String, String>): Boolean = c.entrySet().all { (k, v) ->
        when (k) {
            "OR" -> v.asJsonArray.any { holds(it.asJsonObject, props) }
            "AND" -> v.asJsonArray.all { holds(it.asJsonObject, props) }
            else -> props[k] in v.asString.split('|')
        }
    }

    // plains
    private fun tintOf(name: String): Int = when {
        name == "spruce_leaves" -> 0x619961
        name == "birch_leaves" -> 0x80A755
        "leaves" in name || name == "vine" -> 0x77AB2F
        name == "redstone_wire" -> 0xD01010
        name == "lily_pad" -> 0x208030
        "water" in name -> 0x3F76E4
        else -> 0x91BD59
    }

    private fun model(id: String, tint: Int): List<Box>? {
        val refs = HashMap<String, JsonElement>()
        var elements: JsonArray? = null
        var at: String? = id
        while (at != null) {
            val m = json("models/" + at.removePrefix("minecraft:")) ?: break
            m["textures"]?.asJsonObject?.entrySet()?.forEach { (k, v) -> refs.putIfAbsent(k, v) }
            if (elements == null) elements = m["elements"]?.asJsonArray
            at = m["parent"]?.asString
        }
        fun resolve(ref: String): Texture {
            var e: JsonElement? = refs[ref.removePrefix("#")]
            repeat(8) {
                val s = e?.let { if (it.isJsonObject) it.asJsonObject["sprite"].asString else it.asString } ?: return none
                if (!s.startsWith("#")) return texture(s)
                e = refs[s.removePrefix("#")]
            }
            return none
        }
        return elements?.map { e ->
            val o = e.asJsonObject
            fun three(a: JsonElement) = DoubleArray(3) { a.asJsonArray[it].asDouble / 16 }
            val f = three(o["from"]); val t = three(o["to"])
            val faces = arrayOfNulls<Face>(6)
            for ((side, v) in o["faces"].asJsonObject.entrySet()) {
                val i = SIDES.indexOf(side)
                val face = v.asJsonObject
                val uv = face["uv"]?.asJsonArray?.let { a -> DoubleArray(4) { a[it].asDouble / 16 } } ?: when (i) {
                    0 -> doubleArrayOf(f[0], 1 - t[2], t[0], 1 - f[2])
                    1 -> doubleArrayOf(f[0], f[2], t[0], t[2])
                    2 -> doubleArrayOf(1 - t[0], 1 - t[1], 1 - f[0], 1 - f[1])
                    3 -> doubleArrayOf(f[0], 1 - t[1], t[0], 1 - f[1])
                    4 -> doubleArrayOf(f[2], 1 - t[1], t[2], 1 - f[1])
                    else -> doubleArrayOf(1 - t[2], 1 - t[1], 1 - f[2], 1 - f[1])
                }
                faces[i] = Face(resolve(face["texture"].asString), uv[0], uv[1], uv[2], uv[3], (face["rotation"]?.asInt ?: 0) / 90, if (face.has("tintindex")) tint else 0xFFFFFF)
            }
            val r = o["rotation"]?.asJsonObject
            Box(f, t, faces, "xyz".indexOf(r?.get("axis")?.asString ?: "y"), r?.get("angle")?.asDouble ?: 0.0, r?.get("origin")?.let(::three) ?: doubleArrayOf(.5, .5, .5), o["shade"]?.asBoolean ?: true)
        }
    }

    // blocks the game draws as entities or fluids
    private fun special(name: String, props: Map<String, String>): Look? {
        fun turns(facing: String?) = when (facing) { "north" -> 2; "east" -> 3; "west" -> 1; else -> 0 }
        // sheet cuboid: front = +z, texture offset (u, v) of a w x h x d box in a size-wide sheet
        fun cuboid(t: Texture, size: Double, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double, u: Double, v: Double, flip: Boolean): Box {
            fun face(a: Double, b: Double, c: Double, e: Double) = Face(t, a / size, (if (flip) e else b) / (size * t.h / t.w), c / size, (if (flip) b else e) / (size * t.h / t.w), 0, 0xFFFFFF)
            return Box(doubleArrayOf(x / 16, y / 16, z / 16), doubleArrayOf((x + w) / 16, (y + h) / 16, (z + d) / 16), arrayOf(
                face(u + d + w, v, u + d + 2 * w, v + d), face(u + d, v, u + d + w, v + d),
                face(u + 2 * d + w, v + d, u + 2 * d + 2 * w, v + d + h), face(u + d, v + d, u + d + w, v + d + h),
                face(u, v + d, u + d, v + d + h), face(u + d + w, v + d, u + 2 * d + w, v + d + h)), 1, 0.0, doubleArrayOf(.5, .5, .5), true)
        }
        fun plain(t: Texture, a: DoubleArray, b: DoubleArray, tint: Int = 0xFFFFFF) =
            Box(a, b, Array(6) { Face(t, 0.0, 0.0, 1.0, 1.0, 0, tint) }, 1, 0.0, doubleArrayOf(.5, .5, .5), true)
        return when {
            name == "water" || name == "lava" -> Look(listOf(Part(listOf(plain(texture("block/${name}_still"), doubleArrayOf(.0, .0, .0), doubleArrayOf(1.0, .89, 1.0), if (name == "water") 0x3F76E4 else 0xFFFFFF)), 0, 0)), false)
            name == "chest" || name == "trapped_chest" || name == "ender_chest" -> {
                val t = texture("entity/chest/" + if (name == "ender_chest") "ender" else "normal")
                Look(listOf(Part(listOf(cuboid(t, 64.0, 1.0, 0.0, 1.0, 14.0, 10.0, 14.0, 0.0, 19.0, true), cuboid(t, 64.0, 1.0, 9.0, 1.0, 14.0, 5.0, 14.0, 0.0, 0.0, true),
                    cuboid(t, 64.0, 7.0, 7.0, 15.0, 2.0, 4.0, 1.0, 0.0, 0.0, true)), 0, turns(props["facing"]))), false)
            }
            name.endsWith("_head") || name.endsWith("_skull") -> {
                val t = texture(when { "wither" in name -> "entity/skeleton/wither_skeleton"; "skeleton" in name -> "entity/skeleton/skeleton"; "zombie" in name -> "entity/zombie/zombie"; else -> "entity/player/wide/steve" })
                val wall = "wall" in name
                Look(listOf(Part(listOf(cuboid(t, 64.0, 4.0, if (wall) 4.0 else 0.0, if (wall) 0.0 else 4.0, 8.0, 8.0, 8.0, 0.0, 0.0, false)), 0,
                    if (wall) turns(props["facing"]) else (((props["rotation"]?.toIntOrNull() ?: 0) + 2) / 4 + 2) % 4)), false)
            }
            name.endsWith("_wall_sign") || name.endsWith("_wall_banner") -> {
                val banner = name.endsWith("banner")
                val t = texture(if (banner) "block/${name.removeSuffix("_wall_banner")}_wool" else "block/${name.removeSuffix("_wall_sign")}_planks")
                Look(listOf(Part(listOf(plain(t, doubleArrayOf(if (banner) .1 else 0.0, if (banner) -.8 else .28, 0.02), doubleArrayOf(if (banner) .9 else 1.0, if (banner) .9 else .78, .1))), 0, turns(props["facing"]))), false)
            }
            name.endsWith("_banner") -> Look(listOf(Part(listOf(plain(texture("block/${name.removeSuffix("_banner")}_wool"), doubleArrayOf(.1, .2, .45), doubleArrayOf(.9, 1.9, .55))), 0, 0)), false)
            else -> null
        }
    }
}
