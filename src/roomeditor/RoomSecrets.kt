package com.engineerclient.roomeditor

import com.adm.utils.skyblock.dungeon.DungeonUtils
import com.engineerclient.EngineerClient
import com.engineerclient.dungeonpack.pack.secrets.DesignSecrets
import com.engineerclient.dungeonpack.pack.secrets.SecretPack
import com.engineerclient.dungeonpack.pack.secrets.SecretSite
import com.engineerclient.dungeonpack.pack.secrets.SecretSpawn
import com.engineerclient.dungeonpack.pack.secrets.SecretType
import com.engineerclient.dungeonpack.rooms.BlockStates
import com.engineerclient.dungeonpack.rooms.RoomInstance
import com.engineerclient.p3sim.Blocks
import com.engineerclient.p3sim.Fight
import com.engineerclient.p3sim.Sim
import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import com.mojang.serialization.JsonOps
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import java.util.Base64
import java.util.UUID
import kotlin.random.Random
import net.minecraft.world.level.block.Blocks as B

// A room's secrets in the world, from the secret pack. Pure.
object SecretSpots {
    // state = the chest or head standing there, null for an item or a bat
    class Spot(val id: String, val type: SecretType, val pos: BlockPos, val spawn: SecretSpawn, val radius: Double, val lever: BlockPos?, val state: String?, val counts: Boolean)

    // blocks a secret may have left in the capture; levers stay
    private val BAKED = setOf("chest", "trapped_chest", "player_head", "player_wall_head")
    fun isBaked(state: String) = state.substringBefore('[').removePrefix("minecraft:") in BAKED

    fun of(room: RoomInstance, d: DesignSecrets): List<Spot> {
        val counted = counted(d)
        val turn = room.placement.quarterTurns.mod(4)
        return d.sites.map { s ->
            val state = when (s.type) {
                SecretType.CHEST, SecretType.LOCKED_CHEST -> "minecraft:chest[facing=${s.facings?.get(turn) ?: "north"}]"
                SecretType.ESSENCE, SecretType.KEY -> "minecraft:player_head[rotation=${s.turns?.get(turn) ?: 0}]"
                else -> null
            }
            Spot(s.id, s.type, RoomSpots.world(room, s.pos), s.spawn, s.radius ?: 0.0, s.lever?.let { RoomSpots.world(room, it) }, state, s in counted)
        }
    }

    // as RouteCover: x ids are extras unless the room's total needs them. Neither fits: what a Redstone Key opens is an extra (Golden Oasis)
    internal fun counted(d: DesignSecrets): List<SecretSite> {
        val own = d.sites.filter { !it.id.startsWith('x') }
        return if (own.size == d.max) own else if (d.sites.size == d.max) d.sites else d.sites.filter { it.spawn != SecretSpawn.USE }
    }

    // places to clear before the secrets come
    fun cleared(room: RoomInstance, d: DesignSecrets): List<BlockPos> =
        (d.sites.flatMap { listOfNotNull(it.pos, it.was) } + d.key?.skulls?.map { it.first }.orEmpty()).distinct().map { RoomSpots.world(room, it) }

    // from the block's lowest corner, as measured
    fun near(s: Spot, feet: Vec3): Boolean = feet.distanceToSqr(s.pos.x.toDouble(), s.pos.y.toDouble(), s.pos.z.toDouble()) <= s.radius * s.radius
}

// A test's secrets, server thread. Delays from ADR recordings (315 runs: 5,563 chests, 900 essences, 1,319 items, 1,884 bats, 23 keys).
object RoomSecrets {
    // an essence head goes this long after the click
    private const val ESSENCE_TICKS = 20
    // from your feet to the item
    private const val ITEM_REACH = 3.5
    // the mod knows these heads by profile id
    private const val ESSENCE_ID = "2865274b-3097-394e-8149-ec629c72d850"
    private const val ESSENCE_SKIN = "a3db321a02806ddf18217222afa80ed8f47cc890be3235ef1d90cc8d790733a8"
    private const val KEY_ID = "fed95410-aba1-39df-9b95-1d4f361eb66e"
    private const val KEY_SKIN = "a223e36ac13f0f71abcfbf0c96fdc2010cc3e11ff2b0d8112d0e63f4b4aaa0de"

