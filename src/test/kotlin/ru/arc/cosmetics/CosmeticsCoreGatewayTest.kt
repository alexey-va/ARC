package ru.arc.cosmetics

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import ru.arc.backwings.BackWing
import org.bukkit.GameMode
import org.bukkit.entity.Player
import java.nio.file.Files

class CosmeticsCoreGatewayTest : FreeSpec({
    "catalog reads names and icons and publishes only the known built-in definitions and item wings" {
        val root = Files.createTempDirectory("cosmetics-catalog-")
        try {
            Files.createDirectories(root.resolve("cosmetics/default_pack"))
            Files.createDirectories(root.resolve("cosmetics/ruscrafting"))
            Files.createDirectories(root.resolve("cosmetics/seasonal"))
            Files.writeString(root.resolve("config.yml"), """
                cosmetics:
                  max_equippable: {body: 3, balloon: 2}
                  worlds: [rc_*, exact]
            """.trimIndent())
            Files.writeString(root.resolve("cosmetics/default_pack/hats.yml"), """
                cosmetics:
                  chef_hat:
                    display_name: '&fКолпак повара'
                    type: HAT
                    model: {gui: 'potion:400006', normal: 'potion:400007'}
                  disabled:
                    enabled: false
                    type: UNKNOWN
            """.trimIndent())
            Files.writeString(root.resolve("cosmetics/default_pack/body.yml"), """
                cosmetics:
                  backpack: {display_name: Backpack, type: BODY_ITEM}
                  leather_backpack: {display_name: Leather Backpack, type: BODY_ITEM, enabled: false}
            """.trimIndent())
            Files.writeString(root.resolve("cosmetics/ruscrafting/wings.yml"), """
                cosmetics:
                  arc_galaxy_wings:
                    display_name: 'Галактические Крылья'
                    type: BODY_ITEM
                    model: {gui: 'galaxy_set:galaxy_wings'}
                  unknown_wings: {display_name: Other Wings, type: BODY_ITEM}
            """.trimIndent())
            Files.writeString(root.resolve("cosmetics/seasonal/hats.yml"), """
                cosmetics:
                  private_hat: {display_name: Private Hat, type: HAT}
            """.trimIndent())
            Files.writeString(root.resolve("cosmetics/default_pack/another.yml"), """
                cosmetics:
                  staff_hat: {display_name: Staff Hat, type: HAT}
            """.trimIndent())
            val catalog = CosmeticCatalog.load(root)
            val entries = catalog.entries.associateBy { it.id }
            entries.keys shouldBe setOf("chef_hat", "backpack", "arc_galaxy_wings", "unknown_wings", "private_hat", "staff_hat")
            entries.getValue("backpack").retired shouldBe true
            entries["chef_hat"] shouldBe CosmeticEntry("chef_hat", "Колпак повара", CosmeticCategory.HAT, "potion:400006", "potion:400007")
            entries["arc_galaxy_wings"]?.icon shouldBe "galaxy_set:galaxy_wings"
            entries["private_hat"]?.icon shouldBe null
            catalog.publicCollectionIds shouldBe setOf("chef_hat", "arc_galaxy_wings")
            catalog.limits[CosmeticCategory.BODY] shouldBe 3
            catalog.permitsWorld("rc_spawn") shouldBe true
            catalog.permitsWorld("exact") shouldBe true
            catalog.permitsWorld("other") shouldBe false
            Files.writeString(root.resolve("cosmetics/seasonal/duplicate.yml"), """
                cosmetics:
                  chef_hat: {display_name: Duplicate, type: HAT}
            """.trimIndent())
            shouldThrow<IllegalArgumentException> { CosmeticCatalog.load(root) }
        } finally { root.toFile().deleteRecursively() }
    }

    "only a confirmed hat change refreshes the wearer once even when swapping hats or loading a set" {
        val f = CosmeticsFixture()
        f.gateway.snapshot(f.player)
        f.gateway.change(f.player, f.parrot, true) shouldBe CosmeticChange.APPLIED
        verify(exactly = 0) { f.player.updateInventory() }
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.APPLIED
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.CHANGED
        verify(exactly = 1) { f.player.updateInventory() }
        f.gateway.applySet(f.player, setOf(f.fox.id), f.gateway.snapshot(f.player)) shouldBe CosmeticChange.APPLIED
        verify(exactly = 2) { f.player.updateInventory() }
        f.gateway.applySet(f.player, emptySet(), f.gateway.snapshot(f.player)) shouldBe CosmeticChange.APPLIED
        verify(exactly = 3) { f.player.updateInventory() }
        f.applyCommand = false
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.UNCONFIRMED
        verify(exactly = 3) { f.player.updateInventory() }
        f.applyCommand = true
        every { f.player.gameMode } returns GameMode.CREATIVE
        f.gateway.change(f.player, f.fox, true) shouldBe CosmeticChange.APPLIED
        verify(exactly = 3) { f.player.updateInventory() }
    }

    "a saved outfit whose hat is applied before a vendor error still syncs exactly once" {
        val f = CosmeticsFixture()
        f.extraChange = { error("failed after add") }
        f.gateway.applySet(f.player, setOf(f.fox.id), f.gateway.snapshot(f.player)) shouldBe CosmeticChange.UNCONFIRMED
        f.wearing shouldBe setOf(f.fox.id)
        verify(exactly = 1) { f.player.updateInventory() }
    }

    "the Creative mirror follows the provider and never guesses an unavailable or ambiguous hat" {
        val f = CosmeticsFixture()
        f.gateway.wornHatModel(f.player) shouldBe null
        f.wearing += f.otherHat.id
        f.gateway.wornHatModel(f.player) shouldBe "potion:300003"
        f.gateway.change(f.player, f.fox, true) shouldBe CosmeticChange.APPLIED
        f.gateway.wornHatModel(f.player) shouldBe "potion:400005"
        f.wearing += f.otherHat.id
        f.gateway.wornHatModel(f.player) shouldBe null
        f.wearing -= f.otherHat.id
        f.denied += "cosmeticscore.user.cosmetics.wear.${f.fox.id}"
        f.gateway.wornHatModel(f.player) shouldBe null
        f.denied.clear()
        f.world = "blocked"
        f.gateway.wornHatModel(f.player) shouldBe null
        verify(exactly = 0) { f.player.inventory }
    }

    "collection exposes locked built-ins without revealing hidden third-party cosmetics or granting wear" {
        val f = CosmeticsFixture()
        f.denied += "cosmeticscore.user.cosmetics.seeingui.${f.hat.id}"
        f.denied += "cosmeticscore.user.cosmetics.seeingui.${f.privateHat.id}"
        f.wearing += f.backpack.id

        val wardrobe = f.gateway.snapshot(f.player)
        val collection = f.gateway.collection(f.player)
        wardrobe.entries.none { it.entry == f.hat || it.entry == f.privateHat } shouldBe true
        collection.available shouldBe true
        collection.entries.first { it.entry == f.hat } shouldBe CosmeticOption(f.hat, equipped = false, owned = false)
        collection.entries.none { it.entry == f.privateHat } shouldBe true
        collection.equippedIds() shouldBe setOf(f.backpack.id)
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.CHANGED
        f.gateway.canApply(collection, setOf(f.hat.id)) shouldBe CosmeticChange.NOT_OWNED
        f.commands shouldBe emptyList()

        f.unknownBody = true
        f.wearing.clear()
        f.gateway.collection(f.player) shouldBe CosmeticsSnapshot(false)
    }

    "one permitted action uses the exact command and proves the complete post-state" {
        val f = CosmeticsFixture()
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.APPLIED
        f.commands shouldBe listOf("cosmetics Viewer add chef_hat")
        f.gateway.snapshot(f.player).equipped(CosmeticCategory.HAT).map { it.entry } shouldBe listOf(f.hat)
        f.gateway.change(f.player, f.hat, false) shouldBe CosmeticChange.APPLIED
        f.commands.last() shouldBe "cosmetics Viewer remove chef_hat"
        f.gateway.snapshot(f.player).equipped(CosmeticCategory.HAT) shouldBe emptyList()
    }

    "permission loss fresh item ownership world restriction and category limit reject before dispatch" {
        val f = CosmeticsFixture(bodyLimit = 1)
        f.denied += "cosmeticscore.user.cosmetics.wear.${f.hat.id}"
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.NOT_OWNED
        f.denied.clear()
        f.world = "blocked"
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.WORLD
        f.world = "allowed"
        f.wearing += f.parrot.id
        f.gateway.change(f.player, f.wing, true) shouldBe CosmeticChange.LIMIT
        f.hasWingItem = false
        f.gateway.change(f.player, f.wing, true) shouldBe CosmeticChange.NOT_OWNED
        f.commands shouldBe emptyList()
    }

    "the sleeping fox replaces a cowboy hat with every other category full and no inventory writes" {
        val f = CosmeticsFixture(bodyLimit = 1)
        val others = setOf(f.parrot.id, f.kite.id, f.otherBalloon.id)
        f.wearing += others + f.otherHat.id
        f.denied += "cosmeticscore.user.cosmetics.wear.${f.parrot.id}"
        val before = f.gateway.collection(f.player)
        before.hasSlot(f.fox) shouldBe true
        before.replacements(f.fox).map { it.entry } shouldBe listOf(f.otherHat)
        before.hasSlot(f.wing) shouldBe false
        f.gateway.change(f.player, f.fox, true, before) shouldBe CosmeticChange.APPLIED
        f.commands shouldBe listOf("cosmetics Viewer remove cowboy_hat", "cosmetics Viewer add snow_fox_sleeping")
        f.wearing shouldBe others + f.fox.id
        verify(exactly = 0) { f.player.inventory }
    }

    "old hat clicks cannot replace a different selection or remove a hat the player can no longer equip" {
        val f = CosmeticsFixture()
        f.wearing += f.otherHat.id
        val before = f.gateway.collection(f.player)
        f.wearing -= f.otherHat.id
        f.wearing += f.hat.id
        f.gateway.change(f.player, f.fox, true, before) shouldBe CosmeticChange.CHANGED
        f.wearing += f.otherHat.id
        f.gateway.change(f.player, f.fox, true) shouldBe CosmeticChange.LIMIT
        f.wearing -= f.hat.id
        f.denied += "cosmeticscore.user.cosmetics.wear.${f.otherHat.id}"
        f.gateway.change(f.player, f.fox, true, before) shouldBe CosmeticChange.NOT_OWNED
        f.denied.clear()
        f.denied += "cosmeticscore.user.cosmetics.wear.${f.fox.id}"
        f.gateway.change(f.player, f.fox, true, before) shouldBe CosmeticChange.NOT_OWNED
        f.wearing shouldBe setOf(f.otherHat.id)
        f.commands shouldBe emptyList()
    }

    "a refused, failed or ineffective add restores the old hat after confirming the empty slot" {
        for (failure in listOf("refused", "failed", "ignored")) {
            val f = CosmeticsFixture()
            f.wearing += setOf(f.otherHat.id, f.parrot.id)
            f.intercept = { command ->
                if (!command.endsWith("add snow_fox_sleeping")) null
                else when (failure) {
                    "refused" -> false
                    "failed" -> error("vendor rejected add")
                    else -> true
                }
            }
            f.gateway.change(f.player, f.fox, true) shouldBe CosmeticChange.UNCONFIRMED
            f.commands shouldBe listOf("cosmetics Viewer remove cowboy_hat", "cosmetics Viewer add snow_fox_sleeping",
                "cosmetics Viewer add cowboy_hat")
            f.wearing shouldBe setOf(f.otherHat.id, f.parrot.id)
            verify(exactly = 0) { f.player.updateInventory() }
        }
    }

    "a failed replacement cannot overwrite another hat or ignore the old hat's lost permission" {
        val f = CosmeticsFixture()
        f.wearing += f.otherHat.id
        f.extraChange = { f.wearing += f.hat.id }
        f.gateway.change(f.player, f.fox, true) shouldBe CosmeticChange.UNCONFIRMED
        f.commands shouldBe listOf("cosmetics Viewer remove cowboy_hat")
        f.wearing shouldBe setOf(f.hat.id)

        f.commands.clear()
        f.wearing.clear()
        f.wearing += f.otherHat.id
        f.extraChange = {
            f.denied += "cosmeticscore.user.cosmetics.wear.${f.otherHat.id}"
            f.denied += "cosmeticscore.user.cosmetics.wear.${f.fox.id}"
        }
        f.gateway.change(f.player, f.fox, true) shouldBe CosmeticChange.NOT_OWNED
        f.commands shouldBe listOf("cosmetics Viewer remove cowboy_hat")
        f.wearing shouldBe emptySet()
        verify(exactly = 2) { f.player.updateInventory() }
    }

    "an uncertain command is reconciled before recovery without replay or removal of the new hat" {
        val f = CosmeticsFixture()
        f.wearing += f.otherHat.id
        f.extraChange = { if (f.fox.id in f.wearing) error("failed after add") }
        f.gateway.change(f.player, f.fox, true) shouldBe CosmeticChange.UNCONFIRMED
        f.commands shouldBe listOf("cosmetics Viewer remove cowboy_hat", "cosmetics Viewer add snow_fox_sleeping")
        f.wearing shouldBe setOf(f.fox.id)
        verify(exactly = 1) { f.player.updateInventory() }
    }

    "retired decorative backpacks can be removed but never equipped by a card or a saved outfit" {
        val f = CosmeticsFixture()
        for (bag in listOf(f.backpack, f.leather)) {
            f.gateway.collection(f.player).entries.none { it.entry == bag } shouldBe true
            f.gateway.snapshot(f.player).entries.none { it.entry == bag } shouldBe true
            f.gateway.change(f.player, bag, true) shouldBe CosmeticChange.NOT_OWNED
            val before = f.gateway.collection(f.player)
            val oldLook = requireNotNull(WardrobeLook.decode("1|${bag.id}|||", before))
            f.gateway.applySet(f.player, oldLook.target(before), before) shouldBe CosmeticChange.NOT_OWNED
            f.wearing += bag.id
            f.denied += "cosmeticscore.user.cosmetics.seeingui.${bag.id}"
            f.denied += "cosmeticscore.user.cosmetics.wear.${bag.id}"
            val worn = f.gateway.collection(f.player)
            worn.equipped(CosmeticCategory.BODY) shouldBe listOf(CosmeticOption(bag, true, false))
            f.gateway.change(f.player, bag, false, worn) shouldBe CosmeticChange.APPLIED
            f.wearing shouldBe emptySet()
        }
        f.commands shouldBe listOf("cosmetics Viewer remove backpack", "cosmetics Viewer remove leather_backpack")
        f.wearing += setOf(f.backpack.id, f.leather.id)
        f.gateway.applySet(f.player, emptySet(), f.gateway.snapshot(f.player)) shouldBe CosmeticChange.APPLIED
        f.wearing shouldBe emptySet()
        verify(exactly = 0) { f.player.inventory }
    }

    "an unresolved legacy ID does not disable hats, but an unknown active category is never accepted as empty" {
        val f = CosmeticsFixture()
        f.unresolvedIds += setOf(f.backpack.id, f.leather.id)
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.APPLIED
        f.unknownBody = true
        f.gateway.collection(f.player) shouldBe CosmeticsSnapshot(false)
        f.unknownBody = false
        f.unresolvedIds += f.parrot.id
        f.gateway.snapshot(f.player) shouldBe CosmeticsSnapshot(false)
        f.commands shouldBe listOf("cosmetics Viewer add chef_hat")
    }

    "an already equipped item can be removed after permission loss or leaving permitted worlds" {
        val f = CosmeticsFixture()
        f.wearing += f.hat.id
        f.denied += "cosmeticscore.user.cosmetics.wear.${f.hat.id}"
        f.denied += "cosmeticscore.user.cosmetics.seeingui.${f.hat.id}"
        f.world = "blocked"
        f.gateway.change(f.player, f.hat, false) shouldBe CosmeticChange.APPLIED
        f.wearing shouldBe emptySet()
    }

    "unresolved PAPI unknown active cosmetics and absent menu permission fail closed" {
        val f = CosmeticsFixture()
        f.unresolved = true
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.UNAVAILABLE
        f.unresolved = false
        f.unknownBody = true
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.UNAVAILABLE
        f.unknownBody = false
        f.denied += CosmeticsCoreGateway.MENU_PERMISSION
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.UNAVAILABLE
        f.commands shouldBe emptyList()
    }

    "changed target state never turns an old equip click into removal" {
        val f = CosmeticsFixture()
        f.wearing += f.hat.id
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.CHANGED
        f.commands shouldBe emptyList()
        f.wearing shouldBe setOf(f.hat.id)
    }

    "successful dispatch without state change is not reported as applied" {
        val f = CosmeticsFixture()
        f.applyCommand = false
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.UNCONFIRMED
        f.commands.size shouldBe 1
        f.gateway.snapshot(f.player).equipped(CosmeticCategory.HAT) shouldBe emptyList()
    }

    "unrelated provider changes are visible and never hidden by a false success claim" {
        val f = CosmeticsFixture()
        f.extraChange = { f.wearing += f.wing.id }
        f.gateway.change(f.player, f.hat, true) shouldBe CosmeticChange.UNCONFIRMED
        f.wearing shouldBe setOf(f.hat.id, f.wing.id)
        verify(exactly = 1) { f.player.updateInventory() }
    }

    "switching item-backed wings frees their slot and preserves the unrelated backpack and inventory" {
        val f = CosmeticsFixture(bodyLimit = 2)
        f.wearing += setOf(f.dread.id, f.backpack.id)
        f.gateway.change(f.player, f.wing, true) shouldBe CosmeticChange.APPLIED
        f.wearing shouldBe setOf(f.wing.id, f.backpack.id)
        f.commands shouldBe listOf("cosmetics Viewer remove ${f.dread.id}", "cosmetics Viewer add ${f.wing.id}")
        // The mutation layer receives only a read-only entitlement predicate, never transfers an item.
        verify(exactly = 0) { f.player.inventory }
    }

    "an unconfirmed old-wing removal stops replacement before equipping another wing" {
        val f = CosmeticsFixture()
        f.wearing += setOf(f.dread.id, f.backpack.id)
        f.applyCommand = false
        f.gateway.change(f.player, f.wing, true) shouldBe CosmeticChange.UNCONFIRMED
        f.commands shouldBe listOf("cosmetics Viewer remove ${f.dread.id}")
        f.wearing shouldBe setOf(f.dread.id, f.backpack.id)
    }

    "saved selection preflight checks ownership world slots and mutually exclusive wings without commands" {
        val f = CosmeticsFixture()
        val before = f.gateway.snapshot(f.player)
        f.gateway.canApply(before, setOf(f.hat.id, f.wing.id, f.parrot.id)) shouldBe CosmeticChange.APPLIED
        f.gateway.canApply(before, setOf(f.hat.id, f.otherHat.id)) shouldBe CosmeticChange.LIMIT
        f.gateway.canApply(before, setOf(f.wing.id, f.dread.id)) shouldBe CosmeticChange.LIMIT
        f.gateway.canApply(before, setOf("retired_hat")) shouldBe CosmeticChange.NOT_OWNED
        f.gateway.canApply(before.copy(worldAllowed = false), setOf(f.hat.id)) shouldBe CosmeticChange.WORLD
        f.gateway.canApply(CosmeticsSnapshot(false), emptySet()) shouldBe CosmeticChange.UNAVAILABLE
        f.commands shouldBe emptyList()
    }

    "applying a saved selection removes only extra items before adding and confirms the complete target" {
        val f = CosmeticsFixture(bodyLimit = 2)
        f.wearing += setOf(f.otherHat.id, f.dread.id, f.backpack.id)
        f.denied += "cosmeticscore.user.cosmetics.seeingui.${f.privateHat.id}"
        val target = setOf(f.hat.id, f.wing.id, f.backpack.id)
        val expected = f.gateway.collection(f.player)

        f.gateway.applySet(f.player, target, expected) shouldBe CosmeticChange.APPLIED
        f.wearing shouldBe target
        f.commands shouldBe listOf(
            "cosmetics Viewer remove ${f.otherHat.id}",
            "cosmetics Viewer add ${f.hat.id}",
            "cosmetics Viewer remove ${f.dread.id}",
            "cosmetics Viewer add ${f.wing.id}",
        )
        f.gateway.applySet(f.player, target, f.gateway.snapshot(f.player)) shouldBe CosmeticChange.APPLIED
        f.commands.size shouldBe 4
        verify(exactly = 0) { f.player.inventory }
    }

    "saved selection rejects stale equipment and newly lost item entitlement before making changes" {
        val f = CosmeticsFixture()
        f.wearing += f.otherHat.id
        val before = f.gateway.snapshot(f.player)
        val target = setOf(f.hat.id, f.wing.id)
        f.wearing += f.backpack.id
        f.gateway.applySet(f.player, target, before) shouldBe CosmeticChange.CHANGED
        f.wearing -= f.backpack.id
        f.hasWingItem = false
        f.gateway.applySet(f.player, target, before) shouldBe CosmeticChange.NOT_OWNED
        f.wearing shouldBe setOf(f.otherHat.id)
        f.commands shouldBe emptyList()
    }

    "bulk removal refuses a cosmetic that cannot be put back on while manual removal remains possible" {
        val f = CosmeticsFixture()
        f.wearing += f.otherHat.id
        val before = f.gateway.snapshot(f.player)
        f.denied += "cosmeticscore.user.cosmetics.seeingui.${f.otherHat.id}"
        f.gateway.applySet(f.player, emptySet(), before) shouldBe CosmeticChange.NOT_OWNED
        f.commands shouldBe emptyList()
        f.gateway.change(f.player, f.otherHat, false) shouldBe CosmeticChange.APPLIED
        f.wearing shouldBe emptySet()
    }

    "saved selection stops after observing unrelated equipment or lost rights between provider commands" {
        val f = CosmeticsFixture()
        f.wearing += f.otherHat.id
        val before = f.gateway.snapshot(f.player)
        f.extraChange = { f.wearing += f.backpack.id }
        f.gateway.applySet(f.player, setOf(f.hat.id), before) shouldBe CosmeticChange.UNCONFIRMED
        f.commands shouldBe listOf("cosmetics Viewer remove ${f.otherHat.id}")
        f.wearing shouldBe setOf(f.backpack.id)

        f.commands.clear()
        f.wearing.clear()
        f.wearing += f.otherHat.id
        f.extraChange = { f.denied += "cosmeticscore.user.cosmetics.wear.${f.hat.id}" }
        f.gateway.applySet(f.player, setOf(f.hat.id), before) shouldBe CosmeticChange.UNCONFIRMED
        f.commands shouldBe listOf("cosmetics Viewer remove ${f.otherHat.id}", "cosmetics Viewer add ${f.otherHat.id}")
        f.wearing shouldBe setOf(f.otherHat.id)
    }

    "a refused fox in a saved look restores the cowboy hat before changing other categories" {
        val f = CosmeticsFixture()
        f.wearing += setOf(f.otherHat.id, f.parrot.id)
        f.intercept = { if (it.endsWith("add snow_fox_sleeping")) false else null }
        f.gateway.applySet(f.player, setOf(f.fox.id), f.gateway.snapshot(f.player)) shouldBe CosmeticChange.UNCONFIRMED
        f.wearing shouldBe setOf(f.otherHat.id, f.parrot.id)
        f.commands shouldBe listOf("cosmetics Viewer remove cowboy_hat", "cosmetics Viewer add snow_fox_sleeping",
            "cosmetics Viewer add cowboy_hat")
    }
})

