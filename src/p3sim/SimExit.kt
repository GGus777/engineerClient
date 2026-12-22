package com.engineerclient.p3sim

/** Out of ADS or the Room Editor, however you left: the Engineer Client menu instead of the bare title screen. Pure, client thread. */
class SimExit {
    private var world: Any? = null
    private var fromSim = false

    /** Each client tick, world = the one you are in; true = open the menu now. onExit: a screen you end up on out of a world (a party's guests: the server list). */
    fun tick(world: Any?, inSim: Boolean, onExit: Boolean): Boolean {
        // the sim's server may stop before its world goes: only another world forgets it
        if (world !== this.world) { this.world = world; if (world != null) fromSim = false }
        if (world != null) { if (inSim) fromSim = true; return false }
        if (!onExit || !fromSim) return false
        fromSim = false
        return true
    }
}
