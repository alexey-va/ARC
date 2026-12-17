package ru.arc.itemcatalog

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.npc.NPC
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.milkbowl.vault.economy.Economy
import net.milkbowl.vault.economy.EconomyResponse
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.payments.ItemPaymentJournal
import ru.arc.payments.ItemPaymentTasks
import ru.arc.payments.ItemPayments
import ru.arc.persistence.DurableAcknowledgementOutcome
import ru.arc.weaving.LoomType

class LoomVendorTest : FunSpec({
    test("each card marks the front centre, names the exact item and shows the same price as checkout") {
        val plain = PlainTextComponentSerializer.plainText()
        val shop = LoomShopDialogs.catalog(150_000L) { _, _ -> }
        plain.serialize(shop.title) shouldBe "Станки Макара"
        shop.buttons.map { it.id.value } shouldBe listOf(
            "loom_table", "loom_home", "loom_broad", "loom_jacquard", "loom_carpenter", "loom_press", "loom_assembly",
        )
        LoomType.entries.map { it.price } shouldBe listOf(15_000, 25_000, 65_000, 125_000, 20_000, 30_000, 25_000)
        val rows = plain.serialize(shop.body.first().text).lines().filter { it.contains("💰") }
        rows.size shouldBe LoomType.entries.size
        plain.serialize(shop.body.last().text) shouldContain "150 000💰"
        LoomShopDialogs.catalog(null) { _, _ -> }.body.size shouldBe 1
        for (type in LoomType.entries) {
            val row = rows[type.ordinal]
            row shouldContain type.title.removeSuffix(" станок")
            row shouldContain "${type.width}×${type.depth}×${type.height}"
            row shouldContain "${type.product} ×${type.batch}"
            row shouldContain type.gameTitle
            row.replace(" ", "") shouldContain "${type.price}💰"
            plain.serialize(shop.buttons[type.ordinal].tooltip) shouldContain type.instruction
            val card = LoomShopDialogs.detail(type) {}
            plain.serialize(card.title) shouldBe type.title
            plain.serialize(card.body.first().text) shouldContain type.gameTitle
            plain.serialize(card.body.first().text) shouldContain "${type.product} ×${type.batch}"
            val instructions = plain.serialize(card.body.last().text)
            if (type == LoomType.ASSEMBLY) {
                plain.serialize(shop.buttons.last().label) shouldContain "Сборочный верстак"
                instructions shouldContain "Обычный верстак не подойдёт"
                instructions shouldContain "ПКМ по основанию откроет книгу. Наведи курсор на изделие"
                instructions shouldContain "какие материалы нужны и сколько не хватает"
                instructions shouldContain "ЛКМ по изделию запустит сборку. Затем ЛКМ или ПКМ по золотой метке"
                instructions shouldContain "Затяни зажим справа, когда бегунок между скобками"
                instructions.contains("«Начать") shouldBe false
                instructions shouldContain "возьмёшь её в руку, а материалы спишутся"
                instructions shouldContain "Shift + ПКМ — отмена"
                instructions shouldContain "В креативе материалы не нужны"
            } else {
                instructions shouldContain "ПКМ по основанию даже с пустой рукой"
                instructions shouldContain "ЛКМ или ПКМ по золотой метке"
                instructions shouldContain type.instruction
                instructions shouldContain "В выживании сырьё спишется после победы"
                instructions shouldContain "В креативе оно не нужно"
            }
            plain.serialize(card.body[1].text).lines() shouldBe List(type.depth) { List(type.width) { "■" }.joinToString(" ") }
            val squares = card.body[1].text.children().filter { plain.serialize(it) == "■" }
            squares.map { it.color()?.value() }.withIndex().filter { it.value == 0xffca62 }.map { it.index } shouldBe
                listOf((type.depth - 1) * type.width + type.width / 2)
            card.buttons.single().id.value shouldBe "loom_buy"
            plain.serialize(card.buttons.single().label).filter(Char::isDigit) shouldBe type.price.toString()
        }
    }

    test("NPC selection, a reserved empty slot and one durable debit are required for delivery") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("rc_origin_spawn")
            val player = paper.addPlayer("Weaver")
            val pos = Location(world, -42.5, 71.0, -60.5)
            player.teleport(pos.clone().add(0.0, 0.0, 2.0))
            val merchant = mockk<Player>()
            every { merchant.world } returns world
            every { merchant.location } returns pos
            val npc = mockk<NPC>()
            every { npc.id } returns 465
            every { npc.entity } returns merchant
            every { npc.isSpawned } returns true
            val wallet = mockk<Economy>()
            var balance = 400_000.0
            val charges = mutableListOf<Double>()
            every { wallet.getBalance(player) } answers { balance }
            every { wallet.has(player, any<Double>()) } answers { balance >= secondArg<Double>() }
            every { wallet.withdrawPlayer(player, any<Double>()) } answers {
                val amount = secondArg<Double>()
                charges += amount
                balance -= amount
                EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null)
            }
            val writes = ArrayDeque<() -> Unit>()
            fun flush() { while (writes.isNotEmpty()) writes.removeFirst().invoke() }
            val journal = mockk<ItemPaymentJournal>()
            every { journal.loadAll() } returns emptyList()
            every { journal.commit(any()) } answers { firstArg() }
            every { journal.acknowledgeExactly(any()) } returns DurableAcknowledgementOutcome.ACKNOWLEDGED
            val payments = ItemPayments(
                journal, { wallet }, { player },
                tasks = object : ItemPaymentTasks {
                    override fun async(task: () -> Unit) { writes += task }
                    override fun sync(task: () -> Unit) = task()
                },
                isMainThread = { true },
            )
            val materials = listOf(
                Material.STRING, Material.PAPER, Material.BOOK, Material.DIAMOND, Material.OAK_PLANKS, Material.COPPER_INGOT,
                Material.CRAFTING_TABLE,
            )
            var available = true
            var registered = true
            var screen: PaperDialogScreen? = null
            var dismiss: () -> Unit = {}
            var reopen: (() -> Unit)? = null
            val vendor = LoomVendor(
                465, { id -> LoomType.byId(id)?.let { ItemStack(materials[it.ordinal]) } },
                registered = { registered },
                identify = { item -> LoomType.entries[materials.indexOf(item.type)].id.takeIf { available } },
                payments = payments,
                begin = { dismiss() },
                show = { _, next, back, leave ->
                    screen = next
                    reopen = back
                    dismiss = leave
                },
            )
            val ctx = mockk<PaperDialogClickContext>()
            every { ctx.player } returns player
            fun click() = NPCRightClickEvent(npc, player).also(vendor::onClick).isCancelled
            fun select(type: LoomType = LoomType.HOME) {
                click() shouldBe true
                screen!!.buttons[type.ordinal].onClick.handle(ctx)
                screen?.id shouldBe "loom.detail"
            }
            fun buy() = screen!!.buttons.single().onClick.handle(ctx)
            fun body() = PlainTextComponentSerializer.plainText().serialize(screen!!.body.single().text)
            vendor.use {
                vendor.start()
                flush()
                every { npc.id } returns 458
                click() shouldBe false
                every { npc.id } returns 465
                screen shouldBe null
                val visitor = paper.addPlayer("Visitor")
                visitor.teleport(pos.clone())
                NPCRightClickEvent(npc, visitor).also(vendor::onClick).isCancelled shouldBe true
                visitor.health = 0.0
                screen = null
                requireNotNull(reopen).invoke()
                NPCRightClickEvent(npc, visitor).also(vendor::onClick).isCancelled shouldBe false
                screen shouldBe null
                for (type in LoomType.entries) {
                    select(type)
                    val pay = screen!!.buttons.single()
                    pay.onClick.handle(ctx)
                    pay.onClick.handle(ctx)
                    charges.size shouldBe type.ordinal
                    flush()
                    body() shouldContain "в инвентаре"
                    player.inventory.getItem(type.ordinal) shouldBe ItemStack(materials[type.ordinal])
                }
                charges shouldBe LoomType.entries.map { it.price.toDouble() }
                val nextSlot = LoomType.entries.size
                select()
                buy()
                dismiss()
                flush()
                select()
                buy()
                player.inventory.setItem(nextSlot, ItemStack(Material.STONE))
                flush()
                player.inventory.getItem(nextSlot)?.type shouldBe Material.STONE
                select()
                buy()
                player.teleport(pos.clone().add(0.0, 0.0, 12.0))
                flush()
                click() shouldBe false
                player.teleport(pos.clone())
                select()
                buy()
                player.gameMode = GameMode.SPECTATOR
                flush()
                click() shouldBe false
                player.gameMode = GameMode.SURVIVAL
                select()
                buy()
                available = false
                flush()
                select()
                buy()
                body() shouldContain "недоступен"
                available = true
                select()
                buy()
                registered = false
                flush()
                select()
                buy()
                body() shouldContain "недоступен"
                registered = true
                balance = 1.0
                select()
                buy()
                flush()
                body() shouldContain "Не хватает"
                balance = 100_000.0
                for (i in nextSlot + 1..35) player.inventory.setItem(i, ItemStack(Material.STONE))
                select()
                buy()
                body() shouldContain "Освободи"
                player.inventory.clear(nextSlot + 1)
                select()
                buy()
                vendor.close()
                flush()
                click() shouldBe false
                charges.size shouldBe LoomType.entries.size
                player.inventory.getItem(nextSlot + 1) shouldBe null
            }
        }
    }
})
