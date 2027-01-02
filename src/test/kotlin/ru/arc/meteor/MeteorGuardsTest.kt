package ru.arc.meteor

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeInstance
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Arrow
import org.bukkit.entity.Entity
import org.bukkit.entity.Parched
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockDispenseArmorEvent
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.entity.EntityTargetEvent
import org.bukkit.event.entity.EntityTransformEvent
import org.bukkit.inventory.EntityEquipment
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID
import java.util.function.Consumer

class MeteorGuardsTest : StringSpec({
    "four player kills unlock only after the tick, with no loot or XP even on the chief" {
        arena {
            guards.tick() shouldBe false
            guards.spawn(posts) shouldBe true
            guards.remaining shouldBe 4
            mobs.forEach { mob ->
                val gear = mob.equipment
                verify {
                    mob.isPersistent = false
                    mob.canPickupItems = false
                    gear.setDropChance(EquipmentSlot.HAND, 0f)
                    gear.setDropChance(EquipmentSlot.CHEST, 0f)
                }
            }
            val chiefGear = mobs.last().equipment
            verify { chiefGear.setDropChance(EquipmentSlot.HEAD, 0f) }

            death(mobs.first()).isCancelled = true // a later listener revives it
            guards.tick() shouldBe true
            guards.remaining shouldBe 4
            mobs.forEachIndexed { index, mob ->
                val source = if (index == 1) arrowAt(playerAt.clone()) else melee
                val event = death(mob, source)
                event.drops.size shouldBe 0
                event.droppedExp shouldBe 0
                dead(mob)
                guards.remaining shouldBe 4 - index
                guards.tick() shouldBe true
                guards.remaining shouldBe 3 - index
            }
        }
    }

    "frost armour shatters only after a confirmed chief kill, leaving all survivors vulnerable" {
        arena {
            guards.spawn(posts, MeteorType.FROST) shouldBe true
            mobs.forEach { mob ->
                val gear = mob.equipment
                val resistance = checkNotNull(mob.getAttribute(Attribute.KNOCKBACK_RESISTANCE))
                verify {
                    gear.setItem(EquipmentSlot.LEGS, match { it.type == Material.DIAMOND_LEGGINGS }, true)
                    gear.setDropChance(EquipmentSlot.LEGS, 0f)
                    resistance.baseValue = 0.65
                }
            }
            val chief = mobs.last()
            val chiefGear = chief.equipment
            verify { chiefGear.setItem(EquipmentSlot.HEAD, match { it.type == Material.BLUE_ICE }, true) }
            death(chief).isCancelled = true
            kill(mobs.first())
            guards.tick() shouldBe true
            guards.remaining shouldBe 3
            val survivors = mobs.slice(1..2)
            survivors.forEach { mob ->
                val gear = mob.equipment
                verify(exactly = 0) { gear.setItem(EquipmentSlot.LEGS, null, true) }
            }
            kill(chief)
            guards.tick() shouldBe true
            guards.remaining shouldBe 2
            guards.tick() shouldBe true
            survivors.forEach { mob ->
                val gear = mob.equipment
                val resistance = checkNotNull(mob.getAttribute(Attribute.KNOCKBACK_RESISTANCE))
                verify(exactly = 1) {
                    gear.setItem(EquipmentSlot.LEGS, null, true)
                    resistance.baseValue = 0.0
                }
                kill(mob)
            }
            guards.tick() shouldBe true
            guards.remaining shouldBe 0
        }
    }

    "void survivors gain speed and damage per confirmed kill without healing or bypassing protection" {
        arena {
            guards.spawn(posts, MeteorType.VOID) shouldBe true
            val chief = mobs.last()
            val gear = chief.equipment
            val speed = checkNotNull(chief.getAttribute(Attribute.MOVEMENT_SPEED))
            val damage = checkNotNull(chief.getAttribute(Attribute.ATTACK_DAMAGE))
            verify {
                gear.setItem(EquipmentSlot.HEAD, match { it.type == Material.CRYING_OBSIDIAN }, true)
                damage.baseValue = 6.5
                chief.health = 80.0
            }
            death(mobs.first()).isCancelled = true
            guards.tick() shouldBe true
            guards.remaining shouldBe 4
            verify(exactly = 1) { damage.baseValue = any() }

            kill(mobs.first())
            kill(mobs[1])
            guards.tick() shouldBe true
            guards.remaining shouldBe 2
            verify {
                damage.baseValue = 7.5
                speed.baseValue = 0.315
            }
            kill(mobs[2])
            guards.tick() shouldBe true
            guards.remaining shouldBe 1
            guards.tick() shouldBe true
            verify(exactly = 1) {
                damage.baseValue = 8.0
                speed.baseValue = 0.33
                chief.health = any()
            }
            claimedX = playerAt.blockX
            hit(chief, player).isCancelled shouldBe true
            claimedX = null
            hit(chief, player).isCancelled shouldBe false
            kill(chief)
            guards.tick() shouldBe true
            guards.remaining shouldBe 0
        }
    }

    "a rejected spawn rolls back earlier actors and unregisters the listener" {
        arena {
            rejectAt = 2
            guards.spawn(posts) shouldBe false
            mobs.size shouldBe 3
            mobs.take(2).forEach { mob -> verify(exactly = 1) { mob.remove() } }
            guards.tick() shouldBe false
            EntityDeathEvent.getHandlerList().registeredListeners.none { it.listener === guards } shouldBe true
        }
    }

    "unloading a guard invalidates the encounter even if a death was queued" {
        arena {
            guards.spawn(posts) shouldBe true
            val mob = mobs.first()
            death(mob)
            dead(mob)
            paper.callEvent(EntityRemoveEvent(mob, EntityRemoveEvent.Cause.UNLOAD))
            guards.tick() shouldBe false
            guards.remaining shouldBe 4
        }
    }

    "a missing mob without a death cannot unlock the meteor" {
        arena {
            guards.spawn(posts) shouldBe true
            val mob = mobs.last()
            every { mob.isValid } returns false
            every { mob.isInWorld } returns false
            guards.tick() shouldBe false
            guards.remaining shouldBe 4
        }
    }

    "a previous player hit cannot turn an environmental death into a kill" {
        arena {
            guards.spawn(posts) shouldBe true
            val mob = mobs.first()
            val fall = mockk<DamageSource>()
            every { fall.causingEntity } returns null
            paper.callEvent(EntityDamageEvent(mob, DamageCause.FALL, fall, 3.0)).isCancelled shouldBe true
            death(mob, fall)
            dead(mob)
            guards.tick() shouldBe false
            guards.remaining shouldBe 4
        }
    }

    "attacks, arrow origins and targets stay inside the unclaimed fighting area" {
        arena {
            guards.spawn(posts) shouldBe true
            val mob = mobs.first()
            fun target() = paper.callEvent(EntityTargetEvent(mob, player, EntityTargetEvent.TargetReason.CLOSEST_PLAYER))
            playerAt.x = 16.0
            target().isCancelled shouldBe false
            hit(player, mob).isCancelled shouldBe false
            hit(mob, player).isCancelled shouldBe false
            val arrow = arrowAt(playerAt.clone())
            hit(arrow.directEntity!!, mob, arrow).isCancelled shouldBe false
            val outside = arrowAt(playerAt.clone().add(0.01, 0.0, 0.0))
            hit(outside.directEntity!!, mob, outside).isCancelled shouldBe true
            playerAt.x = 16.01
            target().isCancelled shouldBe true
            hit(mob, player).isCancelled shouldBe true
            hit(arrow.directEntity!!, mob, arrow).isCancelled shouldBe true
            playerAt.x = 8.0
            claimedX = 8
            hit(player, mob).isCancelled shouldBe true
            hit(mob, player).isCancelled shouldBe true
            every { mob.target } returns player
            guards.tick() shouldBe true
            verify { mob.target = null }
            playerAt.x = 0.0
            playerAt.y += 6.01
            target().isCancelled shouldBe true
            playerAt.y -= 6.01
            every { player.gameMode } returns GameMode.CREATIVE
            hit(player, mob).isCancelled shouldBe true
        }
    }

    "a displaced fighter returns to its post, an ordinary mob keeps its AI and drops" {
        arena {
            guards.spawn(posts) shouldBe true
            val mob = mobs.first()
            val away = base.clone().add(18.0, 0.0, 0.0)
            every { mob.location } returns away
            hit(player, mob).isCancelled shouldBe true
            hit(mob, player).isCancelled shouldBe true
            every { mob.teleport(posts.first()) } answers {
                every { mob.location } returns posts.first()
                true
            }
            guards.tick() shouldBe true
            verify(exactly = 1) { mob.teleport(posts.first()) }
            val ordinary = fighter(away)
            hit(ordinary, player).isCancelled shouldBe false
            val event = death(ordinary)
            event.drops.size shouldBe 1
            event.droppedExp shouldBe 7
            fun transform(actor: Parched) = paper.callEvent(
                EntityTransformEvent(actor, listOf(ordinary), EntityTransformEvent.TransformReason.FROZEN),
            )
            transform(mob).isCancelled shouldBe true
            transform(ordinary).isCancelled shouldBe false
            fun dispense(actor: Parched) = paper.callEvent(
                BlockDispenseArmorEvent(mockk(), ItemStack.of(Material.IRON_HELMET), actor),
            )
            dispense(mob).isCancelled shouldBe true
            dispense(ordinary).isCancelled shouldBe false
            guards.tick() shouldBe true
            guards.remaining shouldBe 4
            guards.close()
            verify(exactly = 0) { ordinary.remove() }
            mobs.forEach { guard -> verify(exactly = 1) { guard.remove() } }
        }
    }
})

