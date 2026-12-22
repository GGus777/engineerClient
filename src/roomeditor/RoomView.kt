package com.engineerclient.roomeditor

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

// Picture of a room as you see it standing on its floor. Pure, slow: off-thread only.
class RoomView(private val plan: RoomPlan) {
    class Camera(val x: Double, val y: Double, val z: Double, val yaw: Float, val pitch: Float)

    private val p = plan.instance.placement
    private val v = plan.instance.volume
    // one block round the room: door units stand in the gap
    private val x0 = p.originX - 2; private val z0 = p.originZ - 2; private val y0 = v.y0
    private val w = p.boxW + 4; private val d = p.boxD + 4; private val h = v.h
    private val looks = arrayOfNulls<BlockLooks.Look>(w * h * d)

    init {
        val turned = p.quarterTurns
        val palette = Array(v.palette.size) { BlockLooks.of(turn(v.palette[it], turned)) }
        for (z in 0 until d) for (x in 0 until w) {
            val (ix, iz) = p.toCanonical(x + x0, z + z0) ?: continue
            for (y in 0 until h) looks[(y * d + z) * w + x] = palette[v.paletteIndexAt(ix, y + y0, iz)]
        }
        for (e in plan.edits) {
            val x = e.x - x0; val y = e.y - y0; val z = e.z - z0
            if (x in 0 until w && y in 0 until h && z in 0 until d) looks[(y * d + z) * w + x] = BlockLooks.of(turn(e.state, e.quarterTurns))
        }
    }

    private fun look(x: Int, y: Int, z: Int): BlockLooks.Look? = if (x in 0 until w && y in 0 until h && z in 0 until d) looks[(y * d + z) * w + x] else null
    private fun open(x: Int, y: Int, z: Int) = look(x, y, z).let { it == null || it.parts.isEmpty() }
    private fun full(x: Int, y: Int, z: Int) = look(x, y, z)?.full == true

    // facing only: enough for what a turned state changes in a picture
    private fun turn(state: String, q: Int): String {
        if (q.mod(4) == 0 || '[' !in state) return state
        val names = listOf("north", "east", "south", "west")
        return state.substringBefore('[') + "[" + state.substringAfter('[').removeSuffix("]").split(',').joinToString(",") { c ->
            val k = c.substringBefore('='); val value = c.substringAfter('=')
            when {
                k == "facing" && value in names -> "$k=${names[(names.indexOf(value) + q).mod(4)]}"
                k == "axis" && q % 2 != 0 -> "$k=" + when (value) { "x" -> "z"; "z" -> "x"; else -> value }
                k in names -> "${names[(names.indexOf(k) + q).mod(4)]}=$value"
                else -> c
            }
        } + "]"
    }

    private class Hit { var t = 0.0; var argb = 0; var side = 0; var x = 0; var y = 0; var z = 0 }

    // scratch, one picture at a time
    private val hit = Hit()
    private val o = DoubleArray(3); private val r = DoubleArray(3)
    private val bo = DoubleArray(3); private val br = DoubleArray(3)

    private fun spin(a: DoubleArray, axis: Int, deg: Double, c: DoubleArray?, i: Int, j: Int) {
        val s = sin(Math.toRadians(deg)); val k = cos(Math.toRadians(deg))
        val ci = c?.get(i) ?: 0.0; val cj = c?.get(j) ?: 0.0
        val u = a[i] - ci; val w = a[j] - cj
        a[i] = u * k - w * s + ci; a[j] = u * s + w * k + cj
    }
    private fun spin(a: DoubleArray, axis: Int, deg: Double, c: DoubleArray?) = when (axis) { 0 -> spin(a, 0, deg, c, 1, 2); 1 -> spin(a, 1, deg, c, 2, 0); else -> spin(a, 2, deg, c, 0, 1) }

    private val normal = DoubleArray(3)

