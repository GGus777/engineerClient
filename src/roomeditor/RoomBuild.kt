package com.engineerclient.roomeditor

import com.engineerclient.dungeonpack.pack.rooms.RoomPack
import com.engineerclient.dungeonpack.rooms.BlockStates
import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.block.EntityBlock
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.level.levelgen.Heightmap
import java.util.Base64
import java.util.EnumSet
import java.util.UUID

// A RoomPlan as blocks, written into the sim world's chunks as they generate (P3SimWorldMixin; worker threads, read only).
class RoomBuild(val plan: RoomPlan, pack: RoomPack) {
    private val room = plan.instance
    private val states: Array<BlockState> = Array(room.volume.palette.size) { BlockStates.rotated(room.volume.palette[it], room.placement.quarterTurns) }
    private val edits = plan.edits.groupBy { chunkKey(it.x shr 4, it.z shr 4) }
    // head textures by place, base64
    private val heads = HashMap<BlockPos, String>().apply {
        for (b in room.design.blockEntities) {
            val value = b.tex?.let { pack.texture(it) }?.value ?: continue
            val w = room.placement.toWorld(b.pos.x, b.pos.y, b.pos.z)
            put(BlockPos(w.x, w.y, w.z), value)
        }
        for (e in plan.edits) if (e.texture != null)
            put(BlockPos(e.x, e.y, e.z), Base64.getEncoder().encodeToString("""{"textures":{"SKIN":{"url":"http://textures.minecraft.net/texture/${e.texture}"}}}""".toByteArray()))
    }

    // every block that isn't air, by packed position (RoomTry)
    val blocks: Long2ObjectOpenHashMap<BlockState> by lazy {
        val out = Long2ObjectOpenHashMap<BlockState>()
        val v = room.volume
        for (z in 0 until room.design.d) for (x in 0 until room.design.w) for (y in v.y0 until v.y0 + v.h) {
            val i = v.paletteIndexAt(x, y, z)
            if (i == 0 || states[i].isAir) continue
            val w = room.placement.toWorld(x, y, z)
            out.put(BlockPos.asLong(w.x, w.y, w.z), states[i])
        }
        for (e in plan.edits) {
            val s = BlockStates.rotated(e.state, e.quarterTurns)
            val at = BlockPos.asLong(e.x, e.y, e.z)
            if (s.isAir) out.remove(at) else out.put(at, s)
        }
        out
    }

    fun skull(pos: BlockPos): ItemStack? = heads[pos]?.let(::skull)

    private fun skull(value: String): ItemStack {
        val profile = GameProfile(UUID.nameUUIDFromBytes(value.toByteArray()), "", PropertyMap(ImmutableMultimap.of("textures", Property("textures", value))))
        return ItemStack(Items.PLAYER_HEAD).also { it.set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile)) }
    }

    private fun chunkKey(x: Int, z: Int) = (x.toLong() shl 32) or (z.toLong() and 0xffffffffL)

    fun fill(chunk: ChunkAccess) {
        val cx = chunk.pos.minBlockX; val cz = chunk.pos.minBlockZ
        val v = room.volume
        val withEntity = LinkedHashMap<BlockPos, BlockState>()
        var wrote = false
        fun put(x: Int, y: Int, z: Int, s: BlockState) {
            val si = chunk.getSectionIndex(y)
            if (si < 0 || si >= chunk.sections.size) return
            chunk.getSection(si).setBlockState(x and 15, y and 15, z and 15, s, false)
            wrote = true
            val pos = BlockPos(x, y, z)
            if (s.hasBlockEntity()) withEntity[pos] = s else withEntity.remove(pos)
        }
        for (z in cz until cz + 16) for (x in cx until cx + 16) {
            val (ix, iz) = room.placement.toCanonical(x, z) ?: continue
            for (y in v.y0 until v.y0 + v.h) {
                val i = v.paletteIndexAt(ix, y, iz)
                if (i != 0 && !states[i].isAir) put(x, y, z, states[i])
            }
        }
        for (e in edits[chunkKey(cx shr 4, cz shr 4)].orEmpty()) put(e.x, e.y, e.z, BlockStates.rotated(e.state, e.quarterTurns))
        if (!wrote) return
        for ((pos, s) in withEntity) {
            val be = (s.block as? EntityBlock)?.newBlockEntity(pos, s) ?: continue
            if (be is SkullBlockEntity) skull(pos)?.let(be::applyComponentsFromItemStack)
            chunk.setBlockEntity(be)
        }
        Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.WORLD_SURFACE_WG, Heightmap.Types.OCEAN_FLOOR_WG))
    }
}