    private var room: RoomInstance? = null
    private var design: DesignSecrets? = null
    private val waiting = ArrayList<SecretSpots.Spot>()
    private val blocks = HashMap<BlockPos, SecretSpots.Spot>()
    private val taken = HashSet<BlockPos>()
    private val items = HashMap<ItemEntity, SecretSpots.Spot>()
    private val spawned = ArrayList<Entity>()
    private val changed = LinkedHashSet<BlockPos>()
    private var found = 0
    private var hasKey = false
    private var keyUsed = false
    private var told = 0

    // client: items and bats this test really has
    @Volatile private var real: List<SecretSpots.Spot> = emptyList()

    fun hasItem(at: BlockPos) = real.any { it.type == SecretType.ITEM && it.pos.distSqr(at) <= 9 }
    fun hasBat(at: BlockPos) = real.any { it.type == SecretType.BAT && it.pos.distSqr(at) <= 100 }

    // client: the count only ever goes up within a run
    fun forgetCount() { DungeonUtils.currentRoom?.foundSecrets = 0 }

    // the room's blocks were just laid
    fun start(plan: RoomPlan) {
        val d = SecretPack.bundled.design(plan.instance.design.id) ?: return
        room = plan.instance; design = d
        clear(plan.instance, d)
        val spots = SecretSpots.of(plan.instance, d)
        real = spots
        for (s in spots) when (s.spawn) {
            SecretSpawn.START, SecretSpawn.DISCOVERY -> spawn(s)
            SecretSpawn.APPROACH -> waiting += s
            SecretSpawn.USE -> {}
        }
        EngineerClient.logger.info("[ROOMEDITOR][SECRETS] room={} max={} sites={} waiting={}", plan.name, d.max, spots.size, waiting.size)
    }

    // while creating: all of them at once, to look at. Nothing to take, bats hang still
    fun show(plan: RoomPlan) {
        val d = SecretPack.bundled.design(plan.instance.design.id) ?: return
        val level = Sim.level
        clear(plan.instance, d)
        val turn = plan.instance.placement.quarterTurns.mod(4)
        for (s in SecretSpots.of(plan.instance, d)) when (s.type) {
            SecretType.ITEM -> SecretItem(level, s.pos.x + 0.5, s.pos.y.toDouble(), s.pos.z + 0.5, stack(level)).let { it.deltaMovement = Vec3.ZERO; it.isNoGravity = true; add(it) }
            SecretType.BAT -> makeBat(level, s).let { it.setNoAi(true); it.isNoGravity = true; add(it) }
            SecretType.KEY -> for ((p, turns) in d.key?.skulls.orEmpty()) head(RoomSpots.world(plan.instance, p), "minecraft:player_head[rotation=${turns[turn]}]", KEY_ID, KEY_SKIN)
            SecretType.ESSENCE -> head(s.pos, s.state!!, ESSENCE_ID, ESSENCE_SKIN)
            SecretType.CHEST, SecretType.LOCKED_CHEST -> put(s.pos, BlockStates.parse(s.state!!))
        }
    }

    private fun clear(room: RoomInstance, d: DesignSecrets) {
        for (at in SecretSpots.cleared(room, d)) Blocks.get(at)?.let { if (SecretSpots.isBaked(name(it))) put(at, B.AIR.defaultBlockState()) }
        // the capture of Golden Oasis lacks it
        d.key?.let { RoomSpots.world(room, it.socket) }?.let { if (Blocks.get(it)?.isAir == true) put(it, B.REDSTONE_BLOCK.defaultBlockState()) }
    }

    // before the room's blocks are laid again: that puts back what stood in these places
    fun reset() {
        for (at in changed) Blocks.set(at, B.AIR.defaultBlockState())
        spawned.forEach { it.discard() }
        forget()
    }

    // the world they were in is gone
    fun forget() {
        room = null; design = null; real = emptyList()
        waiting.clear(); blocks.clear(); taken.clear(); items.clear(); spawned.clear(); changed.clear()
        found = 0; hasKey = false; keyUsed = false; told = 0
    }

