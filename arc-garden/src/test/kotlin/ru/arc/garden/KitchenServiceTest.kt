package ru.arc.garden

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import java.util.UUID

class KitchenServiceTest : FunSpec({
    test("an unreadable or foreign receipt blocks a matching order, a broken root never overwrites a receipt") {
        kitchenFixture {
            show(order)
            val receipt = NamespacedKey("arcgarden", "meal_${root.uniqueId}")
            val tags = owner.persistentDataContainer
            tags.set(receipt, PersistentDataType.INTEGER, 17)
            serve()
            tags.get(receipt, PersistentDataType.INTEGER) shouldBe 17
            KitchenReceipt.save(owner, root.uniqueId, order.copy(owner = guest.uniqueId))
            serve()
            root.persistentDataContainer.get(key, PersistentDataType.STRING) shouldBe order.encode()
            KitchenReceipt.save(owner, root.uniqueId, order)
            root.persistentDataContainer.set(key, PersistentDataType.STRING, "truncated")
            serve()
            KitchenReceipt.read(owner, root.uniqueId) shouldBe order
            root.persistentDataContainer.get(key, PersistentDataType.STRING) shouldBe "truncated"
            owner.inventory.itemInMainHand.type shouldBe Material.BOWL
        }
    }

    test("a portable hob starts the second step only for the owner and never duplicates a restored tray") {
        kitchenFixture {
            val tray = order.copy(recipe = KitchenRecipe.VARENYKY, hits = 3, quality = 2)
            val tags = owner.persistentDataContainer
            val key = NamespacedKey("arcgarden", "kitchen_tray")
            tags.set(key, PersistentDataType.STRING, tray.copy(owner = guest.uniqueId).encode())
            owner.inventory.setItemInMainHand(null)
            serve()
            tags.has(key) shouldBe true
            KitchenReceipt.has(owner, root.uniqueId) shouldBe false
            tags.set(key, PersistentDataType.STRING, tray.encode())
            clickGuest()
            kitchenTray(owner) shouldBe tray
            serve()
            kitchenTray(owner) shouldBe null
            val paid = requireNotNull(KitchenReceipt.read(owner, root.uniqueId))
            paid.stage shouldBe 1
            paid.quality shouldBe 2
            paid.priorHits shouldBe 2
            serve()
            KitchenReceipt.read(owner, root.uniqueId) shouldBe paid
            owner.inventory.itemInMainHand.type.isAir shouldBe true
        }
    }

    test("restoring a paid station checks the chef, the exact receipt and a bowl before one serving") {
        kitchenFixture {
            KitchenReceipt.save(owner, root.uniqueId, order)
            show(order)
            clickGuest()
            guest.inventory.itemInMainHand.type shouldBe Material.BOWL
            owner.inventory.setItemInMainHand(null)
            serve()
            KitchenReceipt.read(owner, root.uniqueId) shouldBe order
            owner.inventory.setItemInMainHand(ItemStack(Material.BOWL))
            owner.gameMode = GameMode.CREATIVE
            serve()
            owner.inventory.itemInMainHand.type shouldBe Material.BOWL
            owner.gameMode = GameMode.SURVIVAL
            serve()
            owner.inventory.itemInMainHand.type shouldBe Material.RABBIT_STEW
            KitchenReceipt.read(owner, root.uniqueId) shouldBe null
            KitchenReceipt.cooked(owner) shouldBe setOf(KitchenRecipe.PERCH_SOUP.name)
            root.persistentDataContainer.has(key) shouldBe false
        }
    }

    test("a stale world checkpoint cannot pay out an already served dish") {
        kitchenFixture {
            show(order)
            serve()
            owner.inventory.itemInMainHand.type shouldBe Material.BOWL
            root.persistentDataContainer.has(key) shouldBe false
            KitchenReceipt.cooked(owner) shouldBe emptySet()
        }
    }

    test("a saved inventory can recover its order from a missing world checkpoint") {
        kitchenFixture {
            KitchenReceipt.save(owner, root.uniqueId, order)
            KitchenReceipt.read(owner, UUID.randomUUID()) shouldBe null
            serve()
            owner.inventory.itemInMainHand.type shouldBe Material.RABBIT_STEW
            KitchenReceipt.read(owner, root.uniqueId) shouldBe null
            owner.inventory.setItemInMainHand(ItemStack(Material.BOWL))
            show(order)
            serve()
            owner.inventory.itemInMainHand.type shouldBe Material.BOWL
        }
    }

    test("an ordinary stir still saves exactly a quarter without any display provider") {
        kitchenFixture {
            val cooking = order.copy(start = System.currentTimeMillis() - 8_000L)
            KitchenReceipt.save(owner, root.uniqueId, cooking)
            show(cooking)
            owner.inventory.setItemInMainHand(null)
            serve()
            val faster = cooking.copy(stirred = true)
            KitchenReceipt.read(owner, root.uniqueId) shouldBe faster
            root.persistentDataContainer.get(key, PersistentDataType.STRING) shouldBe faster.encode()
        }
    }

    test("a newer receipt keeps both hits when the station was last saved on the first beat") {
        kitchenFixture {
            val mastered = order.copy(stirred = true, hits = 3)
            KitchenReceipt.save(owner, root.uniqueId, mastered)
            show(order.copy(hits = 1))
            serve()
            owner.inventory.itemInMainHand shouldBe mastered.dish()
            root.persistentDataContainer.has(key) shouldBe false
            KitchenReceipt.read(owner, root.uniqueId) shouldBe null
        }
    }
})

private fun kitchenFixture(run: KitchenFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { KitchenFixture(it).run() }
}

private class KitchenFixture(val paper: MockBukkitTestRuntime) {
    val owner = paper.addPlayer("Chef")
    val guest = paper.addPlayer("Friend")
    private val world = paper.addSimpleWorld("vanilla")
    private val stove = Location(world, .5, 65.0, .5)
    val root = mockk<ItemDisplay>()
    val order = KitchenBatch(owner.uniqueId, KitchenRecipe.PERCH_SOUP, System.currentTimeMillis() - 30_000L)
    val key = NamespacedKey("arcgarden", "meal")

    init {
        GardenAccess.install(paper.createSimplePlugin("KitchenTest"))
        world.loadChunk(0, 0)
        for (player in listOf(owner, guest)) {
            player.teleport(stove)
            player.gameMode = GameMode.SURVIVAL
            player.inventory.setItemInMainHand(ItemStack(Material.BOWL))
        }
        every { root.uniqueId } returns UUID.randomUUID()
        every { root.isValid } returns true
        every { root.location } answers { stove.clone() }
        every { root.world } returns world
        every { root.persistentDataContainer } returns world.getChunkAt(0, 0).persistentDataContainer
    }

    fun show(order: KitchenBatch) = root.persistentDataContainer.set(key, PersistentDataType.STRING, order.encode())
    fun serve() = click(false)
    fun clickGuest() = click(true)

    private fun click(asGuest: Boolean) {
        KitchenService(mockk(relaxed = true), null).use {
            it.aim(if (asGuest) guest else owner, root, KitchenStation.POT, false) shouldBe true
        }
    }
}
