package com.engineerclient.p3sim

// What one player's Dungeonbreaker broke, and when each comes back. T = a block.
class BreakerLog<T>(private val most: Int) {
    private class Broken<T>(val what: T, val at: Int, val stays: Boolean) { var backAt = Int.MAX_VALUE }

    private val broken = ArrayDeque<Broken<T>>()
    // the last ones that come back: one more sends the oldest back early
    private val window = ArrayDeque<Broken<T>>()

    val all: List<T> get() = broken.map { it.what }

    fun add(what: T, now: Int, stays: Boolean) {
        val b = Broken(what, now, stays)
        broken.addLast(b)
        if (stays) return
        window.addLast(b)
        if (window.size > most) window.removeFirst().let { it.backAt = minOf(it.backAt, now + EARLY) }
    }

    // back now; each one keeps the mode it was broken in
    fun due(now: Int, regen: Int): List<T> {
        if (broken.isEmpty()) return emptyList()
        val back = broken.filter { !it.stays && (now - it.at >= regen || now >= it.backAt) }
        if (back.isEmpty()) return emptyList()
        broken.removeAll(back.toSet())
        return back.map { it.what }
    }

    fun takeAll(): List<T> = all.also { clear() }
    fun clear() { broken.clear(); window.clear() }
    fun clearWindow() = window.clear()

    // the 21st break brings the oldest back 41t later, never past the regen timer
    private companion object { const val EARLY = 41 }
}
