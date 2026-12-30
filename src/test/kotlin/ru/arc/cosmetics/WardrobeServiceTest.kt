package ru.arc.cosmetics

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import org.bukkit.entity.Player
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackPosition
import ru.arc.backpacks.BackpacksModule
import ru.arc.backpacks.BackpacksRuntime
import ru.arc.backpacks.WardrobeBackpack
import ru.arc.backwings.BackWing
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.hooks.HookRegistry
import ru.arc.hooks.luckperms.LuckPermsHook
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID
import java.util.concurrent.CompletableFuture

class WardrobeServiceTest : StringSpec({
    "save and restore the whole selection through its canonical recipe and native ARC particles" {
        wardrobeFixture {
            equipped.addAll(setOf(hat.id, wing.id, balloon.id))
            setActive("arc_angel")
            backpack = backpack.copy(design = BackpackDesign.PORTAL, position = BackpackPosition.TRAIL)
            val savedSelection = snapshot()
            savedSelection.canSave shouldBe true
            val save = service.save(player, savedSelection, 1)
            save.isDone shouldBe false
            complete(save) shouldBe "Образ сохранён."
            metadata shouldBe mapOf(WardrobeLook.key(1) to COMPLETE_LOOK, WardrobeParticlesGateway.EFFECT to "arc_angel")
            snapshot().slots shouldBe listOf(null, savedSelection.wornLook(), null)

            equipped.clear()
            equipped.add(otherHat.id)
            setActive("arc_frost")
            backpack = backpack.copy(design = BackpackDesign.HIKER, position = BackpackPosition.BACK)
            mutations.clear()
            val current = snapshot()
            val look = requireNotNull(current.slots[1])
            val apply = service.apply(player, current, look)
            apply.isDone shouldBe false
            mutations shouldBe listOf("meta:arc-wardrobe-effect=arc_angel")
            complete(apply) shouldBe "Образ «${look.name}» надет."

            val after = snapshot()
            after.wornLook() shouldBe savedSelection.wornLook()
            after.backpack shouldBe savedSelection.backpack
            mutations.takeLast(2) shouldBe listOf("design:portal", "position:trail")
            metadata shouldBe mapOf(WardrobeLook.key(1) to COMPLETE_LOOK, WardrobeParticlesGateway.EFFECT to "arc_angel")
        }
    }

    "a theme applies its available effect without changing unrelated cosmetics or adding a backpack" {
        wardrobeFixture {
            equipped.add(balloon.id)
            backpack = WardrobeBackpack(available = true)
            val current = snapshot()
            val theme = current.themes.single { it.particle == "arc_frost" }
            complete(service.apply(player, current, theme)) shouldBe "Образ «${theme.name}» надет."
            val after = snapshot()
            after.particles.outfitPreset() shouldBe "arc_frost"
            after.cosmetics.equippedIds() shouldBe setOf(balloon.id)
            after.backpack.design shouldBe null
            mutations shouldBe listOf("meta:arc-wardrobe-effect=arc_frost")
        }
    }

    "without CosmeticsCore a theme applies its effect and worn pack while personal slots stay intact" {
        wardrobeFixture {
            cosmeticsEnabled = false
            metadata[WardrobeLook.key(0)] = COMPLETE_LOOK
            val current = snapshot()
            current.canSave shouldBe false
            val theme = current.themes.single { it.particle == "arc_wayfarer" }
            theme.cosmetics shouldBe emptySet()
            complete(service.apply(player, current, theme)) shouldBe "Образ «${theme.name}» надет."
            mutations shouldBe listOf("meta:arc-wardrobe-effect=arc_wayfarer", "design:portal", "position:trail")
            metadata[WardrobeLook.key(0)] shouldBe COMPLETE_LOOK
        }
    }

    "a retired-only outfit stays replaceable and cannot clear unrelated clothes or particles" {
        wardrobeFixture {
            equipped.add(hat.id)
            setActive("arc_frost")
            val key = WardrobeLook.key(0)
            for (ids in listOf("backpack", "leather_backpack", "backpack,leather_backpack")) {
                metadata[key] = "1|$ids|||"
                val current = snapshot()
                val old = requireNotNull(current.slots[0])
                complete(service.apply(player, current, old)) shouldContain "старые украшения"
                snapshot().wornLook() shouldBe current.wornLook()
                metadata[key] shouldBe "1|$ids|||"
                mutations shouldBe emptyList()
            }
            val current = snapshot()
            complete(service.save(player, current, 0)) shouldBe "Образ сохранён."
            metadata[key] shouldBe current.wornLook().encode()
        }
    }

    "an empty saved selection resets particles and unequips cosmetics without touching the backpack" {
        wardrobeFixture {
            equipped.add(hat.id)
            setActive("arc_frost")
            metadata[WardrobeLook.key(0)] = "1||||"
            val current = snapshot()
            val look = requireNotNull(current.slots[0])
            complete(service.apply(player, current, look)) shouldBe "Образ «${look.name}» надет."
            val after = snapshot()
            after.particles.activeCount shouldBe 0
            after.cosmetics.equippedIds() shouldBe emptySet()
            after.backpack shouldBe current.backpack
            mutations shouldBe listOf("meta:arc-wardrobe-effect=off", "cosmetics Wearer remove ${hat.id}")
        }
    }

    "applying a look pins a matching local fallback and an empty fallback across servers only once" {
        for (effect in listOf("arc_frost", null)) {
            wardrobeFixture(legacyEffect = effect) {
                metadata[WardrobeLook.key(0)] = "1||${effect.orEmpty()}||"
                val current = snapshot()
                val look = requireNotNull(current.slots[0])
                current.particles.outfitPreset() shouldBe effect
                mutations shouldBe emptyList()
                repeat(2) {
                    complete(service.apply(player, snapshot(), look)) shouldBe "Образ «${look.name}» надет."
                }
                mutations shouldBe listOf("meta:arc-wardrobe-effect=${effect ?: "off"}")
                val elsewhere = LegacyWardrobeParticles(selected = mapOf(player.uniqueId to "arc_meadow"))
                WardrobeParticlesGateway(elsewhere).use { other ->
                    other.snapshot(player).outfitPreset() shouldBe effect
                }
            }
        }
    }

    "applying an empty look preserves unknown and revoked effects hidden by the current permissions" {
        wardrobeFixture(legacyEffect = "arc_angel") {
            allowAngel(false)
            metadata[WardrobeLook.key(0)] = "1||||"
            for (stored in listOf(null, "unrecognised", "arc_angel", "off")) {
                if (stored != null) setActive(stored)
                val current = snapshot()
                current.particles.activeCount shouldBe 0
                val look = requireNotNull(current.slots[0])
                complete(service.apply(player, current, look)) shouldBe "Образ «${look.name}» надет."
                metadata[WardrobeParticlesGateway.EFFECT] shouldBe stored
                mutations shouldBe emptyList()
            }
        }
    }

    "a stale selection or overwritten slot is rejected without changing any provider" {
        wardrobeFixture {
            val key = WardrobeLook.key(0)
            metadata[key] = COMPLETE_LOOK
            val captured = snapshot()
            val look = requireNotNull(captured.slots[0])
            backpack = backpack.copy(identity = UUID.randomUUID())
            complete(service.apply(player, captured, look)) shouldBe CHANGED

            backpack = captured.backpack
            metadata[key] = "1||||"
            complete(service.apply(player, captured, look)) shouldBe CHANGED
            complete(service.save(player, captured, 0)) shouldBe CHANGED
            complete(service.delete(player, captured, 0)) shouldBe CHANGED
            mutations shouldBe emptyList()
            metadata shouldBe mapOf(key to "1||||")

            complete(service.delete(player, snapshot(), 0)) shouldBe "Образ удалён."
            snapshot().slots shouldBe List(WardrobeLook.SLOT_COUNT) { null }
            metadata shouldBe emptyMap()
        }
    }

    "lost cosmetic permission, missing wing item and lost effect access block the whole outfit before writes" {
        wardrobeFixture {
            metadata[WardrobeLook.key(0)] = COMPLETE_LOOK
            val captured = snapshot()
            val look = requireNotNull(captured.slots[0])

            allowWear(hat, false)
            complete(service.apply(player, captured, look)) shouldContain hat.name
            allowWear(hat, true)
            hasWingItem = false
            complete(service.apply(player, captured, look)) shouldContain "основной инвентарь"
            hasWingItem = true
            allowAngel(false)
            complete(service.apply(player, captured, look)) shouldContain "доступ к эффекту"
            mutations shouldBe emptyList()
        }
    }

    "replacing a saved look during particle confirmation stops subsequent outfit writes" {
        wardrobeFixture {
            val key = WardrobeLook.key(0)
            metadata[key] = COMPLETE_LOOK
            val current = snapshot()
            val pending = service.apply(player, current, requireNotNull(current.slots[0]))
            pending.isDone shouldBe false
            metadata[key] = "1||||"
            complete(pending) shouldBe UNCERTAIN
            mutations shouldBe listOf("meta:arc-wardrobe-effect=arc_angel")
            snapshot().cosmetics.equippedIds() shouldBe emptySet()
        }
    }

    "changing the backpack during particle confirmation stops subsequent outfit writes" {
        wardrobeFixture {
            metadata[WardrobeLook.key(0)] = COMPLETE_LOOK
            val current = snapshot()
            val look = requireNotNull(current.slots[0])
            val pending = service.apply(player, current, look)
            pending.isDone shouldBe false
            complete(service.apply(player, current, look)) shouldBe "Дождитесь предыдущего изменения."
            backpack = backpack.copy(identity = UUID.randomUUID())
            complete(pending) shouldBe UNCERTAIN
            mutations shouldBe listOf("meta:arc-wardrobe-effect=arc_angel")
            snapshot().cosmetics.equippedIds() shouldBe emptySet()
        }
    }

    "both backpack entry points share one preference and stale clicks cannot revert the second switch" {
        wardrobeFixture {
            val current = snapshot()
            val defaults = current.preferences
            defaults.hideOwnBackpack shouldBe true
            val show = defaults.copy(hideOwnBackpack = false)
            val requested = WardrobeVisibility.change(player, defaults, show)
            WardrobeVisibility.change(player, defaults, defaults.copy(hideOtherBackpacks = true)).join() shouldBe false
            scheduler.tick()
            requested.join() shouldBe true
            metadata[WardrobePreferences.KEY] shouldBe "shown"
            snapshot().preferences shouldBe show
            WardrobeVisibility.hideOwn(player) shouldBe false
            complete(service.preferences(player, current, defaults)) shouldBe CHANGED
            complete(service.preferences(player, snapshot(), show.copy(hideOtherBackpacks = true))) shouldBe "Видимость изменена."
            WardrobeVisibility.preferences(player) shouldBe WardrobePreferences(false, true)
        }
    }

    "metadata success must be confirmed and a confirmed visibility write invalidates the display cache" {
        wardrobeFixture {
            val current = snapshot()
            keepMetadata = false
            complete(service.save(player, current, 0)) shouldBe UNCERTAIN
            snapshot().slots[0] shouldBe null
            keepMetadata = true

            WardrobeVisibility.hideOwn(player) shouldBe true
            WardrobeVisibility.hideOthers(player) shouldBe false
            val preferences = WardrobePreferences(hideOwnBackpack = true, hideOtherBackpacks = true)
            complete(service.preferences(player, current, preferences)) shouldBe "Видимость изменена."
            snapshot().preferences shouldBe preferences
            WardrobeVisibility.hideOwn(player) shouldBe true
            WardrobeVisibility.hideOthers(player) shouldBe true
            complete(service.preferences(player, current, WardrobePreferences())) shouldBe CHANGED
            metadata[WardrobePreferences.KEY] shouldBe "both"
        }
    }
})

