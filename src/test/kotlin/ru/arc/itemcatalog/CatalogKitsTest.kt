package ru.arc.itemcatalog

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Test
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackItems
import ru.arc.backpacks.BackpackKind
import ru.arc.backpacks.BackpackTier
import ru.arc.backpacks.BackpacksModule
import ru.arc.itemcatalog.RewardCatalogSource.Kit
import ru.arc.paper.testing.MockBukkitTestRuntime

class CatalogKitsTest {
    @Test
    fun `a disk kit requires all three registered parts including an empty native disk`() {
        MockBukkitTestRuntime.open().use {
            val marker = NamespacedKey("arcdrawers", "item")
            val header = NamespacedKey("arcdrawers", "disk_header")
            val sample = NamespacedKey("arcdrawers", "disk_sample_0")
            val recipes = mapOf(
                "storage_disk" to Material.MUSIC_DISC_OTHERSIDE,
                "disk_rack" to Material.DROPPER,
                "controller" to Material.BLAST_FURNACE,
            ).mapValues { (id, material) ->
                ItemStack(material).apply { editPersistentDataContainer { it.set(marker, PersistentDataType.STRING, id) } }
            }
            val disk = recipes.getValue("storage_disk")
            fun resolve() = CatalogKits.diskStorage { key -> recipes[key.key].takeIf { key.namespace == "arcdrawers" } }
            resolve() shouldBe null
            disk.editPersistentDataContainer { it.set(header, PersistentDataType.BYTE_ARRAY, byteArrayOf(1, 2)) }
            val prepared = checkNotNull(resolve())
            prepared.map { it.type } shouldBe recipes.values.map { it.type }
            prepared.map { it.amount } shouldBe listOf(1, 1, 1)
            disk.editPersistentDataContainer { it.set(sample, PersistentDataType.BYTE_ARRAY, byteArrayOf(3)) }
            resolve() shouldBe null
            prepared.first().persistentDataContainer.has(sample) shouldBe false
            disk.editPersistentDataContainer { it.remove(sample) }
            CatalogKits.diskStorage { key -> recipes[key.key].takeUnless { key.key == "controller" } } shouldBe null
            recipes.getValue("disk_rack").editPersistentDataContainer { it.remove(marker) }
            resolve() shouldBe null
        }
    }

    @Test
    fun `the whole garden kit freezes once and retains native metadata after provider loss`() {
        MockBukkitTestRuntime.open().use { paper ->
            val provider = paper.createSimplePlugin("ItemsAdder")
            val idKey = NamespacedKey("itemsadder", "test_id")
            val models = listOf("watering_can_1", "dry_pot", "tomato_seeds", "corn_seeds").associate { id ->
                "customcrops:$id" to ItemStack(if (id == "watering_can_1") Material.GOLDEN_HORSE_ARMOR else Material.PAPER)
                    .apply { editPersistentDataContainer { it.set(idKey, PersistentDataType.STRING, id) } }
            }
            CatalogKits.gardener { id -> models[id].takeUnless { id == "customcrops:corn_seeds" } } shouldBe null
            val stacks = checkNotNull(CatalogKits.gardener(models::get))
            stacks.map { it.amount } shouldBe listOf(1, 4, 2, 2)
            models.values.all { it.amount == 1 } shouldBe true
            val controller = controller(Kit.GARDENER)
            mockkObject(CatalogKits)
            try {
                every { CatalogKits.resolve(Kit.GARDENER, true) } returns stacks
                val prepared = checkNotNull(controller.prepareCaseReward("case_daily", "gardener"))
                paper.server.pluginManager.disablePlugin(provider)
                controller.prepareCaseReward("case_daily", "gardener") shouldBe null
                repeat(2) {
                    val items = checkNotNull(controller.materializeCaseReward(prepared))
                    items.map { it.amount } shouldBe listOf(1, 4, 2, 2)
                    items.map { it.persistentDataContainer.get(idKey, PersistentDataType.STRING) } shouldBe
                        listOf("watering_can_1", "dry_pot", "tomato_seeds", "corn_seeds")
                    items[1].amount = 1
                }
            } finally {
                unmockkObject(CatalogKits)
            }
        }
    }

    @Test
    fun `the three backpack models preview without storage and grant distinct usable tier one designs`() {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("ItemsAdder")
            val bags = BackpackItems { ItemStack(Material.PAPER) }
            mockkObject(BackpacksModule)
            try {
                every { BackpacksModule.activeItems } returns bags
                for ((kit, design) in mapOf(
                    Kit.BACKPACK_HIKER to BackpackDesign.HIKER,
                    Kit.BACKPACK_MIMIC to BackpackDesign.MIMIC,
                    Kit.BACKPACK_HARVEST to BackpackDesign.HARVEST,
                )) {
                    val preview = checkNotNull(CatalogKits.resolve(kit, false)).single()
                    bags.isBackpack(preview) shouldBe false
                    val controller = controller(kit)
                    val prepared = checkNotNull(controller.prepareCaseReward("case_daily", kit.id))
                    val stack = checkNotNull(controller.materializeCaseReward(prepared)).single()
                    val kind = checkNotNull(bags.kind(stack))
                    kind shouldBe BackpackKind(design, BackpackTier.ONE)
                    bags.contents(stack, kind).toList() shouldBe List<ItemStack?>(9) { null }
                }
                every { BackpacksModule.activeItems } returns BackpackItems { null }
                CatalogKits.resolve(Kit.BACKPACK_MIMIC, true) shouldBe null
            } finally {
                unmockkObject(BackpacksModule)
            }
        }
    }

    private fun controller(kit: Kit): RewardCatalogGuiController {
        val entry = RewardCatalogEntry(kit.id, null, emptyList(), null, emptyList(), kit, null, 100)
        val category = RewardCatalogCategory("case_daily", "Daily", emptyList(), CatalogIconStyle("CHEST"), listOf(entry), rolls = 1)
        val settings = RewardCatalogSettings(true, "Rewards", listOf(category), RewardCatalogMessages.DEFAULT)
        return RewardCatalogGuiController(settings, "arc.test", physicalSource = CatalogPhysicalRewards(settings)::isVoucherSource)
    }
}
