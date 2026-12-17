package ru.arc.itemcatalog

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.gui.ArcMenuConfiguration
import ru.arc.gui.ArcMenus
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.ASSEMBLY_ID
import ru.arc.weaving.Cabinet
import ru.arc.weaving.FurnitureSkill
import ru.arc.weaving.FurnitureSkills
import ru.arc.weaving.LOOM_ID
import ru.arc.weaving.LoomType
import ru.arc.weaving.WorkshopProduct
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
                slot(10)?.amount shouldBe 1 // Only one assembled item, even if an old plan says two.
                val page = player.openInventory.topInventory
                click(10)
                (player.openInventory.topInventory === page) shouldBe true
                lore().last() shouldBe "Верстак у Макара на спавне"
                lore().any { it.startsWith("• 0/2  ") } shouldBe true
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
                lore().filter { it.startsWith("• ") }.map { it.substringBefore("  ") } shouldBe
                    listOf("• 0/2", "• 1/3", "• 1/1")
                lore().last() shouldBe "Не хватает материалов"
                click(10)
                starts.size shouldBe 0
                player.inventory.setItem(0, ItemStack(Material.STICK, 3))
                player.inventory.setItem(2, ItemStack(Material.OAK_PLANKS, 2))
                openBench()
                lore().last() shouldBe "ЛКМ — начать сборку"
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
                lore().contains("В креативе · без материалов") shouldBe true
                lore().none { it.contains("не хватает", ignoreCase = true) } shouldBe true
                lore().last() shouldBe "ЛКМ — начать сборку"
                click(10)
                starts shouldBe listOf(id, id)
                player.inventory.contents.filterNotNull().isEmpty() shouldBe true
                player.inventory.storageContents = Array(36) { ItemStack(Material.STONE, 64) }
                openBench()
                lore().last() shouldBe "Нет места в инвентаре"
                click(10)
                player.inventory.clear()
                screen.openRecipe(player, id)
                lore().last() shouldBe "Верстак у Макара на спавне"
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

    "the pottery plan shows stock and only the gestures available on this screen" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("PotteryPlan")
            val player = paper.addPlayer("Potter")
            val root = Files.createTempDirectory("pottery-plan")
            ArcMenus.initialize(plugin, root, ArcMenuConfiguration.prepare(root))
            try {
                val settings = ItemsCatalogModuleConfig.load(root).snapshot()
                player.addAttachment(plugin, settings.givePermission, true)
                val pot = Cabinet.POTTERY
                val catalog = ItemsCatalogSnapshot(listOf(pot.id), emptySet(), emptyList(), emptyList(), emptyList(),
                    mapOf(pot.id to pot.recipe))
                val forum = object : FurnitureDiscussion {
                    override fun ideas(player: Player, back: () -> Unit) = Unit
                    override fun reviews(player: Player, id: String, sample: ItemStack, back: () -> Unit) = Unit
                }
                val book = FurnitureRecipeBook(settings, { catalog }, { id ->
                    ItemStack(if (id == WorkshopProduct.PANEL.id) Material.PAPER else Material.TRIPWIRE_HOOK)
                }, discussion = forum)
                val plain = PlainTextComponentSerializer.plainText()
                fun card() = player.openInventory.topInventory.getItem(10)!!.itemMeta
                fun lore() = card().lore()!!.map(plain::serialize)
                fun bench() = book.openAssembly(player, take = { _, _ -> }) { _, _, _ -> }
                player.inventory.addItem(ItemStack(Material.PAPER), ItemStack(Material.TRIPWIRE_HOOK, 3))
                bench()
                val locked = lore()
                locked.take(5) shouldBe listOf("", "Для лепки глиняных ваз.", "Мебельное дело · нужен ур. 2",
                    "", "Материалы · есть / нужно")
                locked.filter { it.startsWith("• ") }.size shouldBe 6
                locked.subList(5, 7) shouldBe listOf("• 1/2  Мебельный щит", "• 3/1  Мебельная петля")
                locked.takeLast(2) shouldBe listOf("", "ЛКМ — осмотр и отзывы")
                locked.none { "обжиг" in it || "ящик" in it || "начать сборку" in it } shouldBe true
                FurnitureSkills.save(player, FurnitureSkill(4))
                player.inventory.addItem(ItemStack(Material.PAPER), ItemStack(Material.BARREL), ItemStack(Material.CLAY),
                    ItemStack(Material.TERRACOTTA), ItemStack(Material.STONE_SLAB))
                bench()
                lore().contains("Мебельное дело · с ур. 2") shouldBe true
                lore().takeLast(3) shouldBe listOf("", "ЛКМ — начать сборку", "ПКМ — осмотр и отзывы")
                player.gameMode = GameMode.CREATIVE
                bench()
                lore() shouldBe listOf("", "Для лепки глиняных ваз.", "В выживании · с ур. 2",
                    "В креативе · без материалов", "", "ЛКМ — начать сборку", "ПКМ — получить сразу", "Shift + ЛКМ — осмотр и отзывы")
                val lines = card().lore()!!
                (lines + card().displayName()!!).all { it.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE } shouldBe true
                lines.flatMap { it.iterable(ComponentIteratorType.DEPTH_FIRST) }.filterIsInstance<TranslatableComponent>()
                    .map { it.key() } shouldBe listOf("arc.ui.control.lmb", "arc.ui.control.rmb", "arc.ui.control.shift", "arc.ui.control.lmb")
                book.open(player)
                lore().none { it.startsWith("• ") || "получить сразу" in it || "начать сборку" in it } shouldBe true
                lore().last() shouldBe "ЛКМ — осмотр и отзывы"
            } finally {
                ArcMenus.close()
                root.toFile().deleteRecursively()
            }
        }
    }

    "creative unlocks the home and garden collections only until the player returns to survival" {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Designer")
            val recipe = FurnitureRecipe(List(9) { "STICK" }, 1, null, ASSEMBLY_ID)
            for (pack in listOf("furnituresplus", "gardenplus")) {
                val plan = recipe.copy(permission = "ia.user.recipe.itemsadder.$pack")
                player.gameMode = GameMode.SURVIVAL
                plan.allowed(player) shouldBe false
                player.gameMode = GameMode.CREATIVE
                plan.allowed(player) shouldBe true
                plan.copy(machine = LOOM_ID).allowed(player) shouldBe false
                plan.copy(permission = "ia.user.recipe.private").allowed(player) shouldBe false
                player.gameMode = GameMode.SURVIVAL
                plan.allowed(player) shouldBe false
            }
        }
    }

    "mastery orders the visible plans, explains the next level and rechecks the lock on click" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("FurnitureLevels")
            val player = paper.addPlayer("Apprentice")
            val root = Files.createTempDirectory("furniture-levels")
            ArcMenus.initialize(plugin, root, ArcMenuConfiguration.prepare(root))
            try {
                val settings = ItemsCatalogModuleConfig.load(root).snapshot().copy(gardenNamespace = "gardenplus")
                val chair = "furnituresplus:red_wooden_chair"
                val white = "furnituresplus:white_wooden_chair"
                val sofa = "furnituresplus:red_wooden_sofa_left"
                val royal = "royal:royal_chair_1"
                val lamp = "furnituresplus:red_wooden_lamp"
                val recipe = FurnitureRecipe(List(9) { if (it == 0) "STICK" else null }, 1, null, ASSEMBLY_ID)
                val recipes = listOf(royal, sofa, white, chair, lamp).associateWith { recipe } +
                    ("furnituresplus:white_wooden_lamp" to recipe.copy(permission = "private.recipe"))
                val catalog = ItemsCatalogSnapshot(emptyList(), emptySet(), emptyList(), emptyList(), emptyList(), recipes)
                val screen = FurnitureRecipeBook(settings, { catalog }, { id ->
                    ItemStack(Material.PAPER).apply { editMeta { it.displayName(Component.text(id)) } }
                })
                val starts = mutableListOf<String>()
                fun openBench() = screen.openAssembly(player) { _, id, _ -> starts += id }
                val plain = PlainTextComponentSerializer.plainText()
                fun slot(index: Int) = player.openInventory.topInventory.getItem(index)!!.itemMeta
                fun lore(index: Int) = slot(index).lore()!!.map(plain::serialize)
                fun click(index: Int) {
                    val event = InventoryClickEvent(player.openInventory, InventoryType.SlotType.CONTAINER, index,
                        ClickType.LEFT, InventoryAction.PICKUP_ALL)
                    paper.callEvent(event)
                    event.isCancelled shouldBe true
                    paper.performTicks(1)
                }
                FurnitureSkills.save(player, FurnitureSkill(3))
                player.inventory.setItem(0, ItemStack(Material.STICK))
                screen.openRecipe(player, sofa)
                (10..14).map { plain.serialize(slot(it).displayName()!!) } shouldBe listOf(white, chair, lamp, sofa, royal)
                slot(13).enchantmentGlintOverride shouldBe true
                lore(13).contains("Мебельное дело · нужен ур. 4") shouldBe true
                lore(13).any { it.startsWith("• 1/1  ") } shouldBe true
                lore(13).last() shouldBe "Верстак у Макара на спавне"
                lore(2).containsAll(listOf("Мебельное дело · Ур. 1", "Опыт · 3 / 4 XP", "До ур. 2 · ещё 1 XP",
                    "Новых чертежей · 1", "Следующий бонус · +10%")) shouldBe true
                openBench()
                plain.serialize(player.openInventory.title()).endsWith("Сборка · Дом · Ур. 1") shouldBe true
                lore(13).contains("Мебельное дело · нужен ур. 4") shouldBe true
                lore(13).none { "начать сборку" in it } shouldBe true
                click(13)
                starts.size shouldBe 0
                click(10)
                starts shouldBe listOf(white)
                FurnitureSkills.save(player, FurnitureSkill(24))
                openBench()
                lore(13).contains("Мебельное дело · с ур. 4") shouldBe true
                lore(13).last() shouldBe "ЛКМ — начать сборку"
                click(13)
                starts shouldBe listOf(white, sofa)
                player.gameMode = GameMode.CREATIVE
                openBench()
                plain.serialize(player.openInventory.title()).endsWith("Сборка · Дом · Креатив") shouldBe true
                lore(2).contains("Все чертежи открыты") shouldBe true
                lore(2).none { "До ур." in it } shouldBe true
                lore(14).contains("В выживании · с ур. 10") shouldBe true
                lore(14).none { it.startsWith("• ") || "получить сразу" in it } shouldBe true
                lore(14).contains("В креативе · без материалов") shouldBe true
                lore(14).none { it.contains("нужен ур.") } shouldBe true
                click(14)
                starts shouldBe listOf(white, sofa, royal)
                player.gameMode = GameMode.SURVIVAL
                click(14)
                starts shouldBe listOf(white, sofa, royal)
                lore(14).contains("Мебельное дело · нужен ур. 10") shouldBe true
                FurnitureSkills.save(player, FurnitureSkill(180))
                screen.open(player)
                plain.serialize(player.openInventory.title()).endsWith("Рецепты мебели · Дом · Ур. 10") shouldBe true
                lore(2).containsAll(listOf("Максимальный уровень", "Опыт · 180 XP",
                    "Выход тканей и деталей · +50%")) shouldBe true
                lore(2).none { it.contains("ур. 11") } shouldBe true
                val beforeSync = player.openInventory
                player.persistentDataContainer.set(NamespacedKey("arc", "furniture_skill"), PersistentDataType.STRING, "future")
                screen.open(player)
                (player.openInventory === beforeSync) shouldBe true
                FurnitureSkills.read(player) shouldBe null
            } finally {
                ArcMenus.close()
                root.toFile().deleteRecursively()
            }
        }
    }

    "each loom and part shows its own next yield without spending the carry" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("FurnitureYield")
            val player = paper.addPlayer("Artisan")
            val root = Files.createTempDirectory("furniture-yield")
            ArcMenus.initialize(plugin, root, ArcMenuConfiguration.prepare(root))
            try {
                val red = "furnituresplus:redfabric"
                val panel = "furnituresplus:furniture_panel"
                val hinge = "furnituresplus:furniture_hinge"
                val recipes = mapOf(
                    red to FurnitureRecipe(listOf("STRING", "RED_DYE"), 1, null, LOOM_ID, listOf(24, 2)),
                    panel to FurnitureRecipe(listOf("OAK_PLANKS", "STICK"), 1, null, LoomType.CARPENTER.id, listOf(16, 2)),
                    hinge to FurnitureRecipe(listOf("IRON_INGOT", "COPPER_INGOT"), 1, null, LoomType.PRESS.id, listOf(4, 2)),
                )
                val catalog = ItemsCatalogSnapshot(emptyList(), emptySet(), emptyList(), emptyList(), emptyList(), recipes)
                val screen = FurnitureRecipeBook(ItemsCatalogModuleConfig.load(root).snapshot(), { catalog },
                    { ItemStack(Material.PAPER) })
                val skill = FurnitureSkill(180, mapOf(red to 50, panel to 50))
                FurnitureSkills.save(player, skill)
                val plain = PlainTextComponentSerializer.plainText()
                fun slot(index: Int) = player.openInventory.topInventory.getItem(index)!!
                fun lore(index: Int) = slot(index).itemMeta.lore()!!.map(plain::serialize)
                screen.openRecipe(player, red)
                slot(25).amount shouldBe 2
                lore(25).last() shouldBe "Выход · 2 шт."
                listOf(37, 39, 41, 43).map { index ->
                    lore(index).first { "Ткань" in it }.substringAfter("× ")
                } shouldBe listOf("2", "2", "3", "5")
                val event = InventoryClickEvent(player.openInventory, InventoryType.SlotType.CONTAINER, 43,
                    ClickType.LEFT, InventoryAction.PICKUP_ALL)
                paper.callEvent(event)
                paper.performTicks(1)
                slot(25).amount shouldBe 5
                slot(19).amount shouldBe 64
                slot(10).amount shouldBe 8
                screen.openRecipe(player, panel)
                slot(25).amount shouldBe 2
                screen.openRecipe(player, hinge)
                slot(25).amount shouldBe 1
                FurnitureSkills.read(player) shouldBe skill
                player.inventory.contents.filterNotNull().isEmpty() shouldBe true
            } finally {
                ArcMenus.close()
                root.toFile().deleteRecursively()
            }
        }
    }
})