private const val COMPLETE_LOOK = "1|arc_galaxy_wings,chef_hat,star_kite|arc_angel|portal|trail"
private const val CHANGED = "Состояние изменилось. Обновите гардероб и повторите выбор."
private const val UNCERTAIN = "Не всё удалось подтвердить. Проверьте, что сейчас надето."

private fun wardrobeFixture(legacyEffect: String? = null, block: WardrobeFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        paper.addSimpleWorld("wardrobe_test")
        val scheduler = TestTaskScheduler()
        Tasks.withScheduler(scheduler) {
            val fixture = WardrobeFixture(paper, scheduler, legacyEffect)
            val previousHook = HookRegistry.luckPermsHook
            try {
                HookRegistry.luckPermsHook = fixture.hook
                mockkObject(BackpacksModule) {
                    every { BackpacksModule.wardrobeRuntime } returns fixture.backpackRuntime
                    fixture.particles.use { fixture.service.use { fixture.block() } }
                }
            } finally {
                WardrobeVisibility.invalidate(fixture.player)
                HookRegistry.luckPermsHook = previousHook
            }
        }
    }
}

private class WardrobeFixture(paper: MockBukkitTestRuntime, val scheduler: TestTaskScheduler, legacyEffect: String?) {
    val player = paper.addPlayer("Wearer")
    val hat = CosmeticEntry("chef_hat", "Колпак повара", CosmeticCategory.HAT)
    val otherHat = CosmeticEntry("witch_hat", "Шляпа ведьмы", CosmeticCategory.HAT)
    val wing = CosmeticEntry(BackWing.GALAXY.cosmeticId, "Галактические крылья", CosmeticCategory.BODY)
    val balloon = CosmeticEntry("star_kite", "Звезда", CosmeticCategory.BALLOON)
    private val catalog = listOf(hat, otherHat, wing, balloon)
    private val permissions = player.addAttachment(paper.createSimplePlugin("WardrobeFixture"))
    val equipped = linkedSetOf<String>()
    val mutations = mutableListOf<String>()
    val metadata = mutableMapOf<String, String>()
    var keepMetadata = true
    var hasWingItem = true
    fun allowAngel(allowed: Boolean) = permissions.setPermission("arc.cosmetics.particles.arc_angel", allowed)
    var backpack = WardrobeBackpack(true, BackpackDesign.HIKER, BackpackPosition.BACK,
        listOf(BackpackDesign.HIKER, BackpackDesign.PORTAL), size = 27, identity = UUID.randomUUID())