    // nearest opaque-enough texel of the block in this cell past `from`; false = ray goes on
    private fun cell(look: BlockLooks.Look, ex: Double, ey: Double, ez: Double, dx: Double, dy: Double, dz: Double, from: Double): Boolean {
        var best = Double.MAX_VALUE
        for (part in look.parts) {
            o[0] = ex; o[1] = ey; o[2] = ez; r[0] = dx; r[1] = dy; r[2] = dz
            // into model space: undo y, then x
            if (part.y != 0) { spin(o, 1, part.y * 90.0, HALF); spin(r, 1, part.y * 90.0, null) }
            if (part.x != 0) { spin(o, 0, part.x * 90.0, HALF); spin(r, 0, part.x * 90.0, null) }
            for (b in part.boxes) {
                val oo: DoubleArray; val rr: DoubleArray
                if (b.angle != 0.0) {
                    o.copyInto(bo); r.copyInto(br); spin(bo, b.axis, -b.angle, b.o); spin(br, b.axis, -b.angle, null); oo = bo; rr = br
                } else { oo = o; rr = r }
                for (side in 0 until 6) {
                    val f = b.faces[side] ?: continue
                    val a = AXIS[side]
                    val plus = side == 1 || side == 3 || side == 5
                    if (rr[a] == 0.0 || (rr[a] > 0) == plus) continue
                    val t = ((if (plus) b.to[a] else b.from[a]) - oo[a]) / rr[a]
                    if (t <= from || t >= best) continue
                    val i = if (a == 0) 2 else 0
                    val j = if (a == 1) 2 else 1
                    val pi = oo[i] + rr[i] * t; val pj = oo[j] + rr[j] * t
                    if (pi < b.from[i] || pi > b.to[i] || pj < b.from[j] || pj > b.to[j]) continue
                    val si = (pi - b.from[i]) / max(1e-9, b.to[i] - b.from[i]); val sj = (pj - b.from[j]) / max(1e-9, b.to[j] - b.from[j])
                    var u = if (side == 2 || side == 5) 1 - si else si
                    var q = when (side) { 0 -> 1 - sj; 1 -> sj; else -> 1 - sj }
                    repeat(f.turn) { val n = q; q = 1 - u; u = n }
                    val c = f.texture.at(f.u0 + (f.u1 - f.u0) * u, f.v0 + (f.v1 - f.v0) * q)
                    if ((c ushr 24) < 26) continue
                    best = t
                    hit.t = t
                    hit.argb = if (f.tint == 0xFFFFFF) c else (c and (0xFF shl 24)) or mul(c, f.tint)
                    normal.fill(0.0); normal[a] = if (plus) 1.0 else -1.0
                    if (b.angle != 0.0) spin(normal, b.axis, b.angle, null)
                    if (part.x != 0) spin(normal, 0, -part.x * 90.0, null)
                    if (part.y != 0) spin(normal, 1, -part.y * 90.0, null)
                    hit.side = if (!b.shade) 1 else if (abs(normal[1]) > .7) (if (normal[1] > 0) 1 else 0) else if (abs(normal[2]) >= abs(normal[0])) (if (normal[2] > 0) 3 else 2) else (if (normal[0] > 0) 5 else 4)
                }
            }
        }
        return best != Double.MAX_VALUE
    }

    private fun mul(c: Int, t: Int): Int =
        ((((c shr 16) and 255) * ((t shr 16) and 255) / 255) shl 16) or ((((c shr 8) and 255) * ((t shr 8) and 255) / 255) shl 8) or ((c and 255) * (t and 255) / 255)

    private var depth = 0.0

    private fun trace(ex: Double, ey: Double, ez: Double, dx: Double, dy: Double, dz: Double): Int {
        var bx = floor(ex).toInt(); var by = floor(ey).toInt(); var bz = floor(ez).toInt()
        val sx = if (dx > 0) 1 else -1; val sy = if (dy > 0) 1 else -1; val sz = if (dz > 0) 1 else -1
        val ix = if (dx == 0.0) 1e30 else abs(1 / dx); val iy = if (dy == 0.0) 1e30 else abs(1 / dy); val iz = if (dz == 0.0) 1e30 else abs(1 / dz)
        var tx = if (dx == 0.0) 1e30 else (if (dx > 0) bx + 1 - ex else ex - bx) * ix
        var ty = if (dy == 0.0) 1e30 else (if (dy > 0) by + 1 - ey else ey - by) * iy
        var tz = if (dz == 0.0) 1e30 else (if (dz > 0) bz + 1 - ez else ez - bz) * iz
        var red = 0.0; var green = 0.0; var blue = 0.0; var left = 1.0
        depth = 200.0
        for (step in 0 until 400) {
            val l = look(bx, by, bz)
            if (l != null && l.parts.isNotEmpty()) {
                var from = 1e-4
                for (layer in 0 until 4) {
                    if (!cell(l, ex - bx, ey - by, ez - bz, dx, dy, dz, from)) break
                    val a = (hit.argb ushr 24) / 255.0
                    val k = SHADE[hit.side] * dusk(bx, by, bz, ex + dx * hit.t, ey + dy * hit.t, ez + dz * hit.t, hit.side, l.full) / 255 * a * left
                    red += ((hit.argb shr 16) and 255) * k; green += ((hit.argb shr 8) and 255) * k; blue += (hit.argb and 255) * k
                    left *= 1 - a
                    if (left < .02) { depth = hit.t; return rgb(red, green, blue) }
                    from = hit.t + 1e-4
                }
            }
            if (tx < ty && tx < tz) { bx += sx; tx += ix } else if (ty < tz) { by += sy; ty += iy } else { bz += sz; tz += iz }
            if (bx < -1 || by < -1 || bz < -1 || bx > w || by > h || bz > d) break
        }
        return rgb(red, green, blue)
    }

