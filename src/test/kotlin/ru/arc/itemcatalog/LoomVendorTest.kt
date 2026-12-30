package ru.arc.itemcatalog

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.event.NPCRightClickEvent
import net.citizensnpcs.api.npc.MetadataStore
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.npc.NPCRegistry
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.milkbowl.vault.economy.Economy
import net.milkbowl.vault.economy.EconomyResponse
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.ServicePriority
import ru.arc.contracts.api.ArcContractsService
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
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
        shop.buttons.last().width shouldBe 418
        val shared = LoomShopDialogs.catalog(150_000L, submit = {}) { _, _ -> }
        shared.body shouldBe shop.body
        shared.buttons.map { it.id.value } shouldBe shop.buttons.map { it.id.value } + "loom_materials"
        shared.buttons.map { it.width } shouldBe List(8) { 208 }
        plain.serialize(shared.buttons.last().label) shouldContain "Сдать материалы"
        plain.serialize(shared.buttons.last().tooltip) shouldBe "Брёвна, доски, нити, шерсть и кожа"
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

    test("Makar defers the exact grant click and only a current nearby visitor can open material orders") {
        MockBukkitTestRuntime.open().use { paper ->
            val spawn = paper.addSimpleWorld("rc_origin_spawn")
            val buyer = paper.addPlayer("Weaver").also { it.teleport(spawn.spawnLocation) }
            val other = paper.addPlayer("Visitor").also { it.teleport(spawn.spawnLocation) }
            val merchant = paper.addPlayer("Makar").also { it.teleport(spawn.spawnLocation) }
            val marker = "arc-origin-contract-desk-click"
            var marked: Any? = null
            val data = mockk<MetadataStore> {
                every { set(marker, any()) } answers { marked = secondArg<Any>() }
                every { get<Any>(marker) } answers { marked }
                every { remove(marker) } answers { marked = null }
            }
            val makar = mockk<NPC> {
                every { id } returns 465
                every { entity } returns merchant
                every { isSpawned } returns true
                every { data() } returns data
            }
            var currentNpc: NPC = makar
            val registry = mockk<NPCRegistry> { every { getById(465) } answers { currentNpc } }
            var granted = false
            var legacy = false
            val service = mockk<ArcContractsService> {
                every { isAvailable } returns true
                every { canSubmit(any(), "furniture_orders") } answers {
                    if (legacy) throw AbstractMethodError("canSubmit")
                    granted
                }
            }
            paper.server.servicesManager.register(ArcContractsService::class.java, service,
                paper.createSimplePlugin("ArcContracts"), ServicePriority.Normal)
            val scheduler = TestTaskScheduler()
            val commands = mutableListOf<String>()
            paper.server.commandMap.register("fixture", object : Command("arc") {
                override fun execute(sender: CommandSender, label: String, args: Array<String>): Boolean {
                    sender shouldBe buyer
                    commands += (listOf(label) + args).joinToString(" ")
                    return true
                }
            })
            val payments = mockk<ItemPayments>(relaxed = true)
            val screens = mutableMapOf<Player, PaperDialogScreen>()
            val dismiss = mutableMapOf<Player, () -> Unit>()
            val vendor = LoomVendor(465, { error("A hand-in cannot issue an anchor") },
                payments = payments, tasks = LifecycleTaskScope(scheduler),
                begin = { dismiss.remove(it)?.invoke() },
                show = { player, screen, _, leave -> screens[player] = screen; dismiss[player] = leave })
            fun click(player: Player = buyer) = NPCRightClickEvent(makar, player).also(vendor::onClick)
            fun context(who: Player) = mockk<PaperDialogClickContext> { every { player } returns who }
            fun visit() = click().let { event ->
                event.isCancelled shouldBe false
                event.isDelayedCancellation shouldBe true
                (marked === event) shouldBe true
                scheduler.tick()
                marked shouldBe null
                screens.getValue(buyer).buttons.single { it.id.value == "loom_materials" }
            }
            mockkStatic(CitizensAPI::class)
            try {
                every { CitizensAPI.getNPCRegistry() } returns registry
                click().isCancelled shouldBe true
                screens.getValue(buyer).buttons.size shouldBe 7
                legacy = true
                click().isCancelled shouldBe true
                screens.getValue(buyer).buttons.size shouldBe 7
                legacy = false
                granted = true
                currentNpc = mockk()
                click().isCancelled shouldBe true
                screens.getValue(buyer).buttons.size shouldBe 7
                currentNpc = makar
                screens.clear()
                val cancelled = click()
                screens.isEmpty() shouldBe true
                cancelled.isCancelled = true
                scheduler.tick()
                marked shouldBe null
                screens.isEmpty() shouldBe true

                click(buyer)
                val second = click(other)
                (marked === second) shouldBe true
                scheduler.tick()
                marked shouldBe null
                screens.values.map { it.buttons.size } shouldBe listOf(8, 8)
                val first = screens.getValue(buyer).buttons.last()
                first.onClick.handle(context(other))
                commands.isEmpty() shouldBe true
                granted = false
                first.onClick.handle(context(buyer))
                screens.getValue(buyer).buttons.size shouldBe 7
                granted = true
                first.onClick.handle(context(buyer))
                val stale = visit()
                screens.getValue(buyer).buttons.first().onClick.handle(context(buyer))
                stale.onClick.handle(context(buyer))
                screens.getValue(buyer).id shouldBe "loom.detail"
                val distant = visit()
                buyer.teleport(spawn.spawnLocation.clone().add(7.0, 0.0, 0.0))
                distant.onClick.handle(context(buyer))
                buyer.teleport(spawn.spawnLocation)
                distant.onClick.handle(context(buyer))
                commands.isEmpty() shouldBe true
                val live = visit()
                repeat(2) { live.onClick.handle(context(buyer)) }
                commands shouldBe listOf("arc contracts open furniture_orders")
                verify(exactly = 0) { payments.submit(any(), any(), any(), any()) }
                screens.clear()
                click()
                vendor.close()
                marked shouldBe null
                scheduler.tick()
                screens.isEmpty() shouldBe true
            } finally {
                vendor.close()
                unmockkStatic(CitizensAPI::class)
                scheduler.close()
            }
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
                tasks = LifecycleTaskScope(TestTaskScheduler()),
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