    fun tick() {
        val d = design ?: return
        val now = Fight.serverTick
        val players = Sim.players()
        if (now % SecretPack.bundled.checkEvery == 0) for (s in waiting.filter { s -> players.any { SecretSpots.near(s, it.position()) } }) {
            waiting -= s
            Fight.afterPing("room secret") { spawn(s) }
        }
        for (item in items.keys.toList()) {
            if (item.isRemoved) { items -= item; continue }
            val p = players.firstOrNull { it.position().distanceToSqr(item.position()) <= ITEM_REACH * ITEM_REACH } ?: continue
            val s = items.remove(item) ?: continue
            Fight.afterPing("room secret item") { if (!item.isRemoved) { p.take(item, 1); item.discard(); found(s) } }
        }
        if (d.max > 0 && now - told > 10) players.forEach { it.sendSystemMessage(Component.literal(bar()), true) }
    }

    // the action bar's end; whoever shows it does so for the next 10 ticks
    fun bar(): String {
        val max = design?.max ?: return ""
        told = Fight.serverTick
        return if (max > 0) "          §7${found.coerceAtMost(max)}/$max Secrets" else ""
    }

    // a right click on a block; the item held does its own thing too
    fun click(pos: BlockPos, face: Direction) {
        val key = design?.key
        val at = pos.immutable()
        if (at in blocks) Fight.afterPing("room secret click") { take(at) }
        else if (key != null && hasKey && !keyUsed && at == RoomSpots.world(room!!, key.socket)) Fight.afterPing("room key") { useKey(at, face) }
    }

    private fun take(at: BlockPos) {
        val s = blocks[at] ?: return
        when (s.type) {
            SecretType.CHEST, SecretType.LOCKED_CHEST -> {
                if (s.type == SecretType.LOCKED_CHEST && s.lever?.let(RoomMechanics::isPulled) == false) return Sim.chat("§cThat chest is locked!")
                if (!taken.add(at)) return Sim.chat("§cThis chest has already been searched!")
                val lid = ClientboundBlockEventPacket(at, B.CHEST, 1, 1)
                Sim.players().forEach { it.connection.send(lid) }
                Sim.sound(SoundEvents.CHEST_OPEN, 0.5f, 0.9f + Random.nextFloat() * 0.1f, Vec3.atCenterOf(at), SoundSource.BLOCKS)
                found(s)
            }
            SecretType.ESSENCE -> {
                if (!taken.add(at)) return
                Sim.chat("§fYou found a §r§dWither Essence§r§f! Everyone gains an extra essence!")
                found(s)
                Fight.later(ESSENCE_TICKS, "room essence gone", RoomEditor.thisTry { blocks -= at; put(at, B.AIR.defaultBlockState()) })
            }
            SecretType.KEY -> {
                blocks -= at
                hasKey = true
                put(at, B.AIR.defaultBlockState())
                Sim.chat("§aYou found a Secret Redstone Key!")
            }
            else -> {}
        }
    }

    // the key's place counts, not the key; all it opens goes on the same tick
    private fun useKey(at: BlockPos, face: Direction) {
        val here = room ?: return
        val key = design?.key ?: return
        if (keyUsed) return
        keyUsed = true
        val side = key.head == "face" && face.axis.isHorizontal
        head(if (side) at.relative(face) else at.above(), if (side) "minecraft:player_wall_head[facing=${face.serializedName}]" else "minecraft:player_head[rotation=0]", KEY_ID, KEY_SKIN)
        Sim.chat("§7§oYou hear something open...")
        for ((p, state) in key.cells) put(RoomSpots.world(here, p), BlockStates.rotated(state, here.placement.quarterTurns))
        val spots = SecretSpots.of(here, design!!)
        spots.filter { it.spawn == SecretSpawn.USE }.forEach(::spawn)
        spots.firstOrNull { it.type == SecretType.KEY }?.let(::found)
    }

    private fun found(s: SecretSpots.Spot) {
        if (s.counts) found++
        EngineerClient.logger.info("[ROOMEDITOR][SECRET] id={} type={} found={}/{}", s.id, s.type.word, found, design?.max)
    }

