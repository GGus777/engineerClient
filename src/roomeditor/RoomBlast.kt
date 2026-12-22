package com.engineerclient.roomeditor

import net.minecraft.core.BlockPos

// Which crypt or weak wall a Superboom takes. Pure.
object RoomBlast {
    private const val REACH = 2

    // the one the clicked block is part of, else the nearest within reach
    fun group(groups: List<List<BlockPos>>, at: BlockPos): List<BlockPos> {
        fun far(g: List<BlockPos>) = g.minOfOrNull { maxOf(Math.abs(it.x - at.x), Math.abs(it.y - at.y), Math.abs(it.z - at.z)) } ?: Int.MAX_VALUE
        return groups.minByOrNull(::far)?.takeIf { far(it) <= REACH }.orEmpty()
    }
}

object RoomEditorSpeed {
    // 100 % = twice vanilla's
    fun fly(percent: Int): Float = 0.1f * percent.coerceIn(20, 400) / 100f
}
