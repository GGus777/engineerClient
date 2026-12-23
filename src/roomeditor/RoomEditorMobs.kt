package com.engineerclient.roomeditor

import com.engineerclient.p3sim.SimServer
import com.engineerclient.EngineerClient
import com.engineerclient.dungeonpack.pack.BundledPacks
import com.engineerclient.dungeonpack.pack.PackFiles
import com.engineerclient.dungeonpack.pack.mobs.MobArchetype
import com.engineerclient.dungeonpack.pack.mobs.MobLayout
import com.engineerclient.dungeonpack.pack.mobs.MobPack
import com.engineerclient.dungeonpack.pack.mobs.MobSpawn
import com.engineerclient.dungeonpack.pack.mobs.RoomMobs
import com.engineerclient.dungeonpack.pack.readGzipJson
import com.engineerclient.p3sim.Sim
import com.engineerclient.p3sim.Station
import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.entity.monster.Enderman
import net.minecraft.world.entity.monster.Silverfish
import net.minecraft.world.entity.monster.skeleton.Skeleton
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton
import net.minecraft.world.entity.monster.spider.Spider
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.Level
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.concurrent.CompletableFuture
import kotlin.math.abs
import kotlin.math.roundToInt

// Where one recorded run had the room's mobs. Pure.
object RoomMobPlan {
    class Spot(val x: Int, val y: Int, val z: Int, val arch: MobArchetype)

    fun of(pack: MobPack, plan: RoomPlan, pick: Int): List<Spot> {
        // the entrance has none; its one recording caught passers-by
        if (plan.instance.design.type == "entrance") return emptyList()
        val room = pack.room(plan.name) ?: return emptyList()
        val runs = runs(room)
        val mobs = ArrayList(if (runs.isEmpty()) usual(room) else runs[Math.floorMod(pick, runs.size)].mobs)
        // which miniboss comes varies per run: any recorded one is this room's
        val boss = pack.minibosses.firstOrNull { it.room == room.name }
        val cell = boss?.cell
        if (boss != null && cell != null && mobs.none { it.arch == boss.arch || pack.archetype(it.arch)?.cls == "miniboss" })
            mobs += MobSpawn(cell.x, cell.y, cell.z, boss.arch, true)
        val design = plan.instance.design
        return mobs.mapNotNull { m ->
            // a few were recorded after walking out of the room
            if (m.x !in 0 until design.w || m.z !in 0 until design.d) return@mapNotNull null
            val arch = pack.archetype(m.arch) ?: return@mapNotNull null
            val w = plan.instance.placement.toWorld(m.x, m.y, m.z)
            Spot(w.x, w.y, w.z, arch)
        }
    }

    fun layouts(pack: MobPack, name: String): Int = pack.room(name)?.let { runs(it).size } ?: 0

    // Typical mob count first: runs that saw only part of the room come last.
    private fun runs(room: RoomMobs): List<MobLayout> {
        val seen = room.layouts.filter { it.mobs.isNotEmpty() }
        val runs = seen.filter { it.fl == "F7" || it.fl == "M7" }.ifEmpty { seen }
        if (runs.isEmpty()) return runs
        val usual = runs.map { it.mobs.size }.sorted()[runs.size / 2]
        return runs.sortedBy { abs(it.mobs.size - usual) }
    }

    private fun usual(room: RoomMobs): List<MobSpawn> {
        val n = ((room.starred?.p50 ?: 0.0) + (room.unstarred?.p50 ?: 0.0)).roundToInt().coerceAtLeast(1)
        return room.cells.sortedByDescending { it.occ }.distinctBy { Triple(it.x, it.y, it.z) }.take(n)
            .map { MobSpawn(it.x, it.y, it.z, it.arch, it.star) }
    }
}

object RoomEditorMobs {
    private val pack: CompletableFuture<MobPack?> by lazy {
        CompletableFuture.supplyAsync {
            runCatching { BundledPacks.JAR.open(PackFiles.MOBS)?.use { MobPack.fromJson(readGzipJson(it)) } }
                .onFailure { EngineerClient.logger.warn("[ROOMEDITOR][MOBS] pack unreadable", it) }.getOrNull()
        }
    }
    private val spawned = ArrayList<Entity>()

    fun preload() { pack }

    // server thread, like clear
    fun spawn(level: ServerLevel, plan: RoomPlan, pick: Int): Int {
        clear()
        if (!pack.isDone) { pack.thenRun { SimServer.run("room mobs") { RoomEditor.refreshMobs() } }; return 0 }
        val mobs = pack.join()
        val spots = mobs?.let { RoomMobPlan.of(it, plan, pick) }.orEmpty()
        for (s in spots) add(level, s)
        val runs = mobs?.let { RoomMobPlan.layouts(it, plan.name) } ?: 0
        val layout = if (runs == 0) "none" else "${Math.floorMod(pick, runs)}/$runs"
        EngineerClient.logger.info("[ROOMEDITOR][MOBS] room=${plan.name.replace(' ', '_')} count=${spots.size} layout=$layout")
        return spots.size
    }

    fun clear() {
        spawned.forEach { it.discard() }
        spawned.clear()
        RoomCombat.clear()
    }

