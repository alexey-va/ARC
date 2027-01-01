package ru.arc.commands.arc

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Test
import ru.arc.backpacks.BackpackCharm
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackItems
import ru.arc.backpacks.BackpackKind
import ru.arc.backpacks.BackpackModuleType
import ru.arc.backpacks.BackpackTier
import ru.arc.backpacks.BackpacksModule
import ru.arc.commands.arc.subcommands.BackpackSubCommand.GIVE_PERMISSION
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackRootTest {
    @Test
    fun `base grant stays narrow and admin alone cannot issue items`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("PackGrants")
            val starter = paper.addPlayer("Starter")
            val admin = paper.addPlayer("Admin")
            val items = BackpackItems { ItemStack(Material.PAPER) }
            starter.addAttachment(plugin, GIVE_PERMISSION, true)
            starter.addAttachment(plugin, "arc.admin", false)
            admin.addAttachment(plugin, "arc.admin", true)
            admin.addAttachment(plugin, GIVE_PERMISSION, false)
            mockkObject(BackpacksModule, CommandConfig) {
                every { BackpacksModule.isAvailable() } returns true
                every { BackpacksModule.activeItems } returns items
                every { CommandConfig.noPermission() } returns Component.text("Denied")
                BackpackRoot.complete(starter, arrayOf("")) shouldBe listOf("give")
                BackpackRoot.complete(starter, arrayOf("give", "")) shouldBe emptyList()
                BackpackRoot.complete(admin, arrayOf("")) shouldBe emptyList()
                BackpackRoot.execute(admin, arrayOf("give"))
                BackpackRoot.execute(starter, arrayOf("give", "mimic", "6"))
                BackpackRoot.execute(starter, arrayOf("module", "builder"))
                BackpackRoot.execute(starter, arrayOf("charm", "step"))
                verify(exactly = 0) { BackpacksModule.activeItems }
                BackpackRoot.execute(starter, arrayOf("give"))
                items.kind(starter.inventory.getItem(0)) shouldBe BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
                starter.inventory.firstEmpty() shouldBe 1
                admin.inventory.firstEmpty() shouldBe 0
            }
        }
    }

    @Test
    fun `an admin can issue working bags charms and modules in both game modes`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("PackGrants")
            val player = paper.addPlayer("Admin")
            player.addAttachment(plugin, GIVE_PERMISSION, true)
            player.addAttachment(plugin, "arc.admin", true)
            val items = BackpackItems { ItemStack(Material.PAPER) }
            mockkObject(BackpacksModule) {
                every { BackpacksModule.isAvailable() } returns true
                every { BackpacksModule.activeItems } returns items
                BackpackRoot.complete(player, arrayOf("give", "")) shouldBe BackpackDesign.entries.map { it.id }
                BackpackRoot.complete(player, arrayOf("give", "MiMiC", "")) shouldBe (1..6).map { it.toString() }
                BackpackRoot.complete(player, arrayOf("give", "mimic", "6", "")) shouldBe emptyList()
                BackpackRoot.complete(player, arrayOf("charm", "")) shouldBe BackpackCharm.entries.map { it.name.lowercase() }
                BackpackRoot.complete(player, arrayOf("module", "")) shouldBe BackpackModuleType.entries.map { it.name.lowercase() }
                for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                    player.gameMode = mode
                    val inventory = player.inventory
                    inventory.clear()
                    inventory.setItem(0, ItemStack(Material.APPLE, 7))
                    BackpackRoot.execute(player, arrayOf("GiVe", "MIMIC", "6"))
                    val bag = checkNotNull(inventory.getItem(1))
                    val kind = checkNotNull(items.kind(bag))
                    kind shouldBe BackpackKind(BackpackDesign.MIMIC, BackpackTier.SIX)
                    items.contents(bag, kind).toList() shouldBe List(108) { null }
                    BackpackRoot.execute(player, arrayOf("charm", "step"))
                    BackpackRoot.execute(player, arrayOf("module", "unloader"))
                    BackpackCharm.of(inventory.getItem(2)) shouldBe BackpackCharm.STEP
                    BackpackModuleType.of(inventory.getItem(3)) shouldBe BackpackModuleType.UNLOADER
                    inventory.getItem(0) shouldBe ItemStack(Material.APPLE, 7)
                    inventory.firstEmpty() shouldBe 4
                }
            }
        }
    }

    @Test
    fun `only console targets a named player and failed grants leave inventory untouched`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("PackGrants")
            val player = paper.addPlayer("Alex")
            val mimic = paper.addPlayer("Mimic")
            val console = paper.server.consoleSender
            player.addAttachment(plugin, GIVE_PERMISSION, true)
            player.addAttachment(plugin, "arc.admin", true)
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val inventory = player.inventory
            mockkObject(BackpacksModule) {
                every { BackpacksModule.isAvailable() } returns true
                every { BackpacksModule.activeItems } returns items
                BackpackRoot.complete(console, arrayOf("give", "hiker", "3", "")).toSet() shouldBe setOf("Alex", "Mimic")
                BackpackRoot.complete(console, arrayOf("give", "mimic", "")) shouldBe (1..6).map { it.toString() }
                BackpackRoot.execute(console, arrayOf("give", "mimic"))
                BackpackRoot.execute(console, arrayOf("give", "hiker", "Mimic"))
                mimic.inventory.firstEmpty() shouldBe 0
                BackpackRoot.execute(console, arrayOf("give"))
                BackpackRoot.execute(console, arrayOf("give", "hiker", "3", "Ale"))
                BackpackRoot.execute(player, arrayOf("give", "hiker", "3", "Alex"))
                BackpackRoot.execute(player, arrayOf("give", "hiker", "7"))
                BackpackRoot.execute(player, arrayOf("give", "missing"))
                BackpackRoot.execute(player, arrayOf("charm", "step", "Alex"))
                BackpackRoot.execute(player, arrayOf("module", "missing"))
                every { BackpacksModule.activeItems } returns BackpackItems { null }
                BackpackRoot.execute(player, arrayOf("give", "hiker", "3"))
                inventory.firstEmpty() shouldBe 0
                every { BackpacksModule.activeItems } returns items
                BackpackRoot.execute(console, arrayOf("give", "hiker", "3", "Alex"))
                items.kind(inventory.getItem(0)) shouldBe BackpackKind(BackpackDesign.HIKER, BackpackTier.THREE)
                for (slot in 1..35) inventory.setItem(slot, ItemStack(Material.STONE, 64))
                val before = inventory.contents.toList()
                val entities = player.world.entities.size
                BackpackRoot.execute(console, arrayOf("module", "unloader", "Alex"))
                inventory.contents.toList() shouldBe before
                player.world.entities.size shouldBe entities
            }
        }
    }
}
