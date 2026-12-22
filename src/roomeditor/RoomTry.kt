package com.engineerclient.roomeditor

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet

// The room's blocks between creating and testing: a try starts on an untouched room, what was changed while creating comes back after it. Server thread.
// built / tried = the room as made for creating and for a test (other doors), by packed position; what neither has is air. Pure.
class RoomTry<S : Any>(private val built: Long2ObjectOpenHashMap<S>, private val air: S) {
    fun interface Now<S> { fun at(pos: Long): S }
    fun interface Put<S> { fun set(pos: Long, state: S) }

    private var tried = built
    // what creating changed
    private val made = Long2ObjectOpenHashMap<S>()
    var running = false
        private set

    // also again, in a test. Returns how many blocks it put back
    fun start(tried: Long2ObjectOpenHashMap<S>, now: Now<S>, put: Put<S>): Int {
        if (!running) {
            made.clear()
            each(built) { p -> now.at(p).let { if (it != (built[p] ?: air)) made.put(p, it) } }
        }
        val before = this.tried
        this.tried = tried
        running = true
        return lay(now, put, before) { tried[it] ?: air }
    }

    fun end(now: Now<S>, put: Put<S>): Int {
        if (!running) return 0
        running = false
        val before = tried
        tried = built
        return lay(now, put, before) { made[it] ?: built[it] ?: air }
    }

    private inline fun lay(now: Now<S>, put: Put<S>, before: Long2ObjectOpenHashMap<S>, want: (Long) -> S): Int {
        var n = 0
        each(before) { p -> want(p).let { if (now.at(p) != it) { put.set(p, it); n++ } } }
        return n
    }

    private inline fun each(other: Long2ObjectOpenHashMap<S>, body: (Long) -> Unit) {
        val all = LongOpenHashSet(built.keys)
        all.addAll(other.keys)
        all.addAll(tried.keys)
        val i = all.iterator()
        while (i.hasNext()) body(i.nextLong())
    }
}
