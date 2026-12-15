package ru.arc.itemcatalog

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.ItemStack
import ru.arc.gui.ArcMenuConfiguration
import ru.arc.gui.ArcMenus
import ru.arc.itemcatalog.FurnitureForumDialogs as Screens
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.ASSEMBLY_ID
import java.nio.file.Files
import java.util.UUID

class FurnitureForumTest : StringSpec({
    "four book entry points preserve assembly, grants, discussion access and current permissions" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("BookForum")
            val player = paper.addPlayer("Carpenter")
            val grants = player.addAttachment(plugin, "arc.items.catalog.give", true)
            val root = Files.createTempDirectory("bench-forum")
            ArcMenus.initialize(plugin, root, ArcMenuConfiguration.prepare(root))
            try {
                val id = "home:chair"
                val recipe = FurnitureRecipe(
                    listOf("OAK_PLANKS", "STICK", "OAK_PLANKS", "STICK", "RED_WOOL", "STICK", null, null, null),
                    1, null, ASSEMBLY_ID,
                )
                var catalog = ItemsCatalogSnapshot(listOf(id), emptySet(), emptyList(), emptyList(), emptyList(), mapOf(id to recipe))
                val events = mutableListOf<String>()
                val forum = object : FurnitureDiscussion {
                    override fun ideas(player: Player, back: () -> Unit) {
                        events += "ideas"
                        back()
                    }
                    override fun reviews(player: Player, id: String, sample: ItemStack, back: () -> Unit) {
                        sample.itemMeta.lore().isNullOrEmpty() shouldBe true
                        events += id
                        back()
                    }
                }
                val book = FurnitureRecipeBook(ItemsCatalogModuleConfig.load(root).snapshot(), { catalog },
                    { ItemStack(Material.OAK_STAIRS) }, discussion = forum)
                fun click(button: ClickType, slot: Int = 10) {
                    val event = InventoryClickEvent(player.openInventory, InventoryType.SlotType.CONTAINER, slot, button,
                        if (button.isShiftClick) InventoryAction.MOVE_TO_OTHER_INVENTORY else InventoryAction.PICKUP_ALL)
                    paper.callEvent(event)
                    event.isCancelled shouldBe true
                    paper.performTicks(1)
                }
                val take = { _: Player, _: String -> events += "take" }
                fun bench() = book.openAssembly(player, take) { _, _, _ -> events += "build" }
                val old = player.openInventory
                book.openWorkbench(player, take)
                (player.openInventory === old) shouldBe true
                bench()
                click(ClickType.LEFT) // no materials
                click(ClickType.LEFT, 53)
                events shouldBe listOf(id, "ideas")
                player.gameMode = GameMode.CREATIVE
                book.open(player)
                click(ClickType.RIGHT)
                click(ClickType.LEFT)
                events shouldBe listOf(id, "ideas", id)
                events.clear()
                grants.setPermission("arc.furniture.admin", true)
                book.openWorkbench(player, take)
                click(ClickType.LEFT)
                click(ClickType.RIGHT)
                grants.setPermission("arc.furniture.admin", false)
                click(ClickType.RIGHT)
                events shouldBe listOf(id, "take")
                events.clear()
                bench()
                click(ClickType.SHIFT_LEFT)
                click(ClickType.LEFT)
                click(ClickType.RIGHT)
                grants.setPermission("arc.items.catalog.give", false)
                click(ClickType.RIGHT)
                events shouldBe listOf(id, "build", "take")
                bench()
                click(ClickType.RIGHT)
                catalog = catalog.copy(furnitureRecipes = emptyMap())
                click(ClickType.RIGHT)
                events shouldBe listOf(id, "build", "take", id)
                player.inventory.contents.filterNotNull().isEmpty() shouldBe true
            } finally {
                ArcMenus.close()
                root.toFile().deleteRecursively()
            }
        }
    }

    "rating, replies, paged ideas and a prefilled edit use distinct actions and literal text" {
        val player = UUID.randomUUID()
        val other = UUID.randomUUID()
        val body = "<red>Кресло</red>" + "Ш".repeat(220)
        val idea = FurniturePost(UUID.randomUUID(), other, "Deco", body, null, null, null, 1, 0, 0, 0)
        val reply = idea.copy(id = UUID.randomUUID(), parentId = idea.id, author = player)
        val mine = reply.copy(parentId = null, itemId = "arc:case", rating = 3)
        val page = FurniturePage(listOf(idea), 1, 3, 10)
        val board = Screens.ideas(page, {}, {}, {}, {})
        board.buttons.map { it.id.value } shouldBe listOf("idea_0", "suggest", "book", "previous", "next")
        val plain = PlainTextComponentSerializer.plainText()
        plain.serialize(board.buttons.first().tooltip).endsWith(body) shouldBe true
        val thread = Screens.thread(FurnitureThread(idea, FurniturePage(listOf(reply), 0, 1, 1)), player, false, {}, {}, {}, {}, {})
        thread.buttons.map { it.id.value } shouldBe listOf("reply", "posts")
        val own = Screens.form(Screens.Kind.REVIEW, Component.text("Кресло"), Screens.Draft(body, 3), true, null, {}, {})
        own.inputs.single().initial shouldBe body
        own.inputs.single().maxLength shouldBe FurnitureForumStore.MAX_TEXT_LENGTH
        own.numberInputs.single().initial shouldBe 3f
        own.buttons.map { it.id.value } shouldBe listOf("publish", "remove")
        val review = Screens.reviews(Component.text("Кресло"), FurnitureReviews(page.copy(items = listOf(mine)), mine, 3.2, 5),
            player, false, {}, {}, {}, {}, {})
        review.buttons.map { it.id.value } shouldBe listOf("preview", "review", "book", "previous", "next")
        plain.serialize(review.body.first().text).contains("3,2 из 5") shouldBe true
        Screens.posts(listOf(reply), player) {}.buttons.single().id.value shouldBe "post_0"
        Screens.confirm(idea) {}.body.size shouldBe 2
        Screens.confirm(reply) {}.body.size shouldBe 1
        val failure = Screens.notice(Screens.REVIEWS, "Записи недоступны", {}, {}, {})
        failure.buttons.map { it.id.value } shouldBe listOf("preview", "refresh", "book")
    }
})
