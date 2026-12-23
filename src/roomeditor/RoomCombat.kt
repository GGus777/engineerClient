package com.engineerclient.roomeditor

import com.engineerclient.EngineerClient
import com.engineerclient.dungeonpack.pack.mobs.MobArchetype
import com.engineerclient.p3sim.Fight
import com.engineerclient.p3sim.Sim
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB
import java.util.IdentityHashMap

// A mob's name as Hypixel writes it, F7 health. Pure.
object MobTagText {
    // 512600 -> 512.6k, 1300000 -> 1.3M
    fun hp(v: Double): String {
        fun cut(d: Double, unit: String): String { val t = Math.floor(d * 10 + 1e-6).toLong(); return (if (t % 10 == 0L) "${t / 10}" else "${t / 10}.${t % 10}") + unit }
        return if (v >= 1e6) cut(v / 1e6, "M") else if (v >= 1e3) cut(v / 1e3, "k") else "${Math.ceil(v).toLong().coerceAtLeast(0)}"
    }

    // yellow from half its health down
    fun of(arch: MobArchetype, now: Double, max: Double): String? = arch.tag?.let {
        it.head + it.nameColor + (if (it.bold) "§l" else "") + arch.name + "§r " + (if (now > max / 2) "§a" else "§e") + hp(now) + "§r§c❤"
    }
}

// Health of a test's mobs, server thread: Hyperion and arrows take it. Vanilla's own damage never reaches them.
object RoomCombat {
    // recorded: 0 health to gone, 19-21
    private const val DEATH_TICKS = 20

    private class Mob(val arch: MobArchetype?, val tag: ArmorStand?, val max: Double, val died: () -> Unit = {}) { var hp = max }
    private val mobs = IdentityHashMap<Entity, Mob>()

    fun health(arch: MobArchetype): Double = (arch.hp["F7"] ?: arch.hp.values.firstOrNull() ?: 1_000_000L).toDouble()

    fun add(e: LivingEntity, arch: MobArchetype, tag: ArmorStand?) { mobs[e] = Mob(arch, tag, health(arch)) }
    // a secret bat: any hit kills it
    fun addOneHit(e: LivingEntity, died: () -> Unit) { mobs[e] = Mob(null, null, 1.0, died) }
    // the room's mobs; living bats stay, they are secrets
    fun clear() { mobs.entries.removeIf { it.value.arch != null || it.key.isRemoved } }
    fun forget() = mobs.clear()

    @JvmStatic fun has(e: Entity): Boolean = mobs.isNotEmpty() && !e.isRemoved && mobs.containsKey(e)

    fun within(box: AABB): List<LivingEntity> = if (mobs.isEmpty()) emptyList() else mobs.keys.filter { !it.isRemoved && it.boundingBox.intersects(box) }.map { it as LivingEntity }

    fun hurt(e: LivingEntity, damage: Double) {
        val m = mobs[e] ?: return
        m.hp = (m.hp - damage).coerceAtLeast(0.0)
        m.arch?.let { MobTagText.of(it, m.hp, m.max) }?.let { m.tag?.customName = Sim.legacy(it) }
        Sim.players().forEach { it.connection.send(ClientboundHurtAnimationPacket(e)) }
        if (m.hp > 0) return
        mobs.remove(e)
        // vanilla's own fall-over and puff
        e.health = 0f
        Fight.later(DEATH_TICKS, "room mob gone") { m.tag?.discard(); if (!e.isRemoved) e.discard() }
        EngineerClient.logger.info("[ROOMEDITOR][KILL] mob={} left={}", m.arch?.id ?: "bat", mobs.size)
        m.died()
    }
}
