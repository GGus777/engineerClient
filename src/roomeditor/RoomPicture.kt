package com.engineerclient.roomeditor

class RoomPicture(val w: Int, val h: Int, val argb: IntArray) {
    companion object {
        // Screen read back from the GPU (ABGR, bottom row first) -> its w:h middle, averaged down to w x h (a smaller screen: nearest). Pure, slow: off-thread.
        fun ofScreen(abgr: IntArray, sw: Int, sh: Int, w: Int, h: Int): RoomPicture {
            val cw = minOf(sw, sh * w / h); val ch = minOf(sh, sw * h / w)
            val x0 = (sw - cw) / 2; val y0 = (sh - ch) / 2
            val out = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val ax = x0 + x * cw / w; val bx = maxOf(ax + 1, x0 + (x + 1) * cw / w)
                val ay = y0 + y * ch / h; val by = maxOf(ay + 1, y0 + (y + 1) * ch / h)
                var r = 0; var g = 0; var b = 0
                for (j in ay until by) for (i in ax until bx) {
                    val c = abgr[(sh - 1 - j) * sw + i]
                    r += c and 255; g += (c shr 8) and 255; b += (c shr 16) and 255
                }
                val n = (bx - ax) * (by - ay)
                out[y * w + x] = (0xFF shl 24) or (r / n shl 16) or (g / n shl 8) or b / n
            }
            return RoomPicture(w, h, out)
        }
    }
}
