package ru.arc.itemcatalog

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.format.TextDecoration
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
import ru.arc.weaving.Cabinet
import ru.arc.weaving.FurnitureSkill
import ru.arc.weaving.FurnitureSkills
import ru.arc.weaving.WorkshopProduct
import java.nio.file.Files

class CabinetCatalogTest : StringSpec({
    val supplies = WorkshopProduct.entries.map { it.id }.toSet() + ASSEMBLY_ID + "furnituresplus:chair"
    val blueprints = mapOf("furnituresplus:chair" to Cabinet.TEA.recipe)
    val ids = (Cabinet.entries.filter { it.exhibit == null }.sortedBy { it.level } +
        Cabinet.entries.filter { it.exhibit != null }).map { it.id }
    val group = CatalogGroupDefinition("furniture", 10, "Мебель", emptyList(),
        listOf("*furniture*"), CatalogIconStyle("OAK_STAIRS"))
    fun plan(visible: Set<String> = supplies, enabled: Boolean = true, hidden: List<String> = emptyList()) =
        ItemsCatalogPlanner.plan(emptyList(), visible, listOf(group), hiddenItemPatterns = hidden,
            furnitureRecipes = blueprints, includeCabinets = enabled).snapshot

    "the workshop is one furniture category and one native entry per visible design in All" {
        val catalog = plan()
        val category = catalog.groups.single().categories.single()
        category.displayName shouldBe "Авторская мебель"
        category.itemIds shouldBe ids
        catalog.registryItemIds.sorted() shouldBe (ids + supplies).sorted()
        catalog.recipeResultItemIds shouldBe emptySet()
        catalog.furnitureRecipes.keys shouldBe blueprints.keys + ids
        plan(enabled = false).groups shouldBe emptyList()
        plan(supplies - ASSEMBLY_ID).groups shouldBe emptyList()
        plan(supplies - WorkshopProduct.HINGE.id).groups shouldBe emptyList()
        plan(hidden = listOf("arc:*_cabinet")).groups shouldBe emptyList()
        val limited = plan(hidden = listOf(Cabinet.CLOCK.id))
        (Cabinet.CLOCK.id in limited.registryItemIds) shouldBe false
        (Cabinet.CLOCK.id in limited.furnitureRecipes) shouldBe true
        limited.groups.single().categories.single().itemIds shouldBe ids - Cabinet.CLOCK.id
    }

    "the ordinary catalog opens the actual plan, privileged clicks give clean kits and recheck the current catalog" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("WorkshopItems")
            val player = paper.addPlayer("Regent")
            val root = Files.createTempDirectory("workshop-items")
            ArcMenus.initialize(plugin, root, ArcMenuConfiguration.prepare(root))
            try {
                val settings = ItemsCatalogModuleConfig.load(root).snapshot()
                var snapshot = plan()
                val gateway = mockk<ItemsAdderCatalogGateway>()
                every { gateway.itemStack(any()) } answers {
                    check(Cabinet.byId(firstArg<String>()) == null)
                    ItemStack(Material.PAPER)
                }
                val service = mockk<ItemsCatalogService>()
                every { service.currentSnapshot() } answers { snapshot }
                every { service.gateway } returns gateway
                val ui = ItemsCatalogGuiController(settings, service)
                val plain = PlainTextComponentSerializer.plainText()
                fun slot(index: Int) = player.openInventory.topInventory.getItem(index)!!
                fun click(index: Int, type: ClickType = ClickType.LEFT) {
                    val event = InventoryClickEvent(player.openInventory, InventoryType.SlotType.CONTAINER, index,
                        type, InventoryAction.PICKUP_ALL)
                    paper.callEvent(event)
                    event.isCancelled shouldBe true
                    paper.performTicks(1)
                }
                fun category() {
                    ui.openRoot(player)
                    click(0)
                    plain.serialize(slot(0).itemMeta.displayName()!!) shouldBe "Авторская мебель"
                    click(0)
                }
                fun throneSlot() = (0 until 54).single {
                    Cabinet.from(player.openInventory.topInventory.getItem(it)) == Cabinet.THRONE
                }
                val index = ids.indexOf(Cabinet.THRONE.id)
                category()
                val pages = ids.chunked(45)
                val purposes = mutableSetOf<String>()
                pages.map { it.size } shouldBe listOf(45, 4)
                for ((page, items) in pages.withIndex()) {
                    if (page > 0) click(50)
                    items.indices.map { plain.serialize(slot(it).itemMeta.displayName()!!) } shouldBe
                        items.map { Cabinet.byId(it)!!.title }
                    for (i in items.indices) {
                        val design = Cabinet.byId(items[i])!!
                        val preview = slot(i)
                        Cabinet.from(preview) shouldBe design
                        val lines = preview.itemMeta.lore()!!
                        val lore = lines.map(plain::serialize)
                        purposes.add(lore[1]) shouldBe true
                        lore[1].isNotBlank() shouldBe true
                        lore shouldBe listOf("", lore[1], "Мебельное дело · с ур. ${design.level}", "", "ЛКМ — открыть чертёж")
                        (lines + preview.itemMeta.displayName()!!).all {
                            it.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE
                        } shouldBe true
                    }
                }
                purposes.size shouldBe Cabinet.entries.size
                click(48)
                click(index)
                slot(throneSlot()).itemMeta.hasEnchantmentGlintOverride() shouldBe true
                player.inventory.isEmpty shouldBe true
                click(45)
                plain.serialize(slot(index).itemMeta.displayName()!!) shouldBe Cabinet.THRONE.title

                val permission = player.addAttachment(plugin, settings.givePermission, true)!!
                category()
                for (type in listOf(ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.MIDDLE)) click(index, type)
                player.inventory.isEmpty shouldBe true
                for ((page, items) in pages.withIndex()) {
                    if (page > 0) click(50)
                    for (i in items.indices) {
                        val preview = slot(i).itemMeta.lore()!!.map(plain::serialize)
                        preview.last() shouldBe "ЛКМ — получить предмет"
                        if (items[i] == Cabinet.POTTERY.id) preview[1] shouldBe "Для лепки глиняных ваз."
                        click(i)
                        val granted = player.inventory.storageContents.filterNotNull().single()
                        granted shouldBe Cabinet.byId(items[i])!!.item()
                        if (items[i] == Cabinet.POTTERY.id) {
                            val instructions = granted.itemMeta.lore()!!.map(plain::serialize)
                            instructions.any { "ПКМ" in it && "обжиг" in it } shouldBe true
                            instructions.any { "Личный ящик" in it } shouldBe true
                        }
                        player.inventory.clear()
                    }
                }
                click(48)
                permission.setPermission(settings.givePermission, false)
                click(index)
                player.inventory.isEmpty shouldBe true
                permission.setPermission(settings.givePermission, true)
                category()
                snapshot = snapshot.copy(furnitureRecipes = emptyMap())
                click(index)
                player.inventory.isEmpty shouldBe true
                snapshot = plan()
                player.inventory.storageContents = Array(36) { ItemStack(Material.STONE, 64) }
                category()
                click(index)
                player.inventory.storageContents.all { it?.type == Material.STONE && it.amount == 64 } shouldBe true
                player.inventory.clear()

                val book = FurnitureRecipeBook(settings, { snapshot }, { ItemStack(Material.PAPER) })
                var started = 0
                fun bench() = book.openAssembly(player, take = ui::giveFromBench) { _, _, _ -> started++ }
                player.gameMode = GameMode.CREATIVE
                snapshot = plan(hidden = listOf(Cabinet.THRONE.id))
                bench()
                fun findThrone(): Int {
                    repeat(2) {
                        if ((0 until 54).any { Cabinet.from(player.openInventory.topInventory.getItem(it)) == Cabinet.THRONE }) {
                            return throneSlot()
                        }
                        click(49)
                    }
                    error("Missing throne in paged furniture book")
                }
                val throne = findThrone()
                slot(throne).itemMeta.lore()!!.map(plain::serialize).contains("ПКМ — получить сразу") shouldBe false
                click(throne, ClickType.RIGHT)
                player.inventory.isEmpty shouldBe true
                snapshot = plan()
                bench()
                findThrone() shouldBe throne
                val lore = slot(throne).itemMeta.lore()!!.map(plain::serialize)
                lore.contains("ПКМ — получить сразу") shouldBe true
                lore.contains("В выживании · с ур. 10") shouldBe true
                lore.none { it.startsWith("• ") || "нужен ур." in it } shouldBe true
                player.gameMode = GameMode.SURVIVAL
                click(throne, ClickType.RIGHT)
                player.inventory.isEmpty shouldBe true
                player.gameMode = GameMode.CREATIVE
                bench()
                findThrone() shouldBe throne
                permission.setPermission(settings.givePermission, false)
                click(throne, ClickType.RIGHT)
                player.inventory.isEmpty shouldBe true
                permission.setPermission(settings.givePermission, true)
                bench()
                findThrone() shouldBe throne
                click(throne, ClickType.RIGHT)
                player.inventory.storageContents.filterNotNull().single() shouldBe Cabinet.THRONE.item()
                started shouldBe 0
                FurnitureSkills.read(player) shouldBe FurnitureSkill()
                click(throne)
                started shouldBe 1
            } finally {
                ArcMenus.close()
                root.toFile().deleteRecursively()
            }
        }
    }
})
