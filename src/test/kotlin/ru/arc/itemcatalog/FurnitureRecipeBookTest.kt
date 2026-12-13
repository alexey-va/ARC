package ru.arc.itemcatalog

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.ItemStack
import ru.arc.gui.ArcMenuConfiguration
import ru.arc.gui.ArcMenus
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.ASSEMBLY_ID
import ru.arc.weaving.LOOM_ID
import ru.arc.weaving.LoomType
import java.nio.file.Files

class FurnitureRecipeBookTest : StringSpec({
    "focus the right page, inspect fabrics and parts, and never grant a preview" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("FurnitureBook")
            val player = paper.addPlayer("Weaver")
            player.addAttachment(plugin, "arc.items.catalog.give", true)
            val root = Files.createTempDirectory("furniture-book")
            ArcMenus.initialize(plugin, root, ArcMenuConfiguration.prepare(root))
            try {
                val settings = ItemsCatalogModuleConfig.load(root).snapshot()
                    .copy(furnitureNamespaces = setOf("home", "garden", "royal"), gardenNamespace = "garden")
                val chair = FurnitureRecipe(
                    listOf("OAK_PLANKS", null, null, "STICK", "home:red", "STICK", null, null, null), 2, null, ASSEMBLY_ID,
                )
                val fabric = FurnitureRecipe(listOf("STRING", "RED_DYE"), 1, null, LOOM_ID, listOf(24, 2))
                val recipes = buildMap {
                    put("home:hidden", chair.copy(permission = "private.recipe"))
                    repeat(28) { put("home:chair$it", chair) }
                    put("royal:sofa", chair)
                    put("garden:pot", chair)
                    put("home:red", fabric)
                    repeat(7) { put("home:other$it", fabric) }
                }
                var snapshot: ItemsCatalogSnapshot? = ItemsCatalogSnapshot(
                    emptyList(), emptySet(), emptyList(), emptyList(), emptyList(), recipes,
                )
                var returned = 0
                val output = ItemStack(Material.OAK_STAIRS)
                val screen = FurnitureRecipeBook(settings, { snapshot }, { id ->
                    when (id) {
                        "home:hidden" -> error("hidden preview")
                        "home:red" -> ItemStack(Material.RED_WOOL)
                        "garden:pot" -> ItemStack(Material.FLOWER_POT)
                        in LoomType.entries.map { it.id } -> ItemStack(Material.PAPER)
                        else -> output
                    }
                }, { returned++ })
                fun slot(index: Int) = player.openInventory.topInventory.getItem(index)
                fun click(index: Int, button: ClickType = ClickType.LEFT) {
                    val event = InventoryClickEvent(player.openInventory, InventoryType.SlotType.CONTAINER, index,
                        button, InventoryAction.PICKUP_ALL)
                    paper.callEvent(event)
                    event.isCancelled shouldBe true
                    paper.performTicks(1)
                }
                val plain = PlainTextComponentSerializer.plainText()
                fun lore() = slot(10)!!.itemMeta.lore()!!.map(plain::serialize)
                screen.open(player)
                slot(10)?.type shouldBe Material.OAK_STAIRS
                slot(49)?.type shouldBe Material.BOOK
                slot(48)?.type shouldBe Material.PAPER
                slot(50)?.type shouldBe Material.PAPER
                click(49)
                slot(11)?.type shouldBe Material.PAPER
                slot(10)?.amount shouldBe 2
                val page = player.openInventory.topInventory
                click(10)
                (player.openInventory.topInventory === page) shouldBe true
                lore().last() shouldBe "Сборочный верстак · у Макара на спавне"
                lore().any { it.startsWith("2 × ") && it.endsWith("не хватает 2") } shouldBe true
                click(49, ClickType.RIGHT)
                slot(11)?.type shouldBe Material.OAK_STAIRS
                screen.openRecipe(player, "royal:sofa")
                slot(11)?.type shouldBe Material.PAPER
                slot(10)?.itemMeta?.enchantmentGlintOverride shouldBe true
                click(4)
                slot(10)?.type shouldBe Material.FLOWER_POT
                screen.openRecipe(player, "garden:pot")
                slot(10)?.type shouldBe Material.FLOWER_POT
                slot(10)?.itemMeta?.enchantmentGlintOverride shouldBe true
                click(6)
                slot(20)?.type shouldBe Material.RED_WOOL
                click(20)
                slot(19)?.type shouldBe Material.STRING
                slot(19)?.amount shouldBe 24
                slot(21)?.type shouldBe Material.RED_DYE
                slot(21)?.amount shouldBe 2
                slot(25)?.type shouldBe Material.RED_WOOL
                slot(39)?.itemMeta?.enchantmentGlintOverride shouldBe true
                click(41)
                slot(19)?.amount shouldBe 48
                slot(21)?.amount shouldBe 4
                slot(25)?.amount shouldBe 2
                slot(41)?.itemMeta?.enchantmentGlintOverride shouldBe true
                click(43)
                slot(10)?.type shouldBe Material.STRING
                slot(10)?.amount shouldBe 8
                slot(19)?.amount shouldBe 64
                slot(21)?.amount shouldBe 6
                slot(25)?.amount shouldBe 3
                plain.serialize(slot(19)!!.itemMeta.lore()!!.first()) shouldBe "Всего нужно · 72"
                plain.serialize(slot(43)!!.itemMeta.displayName()!!) shouldBe "Жаккардовый станок"
                slot(43)?.itemMeta?.enchantmentGlintOverride shouldBe true
                slot(39)?.itemMeta?.enchantmentGlintOverride shouldBe false
                click(37)
                slot(37)?.itemMeta?.enchantmentGlintOverride shouldBe true
                slot(10)?.type shouldBe Material.PAPER
                slot(19)?.amount shouldBe 24
                slot(21)?.amount shouldBe 2
                slot(25)?.amount shouldBe 1
                click(25)
                click(45)
                slot(20)?.type shouldBe Material.RED_WOOL
                val panel = "furnituresplus:furniture_panel"
                val hinge = "furnituresplus:furniture_hinge"
                val parts = mapOf(
                    panel to FurnitureRecipe(listOf("OAK_PLANKS", "STICK"), 1, null, LoomType.CARPENTER.id, listOf(16, 2)),
                    hinge to FurnitureRecipe(listOf("IRON_INGOT", "COPPER_INGOT"), 1, null, LoomType.PRESS.id, listOf(4, 2)),
                )
                snapshot = snapshot!!.copy(furnitureRecipes = recipes + parts + ("home:chair0" to
                    chair.copy(slots = listOf(panel, hinge, null, null, null, null, null, null, null))))
                click(2)
                lore().any { "Мебельный щит" in it } shouldBe true
                lore().any { "Мебельная петля" in it } shouldBe true
                click(6)
                click(33)
                slot(19)?.type shouldBe Material.OAK_PLANKS
                slot(19)?.amount shouldBe 16
                slot(21)?.type shouldBe Material.STICK
                slot(21)?.amount shouldBe 2
                slot(39)?.type shouldBe Material.PAPER
                click(45)
                click(34)
                slot(19)?.type shouldBe Material.IRON_INGOT
                slot(19)?.amount shouldBe 4
                slot(21)?.type shouldBe Material.COPPER_INGOT
                slot(21)?.amount shouldBe 2
                click(45)
                click(45)
                returned shouldBe 1
                snapshot = null
                screen.open(player)
                returned shouldBe 2
                output.amount shouldBe 1
                output.itemMeta.lore().isNullOrEmpty() shouldBe true
                player.inventory.contents.filterNotNull().isEmpty() shouldBe true
            } finally {
                ArcMenus.close()
                root.toFile().deleteRecursively()
            }
        }
    }

    "only a ready physical bench can start an assembly directly from its card" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("AssemblyBook")
            val player = paper.addPlayer("Carpenter")
            val root = Files.createTempDirectory("assembly-book")
            ArcMenus.initialize(plugin, root, ArcMenuConfiguration.prepare(root))
            try {
                val settings = ItemsCatalogModuleConfig.load(root).snapshot()
                val id = "furnituresplus:chair"
                val chair = FurnitureRecipe(
                    listOf("OAK_PLANKS", "STICK", "OAK_PLANKS", "STICK", "RED_WOOL", "STICK", null, null, null),
                    1, null, ASSEMBLY_ID,
                )
                var snapshot = ItemsCatalogSnapshot(
                    emptyList(), emptySet(), emptyList(), emptyList(), emptyList(), mapOf(id to chair),
                )
                var returned = 0
                val output = ItemStack(Material.OAK_STAIRS)
                val screen = FurnitureRecipeBook(settings, { snapshot }, { key ->
                    if (key == ASSEMBLY_ID) ItemStack(Material.SMITHING_TABLE) else output
                }) { returned++ }
                val starts = mutableListOf<String>()
                fun openBench() {
                    screen.openAssembly(player) { viewer, key, recipe ->
                        viewer shouldBe player
                        recipe shouldBe chair
                        starts += key
                    }
                }
                fun slot(index: Int) = player.openInventory.topInventory.getItem(index)!!
                val plain = PlainTextComponentSerializer.plainText()
                fun lore() = slot(10).itemMeta.lore()!!.map(plain::serialize)
                fun click(index: Int, type: ClickType = ClickType.LEFT) {
                    val event = InventoryClickEvent(player.openInventory, InventoryType.SlotType.CONTAINER, index,
                        type, InventoryAction.PICKUP_ALL)
                    paper.callEvent(event)
                    event.isCancelled shouldBe true
                    paper.performTicks(1)
                }
                player.inventory.setItem(0, ItemStack(Material.STICK))
                player.inventory.setItem(1, ItemStack(Material.RED_WOOL))
                openBench()
                lore().filter { " × " in it }.map { it.substringBefore(" × ") } shouldBe listOf("2", "3", "1")
                lore().count { it.endsWith("не хватает 2") } shouldBe 2
                lore().last() shouldBe "Не хватает материалов"
                click(10)
                starts.size shouldBe 0
                player.inventory.setItem(0, ItemStack(Material.STICK, 3))
                player.inventory.setItem(2, ItemStack(Material.OAK_PLANKS, 2))
                openBench()
                lore().last() shouldBe "ЛКМ · Начать сборку"
                click(10, ClickType.RIGHT)
                starts.size shouldBe 0
                click(10)
                starts shouldBe listOf(id)
                player.inventory.getItem(0)!!.amount shouldBe 3
                player.inventory.clear()
                click(10)
                lore().last() shouldBe "Не хватает материалов"
                starts shouldBe listOf(id)
                player.gameMode = GameMode.CREATIVE
                openBench()
                lore().contains("Материалы не нужны") shouldBe true
                lore().none { it.contains("не хватает", ignoreCase = true) } shouldBe true
                lore().last() shouldBe "ЛКМ · Начать сборку"
                click(10)
                starts shouldBe listOf(id, id)
                player.inventory.contents.filterNotNull().isEmpty() shouldBe true
                player.inventory.storageContents = Array(36) { ItemStack(Material.STONE, 64) }
                openBench()
                lore().last() shouldBe "Нет места в инвентаре"
                click(10)
                player.inventory.clear()
                screen.openRecipe(player, id)
                lore().last() shouldBe "Сборочный верстак · у Макара на спавне"
                click(10)
                click(45)
                returned shouldBe 1
                openBench()
                snapshot = snapshot.copy(furnitureRecipes = emptyMap())
                click(10)
                starts shouldBe listOf(id, id)
                output.amount shouldBe 1
                output.itemMeta.lore().isNullOrEmpty() shouldBe true
            } finally {
                ArcMenus.close()
                root.toFile().deleteRecursively()
            }
        }
    }
})