    // the world they were in is gone
    fun forget() { spawned.clear(); RoomCombat.forget() }

    // out of a blown-up crypt, whether the room's own mobs are shown or not
    fun crypt(level: ServerLevel, at: Vec3) {
        val arch = (if (pack.isDone) pack.join() else null)?.archetypes?.firstOrNull { it.id == "crypt_undead" }
            ?: return EngineerClient.logger.warn("[ROOMEDITOR][CRYPT] no crypt mob: mobs still loading, or not in the pack")
        add(level, arch, at)
    }

    private fun add(level: ServerLevel, s: RoomMobPlan.Spot) {
        val pos = BlockPos(s.x, s.y, s.z)
        // the pack only has the block: stand on a slab or carpet, not in it
        val shape = level.getBlockState(pos).getCollisionShape(level, pos)
        val top = if (shape.isEmpty) 0.0 else shape.max(Direction.Axis.Y)
        add(level, s.arch, Vec3(s.x + 0.5, s.y + if (top < 1.0) top else 0.0, s.z + 0.5))
    }

    private fun add(level: ServerLevel, arch: MobArchetype, at: Vec3) {
        val e = entity(level, arch)
        if (e is Mob) e.setNoAi(true)
        arch.equipment?.let { q ->
            q.mainhand?.let { e.setItemSlot(EquipmentSlot.MAINHAND, item(it, q.mainhandName)) }
            q.feet?.let { e.setItemSlot(EquipmentSlot.FEET, item(it, null)) }
        }
        // Fels: "Dinnerbone" turns it upside down
        arch.bodyName?.let { e.setCustomName(Component.literal(it)) }
        place(level, e, at)
        val tag = arch.tag ?: return RoomCombat.add(e, arch, null)
        // name on its own stand, as Hypixel
        val stand = ArmorStand(EntityTypes.ARMOR_STAND, level)
        stand.isInvisible = true
        Station.setMarker(stand)
        val hp = RoomCombat.health(arch)
        MobTagText.of(arch, hp, hp)?.let { stand.setCustomName(Sim.legacy(it)) }
        stand.isCustomNameVisible = true
        place(level, stand, at.add(0.0, tag.dy, 0.0))
        RoomCombat.add(e, arch, stand)
    }

    private fun place(level: ServerLevel, e: Entity, at: Vec3) {
        e.isSilent = true
        e.isPermanentlyInvulnerable = true
        e.setNoGravity(true)
        e.snapTo(at.x, at.y, at.z, 0f, 0f)
        // tagged: the sim's own clean-up removes ones saved with the world
        e.addTag(Sim.TAG)
        level.addFreshEntity(e)
        spawned += e
    }

    private fun entity(level: ServerLevel, arch: MobArchetype): LivingEntity = when (arch.entity) {
        // player NPCs: a mannequin with the recorded skin, like the party bots
        "minecraft:player" -> StillPlayer(level).also { m -> profile(arch)?.let { m.setComponent(DataComponents.PROFILE, it) } }
        "minecraft:skeleton" -> StillSkeleton(level)
        "minecraft:wither_skeleton" -> StillWitherSkeleton(level)
        "minecraft:enderman" -> StillEnderman(level)
        "minecraft:silverfish" -> StillSilverfish(level)
        "minecraft:spider" -> StillSpider(level)
        else -> StillZombie(level)
    }

    private fun profile(arch: MobArchetype): ResolvableProfile? {
        val skin = arch.skin ?: return null
        val value = skin.value ?: return null
        val textures = PropertyMap(ImmutableMultimap.of("textures", Property("textures", value, skin.signature)))
        // profile names are capped at 16 characters, mob names are not
        return ResolvableProfile.createResolved(GameProfile(UUID.nameUUIDFromBytes("roomeditor:${arch.id}".toByteArray()), "mob", textures))
    }

    private fun item(id: String, name: String?): ItemStack {
        val s = ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(id)))
        if (name != null) s.set(DataComponents.CUSTOM_NAME, Component.literal(name))
        return s
    }

    // vanilla deletes monsters in the peaceful sim world (as with SimWither)
    private class StillZombie(level: Level) : Zombie(EntityTypes.ZOMBIE, level) { override fun checkDespawn() {} }
    private class StillSkeleton(level: Level) : Skeleton(EntityTypes.SKELETON, level) { override fun checkDespawn() {} }
    private class StillWitherSkeleton(level: Level) : WitherSkeleton(EntityTypes.WITHER_SKELETON, level) { override fun checkDespawn() {} }
    private class StillEnderman(level: Level) : Enderman(EntityTypes.ENDERMAN, level) { override fun checkDespawn() {} }
    private class StillSilverfish(level: Level) : Silverfish(EntityTypes.SILVERFISH, level) { override fun checkDespawn() {} }
    private class StillSpider(level: Level) : Spider(EntityTypes.SPIDER, level) { override fun checkDespawn() {} }

    // no setNoAi on a mannequin: without this you push it around
    private class StillPlayer(level: Level) : Mannequin(EntityTypes.MANNEQUIN, level) { override fun isEffectiveAi() = false }
}