    private fun spawn(s: SecretSpots.Spot) {
        val level = Sim.level
        when (s.type) {
            SecretType.ITEM -> SecretItem(level, s.pos.x + spread(), s.pos.y + spread(), s.pos.z + spread(), stack(level)).let { items[it] = s; add(it) }
            SecretType.BAT -> bat(level, s)
            SecretType.KEY -> {
                // one of a few places, another each run
                val (p, turns) = design?.key?.skulls?.randomOrNull() ?: return
                val at = RoomSpots.world(room ?: return, p)
                blocks[at] = s
                head(at, "minecraft:player_head[rotation=${turns[room!!.placement.quarterTurns.mod(4)]}]", KEY_ID, KEY_SKIN)
            }
            SecretType.ESSENCE -> { blocks[s.pos] = s; head(s.pos, s.state!!, ESSENCE_ID, ESSENCE_SKIN) }
            SecretType.CHEST, SecretType.LOCKED_CHEST -> { blocks[s.pos] = s; put(s.pos, BlockStates.parse(s.state!!)) }
        }
    }

    // vanilla's scatter for a dropped item
    private fun spread() = 0.15 + Random.nextDouble() * 0.7

    private fun stack(level: ServerLevel): ItemStack {
        val pack = SecretPack.bundled
        var left = Random.nextDouble() * pack.items.sumOf { it.second }
        val name = (pack.items.firstOrNull { left -= it.second; left <= 0 } ?: pack.items.last()).first
        val made = pack.stacks[name]?.let { ItemStack.CODEC.parse(level.registryAccess().createSerializationContext(JsonOps.INSTANCE), it).result().orElse(null) }
        if (made == null) EngineerClient.logger.warn("[ROOMEDITOR][SECRET] no item for {}", name)
        return made ?: ItemStack(Items.PAPER).also { it.set(DataComponents.CUSTOM_NAME, Component.literal(name)) }
    }

    // hangs under a block and flies off when you come near: vanilla's own bat
    private fun makeBat(level: ServerLevel, s: SecretSpots.Spot): SecretBat {
        val up = s.pos.above()
        val hangs = level.getBlockState(up).isRedstoneConductor(level, up)
        val bat = SecretBat(level)
        bat.isResting = hangs
        bat.setPersistenceRequired()
        bat.snapTo(s.pos.x + 0.5, s.pos.y + if (hangs) 0.1 else 0.5, s.pos.z + 0.5, 0f, 0f)
        return bat
    }

    private fun bat(level: ServerLevel, s: SecretSpots.Spot) {
        val bat = makeBat(level, s)
        add(bat)
        RoomCombat.addOneHit(bat) {
            // the mod hears a secret bat by this volume
            Sim.everyone { Sim.sound(SoundEvents.BAT_DEATH, 0.1f, 1f, bat.position(), SoundSource.NEUTRAL) }
            found(s)
        }
    }

    private fun add(e: Entity) { Sim.spawn(e); spawned += e }

    private fun put(at: BlockPos, state: BlockState) { changed += at; Blocks.set(at, state) }

    private fun head(at: BlockPos, state: String, id: String, skin: String) {
        val s = BlockStates.parse(state)
        put(at, s)
        val value = Base64.getEncoder().encodeToString("""{"textures":{"SKIN":{"url":"http://textures.minecraft.net/texture/$skin"}}}""".toByteArray())
        val profile = GameProfile(UUID.fromString(id), "", PropertyMap(ImmutableMultimap.of("textures", Property("textures", value))))
        val be = Sim.level.getBlockEntity(at) as? SkullBlockEntity ?: return
        be.applyComponentsFromItemStack(ItemStack(Items.PLAYER_HEAD).also { it.set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile)) })
        be.setChanged()
        Sim.level.sendBlockUpdated(at, s, s, 3)
    }

    private fun name(s: BlockState) = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.block).toString()

    // taken by tick(), from as far as Hypixel lets you
    private class SecretItem(level: Level, x: Double, y: Double, z: Double, stack: ItemStack) : ItemEntity(level, x, y, z, stack) {
        init { setNeverPickUp(); setUnlimitedLifetime() }
        override fun playerTouch(player: Player) {}
    }

    // killed by RoomCombat only
    private class SecretBat(level: Level) : Bat(EntityTypes.BAT, level) {
        override fun checkDespawn() {}
        override fun hurtServer(level: ServerLevel, source: DamageSource, amount: Float) = false
    }
}
