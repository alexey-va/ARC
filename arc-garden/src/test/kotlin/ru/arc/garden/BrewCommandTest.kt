package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.net.InetSocketAddress
import java.util.function.BiFunction

class BrewCommandTest : FunSpec({
    test("the tavern, decor and arcade use identical marked samples and only the local console can give them") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                val garden = paper.loadGarden()
                val player = paper.addPlayer("Brewer").apply { isOp = true }
                val server = paper.server
                val console = server.consoleSender
                val remote = object : ConsoleCommandSender by console, RemoteConsoleCommandSender {
                    override fun getAddress() = InetSocketAddress(0)
                }
                val brew = checkNotNull(server.commandMap.getCommand("brew"))
                val args = arrayOf("give", "beer", "5", player.name)
                brew.execute(player, "brew", args)
                brew.execute(remote, "brew", args)
                brew.execute(console, "brew", arrayOf("give", "beer", "11", player.name))
                brew.execute(console, "brew", arrayOf("give", "unknown", "5", player.name))
                player.inventory.firstEmpty() shouldBe 0
                val factory: BiFunction<String, Int, ItemStack?> = garden
                factory.apply("beer", 0) shouldBe null
                factory.apply("missing", 5) shouldBe null
                val sample = checkNotNull(factory.apply("beer", 5))
                player.inventory.setItem(0, ItemStack(Material.DIRT))
                brew.execute(console, "brew", args)
                val given = checkNotNull(player.inventory.getItem(1))
                given.isSimilar(sample) shouldBe true
                given.type shouldBe Material.POTION
                BrewItems.read(given) shouldBe BrewDrink(BrewRecipe.BEER, 5)
                val tags = given.itemMeta.persistentDataContainer
                tags.get(NamespacedKey("arcgarden", "brew_sample"), PersistentDataType.BYTE) shouldBe 1.toByte()
                tags.has(NamespacedKey("breweryx", "brewdata")) shouldBe true
                for (slot in 2..35) player.inventory.setItem(slot, ItemStack(Material.STONE))
                brew.execute(console, "brew", args)
                player.inventory.storageContents.count { it?.type == Material.POTION } shouldBe 1
            }
        }
    }

    test("an old brewing engine keeps both factories from issuing drinks at the same time") {
        failOnUnsupportedMockBukkitOperation {
            MockBukkitTestRuntime.open().use { paper ->
                paper.createSimplePlugin("BreweryX")
                val garden = paper.loadGarden()
                garden.createDrink("beer", 5) shouldBe null
                val player = paper.addPlayer("Guest")
                paper.server.dispatchCommand(paper.server.consoleSender, "brew give beer 5 Guest")
                player.inventory.firstEmpty() shouldBe 0
            }
        }
    }
})