    init {
        permissions.setPermission(CosmeticsCoreGateway.MENU_PERMISSION, true)
        permissions.setPermission("arc.wardrobe.starter", true)
        allowAngel(true)
        for (entry in catalog) {
            permissions.setPermission("cosmeticscore.user.cosmetics.seeingui.${entry.id}", true)
            allowWear(entry, true)
        }
    }

    fun allowWear(entry: CosmeticEntry, allowed: Boolean) {
        permissions.setPermission("cosmeticscore.user.cosmetics.wear.${entry.id}", allowed)
    }

    val hook = mockk<LuckPermsHook> {
        every { cachedMetaLookup(player.uniqueId) } returns metadata::get
        every { getCachedMeta(player.uniqueId, any()) } answers { metadata[secondArg<String>()] }
        every { setMeta(player.uniqueId, any(), any()) } answers {
            val key = secondArg<String>()
            val value = thirdArg<String?>()
            mutations += "meta:$key=$value"
            if (keepMetadata) {
                if (value == null) metadata.remove(key) else metadata[key] = value
            }
            CompletableFuture.completedFuture(null)
        }
    }

    val backpackRuntime = mockk<BackpacksRuntime> {
        every { wardrobeSnapshot(player) } answers { backpack }
        every { changeWardrobeDesign(player, any(), any()) } answers {
            secondArg<WardrobeBackpack>() shouldBe backpack
            val design = thirdArg<BackpackDesign>()
            mutations += "design:${design.id}"
            backpack = backpack.copy(design = design)
            true
        }
        every { changeWardrobePosition(player, any(), any()) } answers {
            secondArg<WardrobeBackpack>() shouldBe backpack
            val position = thirdArg<BackpackPosition>()
            mutations += "position:${position.id}"
            backpack = backpack.copy(position = position)
            CompletableFuture.completedFuture(true)
        }
    }