private class CosmeticsFixture(bodyLimit: Int = 3) {
    val hat = CosmeticEntry("chef_hat", "Колпак повара", CosmeticCategory.HAT)
    val otherHat = CosmeticEntry("cowboy_hat", "Ковбойская шляпа", CosmeticCategory.HAT, wornModel = "potion:300003")
    val wing = CosmeticEntry(BackWing.GALAXY.cosmeticId, "Галактические Крылья", CosmeticCategory.BODY)
    val dread = CosmeticEntry(BackWing.DREADKNIGHT.cosmeticId, "Крылья Рыцаря Ужаса", CosmeticCategory.BODY)
    val backpack = CosmeticEntry("backpack", "Рюкзак", CosmeticCategory.BODY)
    val leather = CosmeticEntry("leather_backpack", "Кожаный рюкзак", CosmeticCategory.BODY)
    val fox = CosmeticEntry("snow_fox_sleeping", "Спящий песец", CosmeticCategory.HAT, wornModel = "potion:400005")
    val parrot = CosmeticEntry("red_parrot", "Красный попугай", CosmeticCategory.BODY)
    val kite = CosmeticEntry("star_kite", "Воздушный змей", CosmeticCategory.BALLOON)
    val otherBalloon = CosmeticEntry("locomotive", "Паровоз", CosmeticCategory.BALLOON)
    val privateHat = CosmeticEntry("private_hat", "Особая шляпа", CosmeticCategory.HAT)
    val entries = listOf(hat, otherHat, wing, dread, backpack, privateHat, leather, fox, parrot, kite, otherBalloon)
    val wearing = mutableSetOf<String>()
    val denied = mutableSetOf<String>()
    val commands = mutableListOf<String>()
    var world = "allowed"
    var hasWingItem = true
    var unresolved = false
    val unresolvedIds = mutableSetOf<String>()
    var unknownBody = false
    var applyCommand = true
    var intercept: (String) -> Boolean? = { null }
    var extraChange: () -> Unit = {}
    val player = mockk<Player> {
        every { name } returns "Viewer"
        every { isOnline } returns true
        every { gameMode } returns GameMode.SURVIVAL
        every { updateInventory() } returns Unit
        every { isDead } returns false
        every { hasPermission(any<String>()) } answers { firstArg<String>() !in denied }
        every { this@mockk.world.name } answers { this@CosmeticsFixture.world }
    }
    val gateway = CosmeticsCoreGateway(
        CosmeticCatalog(
            entries,
            mapOf(CosmeticCategory.HAT to 1, CosmeticCategory.BODY to bodyLimit, CosmeticCategory.BALLOON to 2),
            listOf("allowed"),
            setOf(hat.id, otherHat.id, wing.id, dread.id, backpack.id),
        ),
        { true },
        { _, token ->
            if (unresolved || token.removePrefix("%cosmetics_has_equipped_").removeSuffix("%") in unresolvedIds) token else {
                val category = CosmeticCategory.entries.firstOrNull { token == "%cosmetics_has_equipped_category_${it.key}%" }
                if (category == null) wearing.contains(token.removePrefix("%cosmetics_has_equipped_").removeSuffix("%")).toString()
                else (entries.any { it.category == category && it.id in wearing } || category == CosmeticCategory.BODY && unknownBody).toString()
            }
        },
        { command ->
            commands += command
            intercept(command) ?: run {
                if (applyCommand) {
                    val parts = command.split(' ')
                    if (parts[2] == "add") wearing += parts[3] else wearing -= parts[3]
                }
                extraChange()
                true
            }
        },
        { _, _ -> hasWingItem },
    )
}
