package ru.arc.commands.arc.subcommands

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Test
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackItems
import ru.arc.backpacks.BackpackKind
import ru.arc.backpacks.BackpackTier
import ru.arc.backpacks.BackpackStorage
import ru.arc.backpacks.BackpacksModule
import ru.arc.commands.arc.CommandConfig
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.testing.MockBukkitTestRuntime

class BackpackSubCommandTest {
    private val command = BackpackSubCommand

    @Test
    fun `give is private and the normal open command still works without it`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Player")
            mockkObject(BackpacksModule, CommandConfig) {
                every { CommandConfig.noPermission() } returns Component.text("Denied")
                every { BackpacksModule.openEquipped(player) } returns true
                command.tabComplete(player, arrayOf("")) shouldBe listOf("open")
                command.execute(player, arrayOf("give")) shouldBe true
                command.execute(player, arrayOf("open")) shouldBe true
                verify(exactly = 1) { CommandConfig.noPermission() }
                verify(exactly = 1) { BackpacksModule.openEquipped(player) }
                verify(exactly = 0) { BackpacksModule.activeItems }
                player.inventory.firstEmpty() shouldBe 0
            }
        }
    }

    @Test
    fun `give creates one empty crafted backpack without changing the held stack in either mode`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Admin")
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val plugin = paper.createSimplePlugin("Grant")
            player.addAttachment(plugin, "arc.backpack.give", true)
            command.tabComplete(player, arrayOf("G")) shouldBe listOf("give")
            command.tabComplete(player, arrayOf("give", "")) shouldBe emptyList()
            mockkObject(BackpacksModule) {
                every { BackpacksModule.activeItems } returns items
                for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                    player.gameMode = mode
                    val inventory = player.inventory
                    inventory.clear()
                    inventory.heldItemSlot = 0
                    inventory.setItem(0, ItemStack(Material.APPLE, 7))
                    command.execute(player, arrayOf("GiVe")) shouldBe true
                    inventory.getItem(0) shouldBe ItemStack(Material.APPLE, 7)
                    val bag = checkNotNull(inventory.getItem(1))
                    val kind = checkNotNull(items.kind(bag))
                    kind shouldBe BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
                    items.contents(bag, kind).toList() shouldBe List(9) { null }
                    inventory.storageContents.filterNotNull().size shouldBe 2
                    inventory.heldItemSlot = 1
                    Tasks.withScheduler(TestTaskScheduler()) {
                        BackpackStorage(plugin).use { storage ->
                            storage.open(
                                player, items.name(kind), kind.tier.size, items.contents(bag, kind),
                                { inventory.itemInMainHand == bag }, items::canDeposit, heldSlot = 1,
                            ) { error("Opening an empty backpack must not change its contents") } shouldBe true
                            player.openInventory.topInventory.size shouldBe 9
                            player.closeInventory()
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `missing models extra arguments and full inventory never issue or drop a backpack`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Admin")
            player.addAttachment(paper.createSimplePlugin("Grant"), "arc.backpack.give", true)
            val inventory = player.inventory
            mockkObject(BackpacksModule, CommandConfig) {
                every { BackpacksModule.activeItems } returns BackpackItems { null }
                every { CommandConfig.usage("/arc backpack give") } returns Component.text("Usage")
                command.execute(player, arrayOf("give"))
                every { BackpacksModule.activeItems } returns BackpackItems { ItemStack(Material.PAPER) }
                command.execute(player, arrayOf("give", "Someone"))
                verify(exactly = 1) { CommandConfig.usage("/arc backpack give") }
                inventory.storageContents.filterNotNull() shouldBe emptyList()
                for (slot in inventory.storageContents.indices) inventory.setItem(slot, ItemStack(Material.STONE, 64))
                val before = inventory.contents.toList()
                val entities = player.world.entities.size
                command.execute(player, arrayOf("give"))
                inventory.contents.toList() shouldBe before
                player.world.entities.size shouldBe entities
                inventory.clear(35)
                command.execute(player, arrayOf("give"))
                BackpacksModule.activeItems!!.isBackpack(inventory.getItem(35)) shouldBe true
            }
        }
    }
}
