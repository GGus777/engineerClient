package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.rooms.RoomVolume

// Picture of a room made from its blocks, seen from a corner with the roof off. Canonical frame. Pure, slow: off-thread only.
class RoomPicture(val w: Int, val h: Int, val argb: IntArray) {
    companion object {
        private const val FLOOR = 69
        // blocks above the floor kept in a photo
        private const val HEIGHT = 20
        // the two walls nearest the viewer stop here, or they'd hide the room
        private const val NEAR_WALL = 1

        private fun shade(rgb: Int, k: Double): Int {
            fun c(s: Int) = (((rgb shr s) and 0xFF) * k).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (c(16) shl 16) or (c(8) shl 8) or c(0)
        }

        // Highest y of a column under the roof: the first block below the first gap from the top. null = solid all the way (a wall) or empty.
        private fun underRoof(v: RoomVolume, tints: Array<BlockTints.Tint>, x: Int, z: Int): Int? {
            var y = v.y0 + v.h - 1
            fun open(y: Int) = tints[v.paletteIndexAt(x, y, z)].top < 0
            while (y >= v.y0 && open(y)) y--
            while (y >= v.y0 && !open(y)) y--
            if (y < FLOOR) return null
            while (y >= v.y0 && open(y)) y--
            return if (y < v.y0) null else y
        }

        // From the south-east corner, looking down north-west. s = half a block's width in pixels.
        fun photo(v: RoomVolume): RoomPicture {
            val s = if (maxOf(v.w, v.d) <= 31) 4 else if (maxOf(v.w, v.d) <= 63) 3 else 2
            val tints = Array(v.palette.size) { BlockTints.of(v.palette[it]) }
            val low = maxOf(v.y0, FLOOR - 8)
            val high = minOf(v.y0 + v.h - 1, FLOOR + HEIGHT)
            val cut = IntArray(v.w * v.d) {
                val x = it % v.w; val z = it / v.w
                val y = underRoof(v, tints, x, z)
                when {
                    y != null && x < v.w - 2 && z < v.d - 2 -> minOf(high, roofGap(v, tints, x, z))
                    x < v.w / 2 && z < v.d - 2 || z < v.d / 2 && x < v.w - 2 -> high
                    else -> FLOOR + NEAR_WALL
                }
            }
            fun solid(x: Int, y: Int, z: Int) = v.contains(x, y, z) && y <= cut[z * v.w + x] && tints[v.paletteIndexAt(x, y, z)].top >= 0
            val w = (v.w + v.d) * s
            val h = (v.w + v.d) * s / 2 + (high - low + 1) * s
            val out = IntArray(w * h)
            for (y in low..high) for (z in 0 until v.d) for (x in 0 until v.w) {
                if (!solid(x, y, z)) continue
                val up = !solid(x, y + 1, z); val south = !solid(x, y, z + 1); val east = !solid(x + 1, y, z)
                if (!up && !south && !east) continue
                val t = tints[v.paletteIndexAt(x, y, z)]
                val cx = (x - z + v.d) * s
                val cy = (x + z) * s / 2 + (high - y) * s
                val bright = (0.92 + (y - FLOOR) * 0.012).coerceIn(0.6, 1.15)
                for (dx in -s until s) {
                    // half height of the top face at this column
                    val half = (s - (if (dx < 0) -dx - 1 else dx)) / 2
                    val px = cx + dx
                    if (px !in 0 until w) continue
                    fun put(py: Int, c: Int) { if (py in 0 until h) out[py * w + px] = c }
                    if (up) for (py in cy + s / 2 - half..cy + s / 2 + half) put(py, shade(t.top, bright))
                    val edge = cy + s / 2 + half
                    if (dx < 0 && south) for (py in edge until edge + s) put(py, shade(t.side, bright * 0.78))
                    if (dx >= 0 && east) for (py in edge until edge + s) put(py, shade(t.side, bright * 0.6))
                }
            }
            return RoomPicture(w, h, out).trimmed()
        }

        // lowest block of the roof over a column, less one
        private fun roofGap(v: RoomVolume, tints: Array<BlockTints.Tint>, x: Int, z: Int): Int {
            var y = v.y0 + v.h - 1
            while (y >= v.y0 && tints[v.paletteIndexAt(x, y, z)].top < 0) y--
            while (y >= v.y0 && tints[v.paletteIndexAt(x, y, z)].top >= 0) y--
            return y
        }
    }

    private fun trimmed(): RoomPicture {
        var x0 = w; var x1 = -1; var y0 = h; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) if (argb[y * w + x] != 0) { x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y) }
        if (x1 < 0) return this
        val nw = x1 - x0 + 1; val nh = y1 - y0 + 1
        return RoomPicture(nw, nh, IntArray(nw * nh) { argb[(it / nw + y0) * w + it % nw + x0] })
    }
}