private fun arena(test: MeteorArena.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val arena = MeteorArena(paper)
        arena.guards.use { arena.test() }
    }
}

/** Drive real Paper events. Only the world spawn callback and the living actors are test doubles. */
private class MeteorArena(val paper: MockBukkitTestRuntime) {
    private val world = mockk<World>()
    val base = Location(world, 0.0, 65.0, 0.0)
    val posts = listOf(4 to 0, 0 to 4, -4 to 0, 0 to -4).map { (x, z) -> base.clone().add(x.toDouble(), 0.0, z.toDouble()) }
    val playerAt = base.clone()
    val player = mockk<Player>()
    val melee = mockk<DamageSource>()
    val mobs = mutableListOf<Parched>()
    var rejectAt: Int? = null
    var claimedX: Int? = null
    val guards = MeteorGuards(base) { it.blockX != claimedX }

    init {
        every { player.uniqueId } returns UUID.randomUUID()
        every { player.isOnline } returns true
        every { player.isDead } returns false
        every { player.location } answers { playerAt.clone() }
        every { player.gameMode } returns GameMode.SURVIVAL
        every { melee.causingEntity } returns player
        every { melee.directEntity } returns player
        every { melee.damageType } returns DamageType.PLAYER_ATTACK
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { world.spawn(any(), Parched::class.java, SpawnReason.CUSTOM, false, any()) } answers {
            val mob = fighter(firstArg())
            arg<Consumer<Parched>>(4).accept(mob)
            if (mobs.size == rejectAt) {
                every { mob.isValid } returns false
                every { mob.isInWorld } returns false
            }
            mobs += mob
            mob
        }
        paper.server.pluginManager.registerEvents(guards, paper.createSimplePlugin("MeteorTest"))
    }