    var cosmeticsEnabled = true
    private val cosmetics = CosmeticsCoreGateway(
        CosmeticCatalog(catalog, CosmeticCategory.entries.associateWith { 1 }, listOf(player.world.name),
            catalog.mapTo(mutableSetOf()) { it.id }),
        { cosmeticsEnabled },
        { _, token ->
            val id = token.removePrefix("%cosmetics_has_equipped_").removeSuffix("%")
            val category = CosmeticCategory.entries.firstOrNull { id == "category_${it.key}" }
            (if (category == null) id in equipped else catalog.any { it.category == category && it.id in equipped }).toString()
        },
        { command ->
            mutations += command
            val (_, _, action, id) = command.split(' ')
            if (action == "add") equipped.add(id) else equipped.remove(id)
        },
        { _, _ -> hasWingItem },
    )

    fun setActive(id: String) {
        metadata[WardrobeParticlesGateway.EFFECT] = id
    }

    val particles = WardrobeParticlesGateway(LegacyWardrobeParticles(
        selected = legacyEffect?.let { mapOf(player.uniqueId to it) }.orEmpty(),
    ))

    val service = WardrobeService(cosmetics, particles)

    fun snapshot() = service.snapshot(player)

    fun complete(result: CompletableFuture<String>): String {
        repeat(5) {
            if (result.isDone) return result.join()
            scheduler.tick()
        }
        error("Wardrobe action did not complete after five scheduler ticks")
    }
}