    // smooth lighting's corners: darker where blocks meet, blended over the face
    private fun dusk(bx: Int, by: Int, bz: Int, px: Double, py: Double, pz: Double, side: Int, full: Boolean): Double {
        if (!full) return 1.0
        val a = AXIS[side]
        val n = if (side == 1 || side == 3 || side == 5) 1 else -1
        val x = bx + if (a == 0) n else 0; val y = by + if (a == 1) n else 0; val z = bz + if (a == 2) n else 0
        val fu = if (a == 0) pz - bz else px - bx
        val fv = if (a == 1) pz - bz else py - by
        fun solid(u: Int, v: Int) = when (a) { 0 -> full(x, y + v, z + u); 1 -> full(x + u, y, z + v); else -> full(x + u, y + v, z) }
        fun corner(u: Int, v: Int): Double {
            val s = solid(u, 0); val t = solid(0, v)
            val c = if (s && t) true else solid(u, v)
            return (1 + (if (s) .2 else 1.0) + (if (t) .2 else 1.0) + (if (c) .2 else 1.0)) / 4
        }
        val lo = corner(-1, -1) * (1 - fu) + corner(1, -1) * fu
        val hi = corner(-1, 1) * (1 - fu) + corner(1, 1) * fu
        return lo * (1 - fv) + hi * fv
    }

    private fun rgb(r: Double, g: Double, b: Double) = (0xFF shl 24) or ((min(1.0, r) * 255).toInt() shl 16) or ((min(1.0, g) * 255).toInt() shl 8) or (min(1.0, b) * 255).toInt()

    private inline fun shoot(c: Camera, width: Int, height: Int, pixel: (Int, Int, Double) -> Unit) {
        val yaw = Math.toRadians(c.yaw.toDouble()); val pitch = Math.toRadians(c.pitch.toDouble())
        val fx = -sin(yaw) * cos(pitch); val fy = -sin(pitch); val fz = cos(yaw) * cos(pitch)
        val rx = -cos(yaw); val rz = -sin(yaw)
        val ux = -sin(yaw) * sin(pitch); val uy = cos(pitch); val uz = cos(yaw) * sin(pitch)
        val k = tan(Math.toRadians(FOV / 2))
        for (j in 0 until height) for (i in 0 until width) {
            val a = (2 * (i + .5) / width - 1) * k * width / height; val b = (1 - 2 * (j + .5) / height) * k
            val dx = fx + rx * a + ux * b; val dy = fy + uy * b; val dz = fz + rz * a + uz * b
            val n = Math.sqrt(dx * dx + dy * dy + dz * dz)
            val colour = trace(c.x - x0, c.y - y0, c.z - z0, dx / n, dy / n, dz / n)
            pixel(j * width + i, colour, depth)
        }
    }

    // Standing at a doorway or a few steps in, whichever shows most: far walls and many colours beat a pillar in your face.
    fun bestCamera(): Camera {
        var best: Camera? = null
        var bestScore = -1.0
        for (door in RoomVariants.doors(plan.instance.design)) {
            val s = RoomPlan.spawn(plan.instance, door)
            for (step in intArrayOf(-2, 1, 5, 9)) for (turn in intArrayOf(0, -30, 30)) {
                val yaw = Math.toRadians(s.yaw.toDouble())
                val x = s.x - sin(yaw) * step; val z = s.z + cos(yaw) * step
                val y = floorAt(x, z) ?: continue
                val c = Camera(x, y + EYE, z, s.yaw + turn, 5f)
                var far = 0.0; var near = 0; val colours = HashSet<Int>()
                shoot(c, 32, 18) { _, colour, dist -> far += min(dist, 28.0); if (dist < 3) near++; colours += colour and 0xE0E0E0 }
                val score = far / 576 + colours.size * .35 - near * .05
                if (score > bestScore) { bestScore = score; best = c }
            }
        }
        return best ?: plan.spawn.let { Camera(it.x, it.y + EYE, it.z, it.yaw, 5f) }
    }

    private fun floorAt(x: Double, z: Double): Int? {
        val bx = floor(x).toInt() - x0; val bz = floor(z).toInt() - z0
        return (67..73).firstOrNull { y -> !open(bx, y - 1 - y0, bz) && open(bx, y - y0, bz) && open(bx, y + 1 - y0, bz) }
    }

    fun picture(width: Int, height: Int, c: Camera = bestCamera()): RoomPicture {
        // 2x2 rays a pixel
        val big = IntArray(width * height * 4)
        shoot(c, width * 2, height * 2) { i, colour, _ -> big[i] = colour }
        return RoomPicture(width, height, IntArray(width * height) { i ->
            val x = i % width * 2; val y = i / width * 2
            var r = 0; var g = 0; var b = 0
            for (q in 0 until 4) { val p = big[(y + q / 2) * width * 2 + x + q % 2]; r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255 }
            (0xFF shl 24) or (r / 4 shl 16) or (g / 4 shl 8) or b / 4
        })
    }

    private companion object {
        const val FOV = 75.0
        const val EYE = 1.62
        val HALF = doubleArrayOf(.5, .5, .5)
        val AXIS = intArrayOf(1, 1, 2, 2, 0, 0)
        // vanilla: down, up, north, south, west, east
        val SHADE = doubleArrayOf(.5, 1.0, .8, .8, .6, .6)
    }
}