    fun fighter(at: Location): Parched {
        val mob = mockk<Parched>(relaxUnitFun = true)
        every { mob.uniqueId } returns UUID.randomUUID()
        every { mob.world } returns world
        every { mob.location } answers { at.clone() }
        every { mob.isInWorld } returns true
        every { mob.isValid } returns true
        every { mob.isDead } returns false
        every { mob.killer } returns player
        every { mob.target } returns null
        every { mob.equipment } returns mockk<EntityEquipment>(relaxUnitFun = true)
        val attributes = mutableMapOf<Attribute, AttributeInstance>()
        every { mob.getAttribute(any()) } answers {
            attributes.getOrPut(firstArg<Attribute>()) { mockk<AttributeInstance>(relaxUnitFun = true) }
        }
        return mob
    }

    fun arrowAt(at: Location): DamageSource {
        val arrow = mockk<Arrow>()
        every { arrow.shooter } returns player
        every { arrow.origin } returns at
        val source = mockk<DamageSource>()
        every { source.directEntity } returns arrow
        every { source.causingEntity } returns player
        return source
    }

    fun hit(from: Entity, to: Entity, source: DamageSource = melee): EntityDamageByEntityEvent =
        paper.callEvent(EntityDamageByEntityEvent(from, to, DamageCause.ENTITY_ATTACK, source, 3.0))

    fun death(mob: Parched, source: DamageSource = melee): EntityDeathEvent =
        paper.callEvent(EntityDeathEvent(mob, source, mutableListOf(ItemStack.of(Material.BONE)), 7))

    fun kill(mob: Parched) {
        val event = death(mob)
        event.drops.size shouldBe 0
        event.droppedExp shouldBe 0
        dead(mob)
    }

    fun dead(mob: Parched) {
        every { mob.health } returns 0.0
        every { mob.isDead } returns true
        every { mob.isValid } returns false
    }
}
