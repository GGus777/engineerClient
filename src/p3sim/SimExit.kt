package com.engineerclient.p3sim

/** Out of ADS or the Room Editor, however you left: the Engineer Client menu instead of the bare title screen. Pure, client thread. */
class SimExit {
    private var fromSim = false

    /** Each client tick; true = open the menu now. */
    fun tick(inWorld: Boolean, inSim: Boolean, onTitle: Boolean): Boolean {
        if (inWorld) { fromSim = inSim; return false }
        if (!onTitle || !fromSim) return false
        fromSim = false
        return true
    }
}
