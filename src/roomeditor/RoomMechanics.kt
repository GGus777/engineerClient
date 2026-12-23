package com.engineerclient.roomeditor

import com.engineerclient.EngineerClient
import com.engineerclient.dungeonpack.pack.Pos
import com.engineerclient.dungeonpack.rooms.RoomInstance
import com.engineerclient.p3sim.Blocks
import com.engineerclient.p3sim.CarriedBlock
import com.engineerclient.p3sim.Fight
import com.engineerclient.p3sim.Sim
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import net.minecraft.world.level.block.Blocks as B

// What a room's levers and Superboom spots are, in the world. Pure.
object RoomSpots {
    class Boom(val cells: List<BlockPos>, val crypt: Boolean)

    // null = not a lever that opens something (or the pack doesn't know what)
    fun opens(room: RoomInstance, lever: BlockPos): List<BlockPos>? =
        room.design.levers.firstOrNull { it.opens.isNotEmpty() && world(room, it.pos) == lever }?.opens?.map { world(room, it) }

    // the crypt or weak wall a Superboom on this block takes; null = none in reach
    fun boom(room: RoomInstance, at: BlockPos): Boom? {
        val walls = room.design.superboomWalls.map { g -> g.map { world(room, it) } }
        val crypts = room.design.crypts.map { g -> g.map { world(room, it) } }
        val hit = RoomBlast.group(walls + crypts, at)
        return if (hit.isEmpty()) null else Boom(hit, crypts.any { it === hit })
    }

    // where a crypt's mob stands: its middle, on its lowest block's floor (recorded: 687 of 696)
    fun cryptMiddle(cells: List<BlockPos>) = Vec3(
        (cells.minOf { it.x } + cells.maxOf { it.x } + 1) / 2.0, cells.minOf { it.y }.toDouble(), (cells.minOf { it.z } + cells.maxOf { it.z } + 1) / 2.0,
    )

    fun world(room: RoomInstance, p: Pos): BlockPos = room.placement.toWorld(p.x, p.y, p.z).let { BlockPos(it.x, it.y, it.z) }
}

// A test's levers and blown-up crypts and walls, server thread. From ADR recordings (717 lever openings, 2,555 blasts): nothing comes back before the next try.
object RoomMechanics {
    // the opened blocks are barriers this long, then air (25 +-1)
    const val BARRIER_TICKS = 25
    // blocks seen dropping: hang, fall 0.2 a tick, gone
    private const val HANG = 7
    private const val FALL = 0.2
    private const val GONE = 41
    // the carrying bat, under the block's place
    private const val BAT_Y = -0.7

    private val used = HashSet<BlockPos>()
    private val falling = ArrayList<Entity>()

    fun reset() {
        used.clear()
        falling.forEach { it.discard() }
        falling.clear()
        RoomSecrets.reset()
    }

    // the world they were in is gone
    fun forget() { used.clear(); falling.clear(); RoomSecrets.forget() }

    // its chest is unlocked
    fun isPulled(lever: BlockPos) = lever in used

    fun drop(k: Int): Double = FALL * (k - HANG).coerceAtLeast(0)

    // false = not ours: it only flips
    fun pull(lever: BlockPos): Boolean {
        if (!RoomEditor.testing) return false
        val room = RoomEditor.plan ?: return false
        val cells = RoomSpots.opens(room.instance, lever) ?: run { used += lever.immutable(); return false }
        if (!used.add(lever.immutable())) { Sim.chat("§cThis lever has already been used."); return true }
        com.engineerclient.p3sim.SimItems.vanillaLeverToggle(lever)
        Sim.chat("§cYou hear the sound of something opening...")
        val closed = cells.mapNotNull { c -> Blocks.get(c)?.takeIf { !it.isAir }?.let { c to it } }
        for ((c, _) in closed) Blocks.set(c, B.BARRIER.defaultBlockState())
        val of = RoomEditor.tries
        Fight.later(1, "room lever blocks") { if (of == RoomEditor.tries) fall(closed, of) }
        Fight.later(BARRIER_TICKS, "room lever open") {
            if (of == RoomEditor.tries) for ((c, _) in closed) if (Blocks.get(c)?.block == B.BARRIER) Blocks.set(c, B.AIR.defaultBlockState())
        }
        EngineerClient.logger.info("[ROOMEDITOR][LEVER] room={} at={} blocks={}/{}", room.name, lever.toShortString(), closed.size, cells.size)
        return true
    }

    private fun fall(cells: List<Pair<BlockPos, BlockState>>, of: Int) {
        val bats = cells.map { (c, s) ->
            val bat = Blocks.carrier(c.x + 0.5, c.y + BAT_Y, c.z + 0.5)
            val block = CarriedBlock(Sim.level, s)
            block.snapTo(c.x + 0.5, c.y + BAT_Y, c.z + 0.5, 0f, 0f)
            Sim.spawn(block)
            falling += bat; falling += block
            Fight.later(1, "room lever carry") { if (!bat.isRemoved && !block.isRemoved) block.startRiding(bat, true, false) }
            bat to c
        }
        for (k in HANG + 1 until GONE) Fight.later(k - 1, "room lever fall") {
            if (of == RoomEditor.tries) for ((bat, c) in bats) if (!bat.isRemoved) bat.snapTo(c.x + 0.5, c.y + BAT_Y - drop(k), c.z + 0.5, bat.yRot, 0f)
        }
        Fight.later(GONE - 1, "room lever fallen") {
            if (of != RoomEditor.tries) return@later
            for ((bat, _) in bats) { bat.passengers.toList().forEach { it.discard() }; bat.discard() }
            falling.removeAll { it.isRemoved }
        }
    }

    // the blast itself: SimItems
    fun boom(at: BlockPos) {
        val room = RoomEditor.plan ?: return
        val hit = RoomSpots.boom(room.instance, at) ?: return
        var n = 0
        for (c in hit.cells) if (Blocks.get(c)?.isAir == false) { Blocks.set(c, B.AIR.defaultBlockState()); n++ }
        // blown up already
        if (n == 0) return
        if (hit.crypt && RoomEditor.testing) RoomEditorMobs.crypt(Sim.level, RoomSpots.cryptMiddle(hit.cells))
        EngineerClient.logger.info("[ROOMEDITOR][BOOM] room={} at={} kind={} blocks={}", room.name, at.toShortString(), if (hit.crypt) "crypt" else "wall", n)
    }
}
