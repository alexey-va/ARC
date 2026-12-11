package ru.arc.itemcatalog

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Test
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackItems
import ru.arc.backpacks.BackpackKind
import ru.arc.backpacks.BackpackTier
import ru.arc.backpacks.BackpacksModule
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.treasure.core.Treasure
import ru.arc.treasure.core.TreasurePool
import ru.arc.treasure.core.Treasures

class DrawerBackpackRewardTest {
    private val marker = NamespacedKey("arcdrawers", "item")
    private val ids = listOf("controller", "drawer_1", "drawer_2", "drawer_4")

    @Test
    fun `only new deliveries pack a complete starter kit and frozen items survive provider loss`() {
        MockBukkitTestRuntime.open().use { paper ->
            val models = paper.createSimplePlugin("ItemsAdder")
            paper.createSimplePlugin("ArcDrawers")
            val items = BackpackItems { ItemStack(Material.PAPER) }
            val contents = ids.map { part(it) }
            val source = RewardCatalogSource.Treasure("lootbox_drawers", "starter_pack")
            val old = RewardCatalogEntry("arcdrawers_starter_pack", null, emptyList(), null,
                listOf("ArcDrawers"), source, null, weight = 0)
            val current = old.copy(id = "arcdrawers_backpack", source = RewardCatalogSource.DrawerBackpack(source), weight = 210)
            val category = RewardCatalogCategory("case_weekly", "Weekly", emptyList(), CatalogIconStyle("CHEST"),
                listOf(old, current), rolls = 1)
            val settings = RewardCatalogSettings(true, "Rewards", listOf(category), RewardCatalogMessages.DEFAULT)
            val controller = RewardCatalogGuiController(settings, "arc.test", physicalSource = CatalogPhysicalRewards(settings)::isVoucherSource)
            var template = bundle(contents)
            mockkObject(BackpacksModule, Treasures)
            try {
                every { BackpacksModule.activeItems } returns items
                every { Treasures.getPool(source.pool) } answers { TreasurePool(source.pool, listOf(template)) }
                category.visibleEntries shouldBe listOf(current)
                val preview = checkNotNull(items.starter(contents, preview = true))
                items.isBackpack(preview) shouldBe false
                preview.persistentDataContainer.has(NamespacedKey("arc", "wearable_backpack_contents_v1")) shouldBe false
                val health = controller.healthSnapshot()["categories"] as List<*>
                (health.single() as Map<*, *>)["unavailable"] shouldBe emptyList<String>()
                val prepared = checkNotNull(controller.prepareCaseReward(category.id, current.id))
                paper.server.pluginManager.disablePlugin(models)
                controller.prepareCaseReward(category.id, current.id) shouldBe null
                val legacy = checkNotNull(controller.prepareCaseReward(category.id, old.id))
                val original = checkNotNull(controller.materializeCaseReward(legacy)).single()
                original.type shouldBe Material.BROWN_BUNDLE
                (original.itemMeta as BundleMeta).items.map(::id) shouldBe ids

                template = bundle(emptyList())
                repeat(2) {
                    val bag = checkNotNull(controller.materializeCaseReward(prepared)).single()
                    val kind = checkNotNull(items.kind(bag))
                    kind shouldBe BackpackKind(BackpackDesign.BEAR, BackpackTier.ONE)
                    val saved = items.contents(bag, kind)
                    saved.size shouldBe 9
                    saved.filterNotNull().map(::id) shouldBe ids
                    saved.filterNotNull().map { it.amount } shouldBe listOf(1, 1, 1, 1)
                    items.saveContents(bag, arrayOfNulls(9))
                }
            } finally {
                unmockkObject(BackpacksModule, Treasures)
            }
        }
    }

    @Test
    fun `a missing model or invalid kit cannot become an empty bag or alternate reward`() {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("ItemsAdder")
            paper.createSimplePlugin("ArcDrawers")
            val source = RewardCatalogSource.Treasure("lootbox_drawers", "starter_pack")
            val entry = RewardCatalogEntry("arcdrawers_backpack", null, emptyList(), null, emptyList(),
                RewardCatalogSource.DrawerBackpack(source), null, 490)
            val category = RewardCatalogCategory("case_rank_artisan", "Master", emptyList(), CatalogIconStyle("CHEST"),
                listOf(entry), rolls = 1)
            val controller = RewardCatalogGuiController(
                RewardCatalogSettings(true, "Rewards", listOf(category), RewardCatalogMessages.DEFAULT), "arc.test")
            val parts = ids.map { part(it) }
            mockkObject(BackpacksModule, Treasures)
            try {
                every { BackpacksModule.activeItems } returns BackpackItems { ItemStack(Material.PAPER) }
                for (bad in listOf(
                    bundle(emptyList()), bundle(parts.drop(1)), bundle(parts + parts.last()),
                    bundle(parts.dropLast(1) + parts.first()), bundle(parts.dropLast(1) + ItemStack(Material.BARREL)),
                    bundle(parts.dropLast(1) + part("drawer_4", Material.DIRT)),
                    bundle(parts.dropLast(1) + part("drawer_4").apply { amount = 2 }),
                    bundle(parts).copy(max = 2),
                )) {
                    every { Treasures.getPool(source.pool) } returns TreasurePool(source.pool, listOf(bad))
                    controller.prepareCaseReward(category.id, entry.id) shouldBe null
                }
                every { Treasures.getPool(source.pool) } returns TreasurePool(source.pool, listOf(bundle(parts)))
                every { BackpacksModule.activeItems } returns BackpackItems { null }
                controller.prepareCaseReward(category.id, entry.id) shouldBe null
                every { BackpacksModule.activeItems } returns null
                controller.prepareCaseReward(category.id, entry.id) shouldBe null
            } finally {
                unmockkObject(BackpacksModule, Treasures)
            }
        }
    }

    private fun part(id: String, type: Material = if (id == "controller") Material.BLAST_FURNACE else Material.BARREL) =
        ItemStack(type).apply { editPersistentDataContainer { it.set(marker, PersistentDataType.STRING, id) } }

    private fun id(stack: ItemStack) = stack.persistentDataContainer.get(marker, PersistentDataType.STRING)

    private fun bundle(parts: List<ItemStack>) = Treasure.Item(ItemStack(Material.BROWN_BUNDLE).apply {
        check(editMeta(BundleMeta::class.java) { it.setItems(parts) })
    }, id = "starter_pack")
}
