package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.william278.husksync.HuskSync
import net.william278.husksync.api.BukkitHuskSyncAPI
import net.william278.husksync.data.Data
import net.william278.husksync.data.Identifier
import net.william278.husksync.data.Serializer
import net.william278.husksync.user.BukkitUser
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.itemcatalog.FurnitureRecipe
import ru.arc.paper.testing.MockBukkitTestRuntime

class FurnitureSkillTest : FunSpec({
    fun order(product: WorkshopProduct, type: LoomType = LoomType.HOME): LoomPattern {
        val unit = FurnitureRecipe(product.slots, 1, null, product.machine, listOf(24, 2))
        return LoomPattern.available(mapOf(product.id to unit), type).single()
    }

    test("each milestone opens a real family, permissions and creative are independent from skill") {
        val recipes = listOf(
            "furnituresplus:red_wooden_chair", "gardenplus:rosier_oak", "furnituresplus:white_storage_furniture",
            "furnituresplus:red_wooden_sofa_left", "furnituresplus:cyan_lowtable", "gardenplus:windowpotside_oak_pink",
            "furnituresplus:iron_lamp", "gardenplus:banc_oak_droit", "furnituresplus:amethys_buffet_table", "royal:royal_table_1",
        )
        val thresholds = listOf(0, 4, 12, 24, 40, 60, 84, 112, 144, 180)
        for ((i, threshold) in thresholds.withIndex()) {
            val skill = FurnitureSkill(threshold)
            skill.level shouldBe i + 1
            skill.nextXp shouldBe thresholds.getOrNull(i + 1)
            skill.bonusPercent shouldBe listOf(0, 10, 15, 20, 25, 30, 35, 40, 45, 50)[i]
            recipes.filter { skill.canAssemble(it, false) } shouldBe recipes.take(i + 1)
            recipes.all { skill.canAssemble(it, true) } shouldBe true
            if (i > 0) FurnitureSkill(threshold - 1).canAssemble(recipes[i], false) shouldBe false
        }
        for (piece in listOf("left", "right", "middle", "corner", "single")) {
            FurnitureSkill.requiredLevel("furnituresplus:gray_wooden_sofa_$piece") shouldBe 6
        }
    }

    test("only base output earns experience, and a new level only affects later jobs") {
        val broad = order(WorkshopProduct.RED, LoomType.BROAD)
        val new = FurnitureSkill(3).completed(broad)
        new shouldBe FurnitureSkill(5)
        val red = order(WorkshopProduct.RED)
        // Eight at 10% and two at 15%. Five at 10% then four at 15% if already at seven XP.
        FurnitureSkill(4).batchesUntilBonus(red) shouldBe 10
        FurnitureSkill(7).batchesUntilBonus(red) shouldBe 9
        FurnitureSkill(180).batchesUntilBonus(red) shouldBe 2
        val next = FurnitureSkill(11, mapOf(red.id to 90))
        next.batchesUntilBonus(red) shouldBe 1
        red.quantity(next) shouldBe 2
        next.completed(red) shouldBe FurnitureSkill(12)
        val jacquard = order(WorkshopProduct.RED, LoomType.JACQUARD)
        var profile = FurnitureSkill()
        var delivered = 0
        repeat(60) {
            delivered += jacquard.quantity(profile)
            profile = profile.completed(jacquard)
        }
        profile.xp shouldBe 180
        delivered shouldBe 236
    }

    test("all ten materials have independent credit and respect the maximum across different batch sizes") {
        var skill = FurnitureSkill(180)
        val all = WorkshopProduct.entries.map { product -> order(product, checkNotNull(LoomType.byId(product.machine))) }
        for (pattern in all) {
            pattern.quantity(skill) shouldBe 1
            skill = skill.completed(pattern)
        }
        val saved = FurnitureSkills.encode(skill)
        FurnitureSkills.decode(saved) shouldBe skill
        for (pattern in all.reversed()) {
            pattern.quantity(skill) shouldBe 2
            skill = skill.completed(pattern)
        }
        skill shouldBe FurnitureSkill(180)
        val red = order(WorkshopProduct.RED, LoomType.JACQUARD)
        red.quantity(skill) shouldBe 4
        red.quantity(skill.completed(red)) shouldBe 5
        order(WorkshopProduct.AMETHYST, LoomType.JACQUARD).quantity(skill.completed(red)) shouldBe 4
        order(WorkshopProduct.BLUE, LoomType.BROAD).quantity(skill) shouldBe 3
    }

    test("a full bonus batch must fit at preview and exchange, with no extra charge for bonus items") {
        MockBukkitTestRuntime.open().use {
            val pattern = order(WorkshopProduct.RED)
            val skill = FurnitureSkill(180, mapOf(pattern.id to 50))
            val stock = arrayOf<ItemStack?>(ItemStack(Material.STRING, 25), ItemStack(Material.RED_DYE, 3), ItemStack(Material.PAPER, 63))
            val result = ItemStack(Material.PAPER)
            fun screen() = WorkshopDialogs.recipe(LoomType.HOME, pattern, stock, result, skill = skill) {}
            PlainTextComponentSerializer.plainText().serialize(screen().title).contains("Красная ткань × 2") shouldBe true
            screen().buttons.size shouldBe 0
            pattern.exchange(stock, result, skill = skill) shouldBe LoomPattern.Exchange.Full
            stock.map { it?.amount } shouldBe listOf(25, 3, 63)
            stock[2]!!.amount = 62
            screen().buttons.size shouldBe 1
            val exchange = pattern.exchange(stock, result, skill = skill) as LoomPattern.Exchange.Ready
            exchange.storage.map { it?.amount } shouldBe listOf(1, 1, 64)
            stock.map { it?.amount } shouldBe listOf(25, 3, 62)
            skill.remainder[pattern.id] shouldBe 50
        }
    }

    test("even a larger configured assembly quantity cannot multiply furniture or spend material credit") {
        MockBukkitTestRuntime.open().use {
            val unit = FurnitureRecipe(listOf("STICK") + List(8) { null }, 2, null, ASSEMBLY_ID)
            val bench = checkNotNull(AssemblyPattern.create("royal:royal_table_1", unit) { null })
            val skill = FurnitureSkill(178, mapOf(WorkshopProduct.PANEL.id to 90))
            val item = ItemStack(Material.PAPER)
            val ready = bench.exchange(arrayOf(ItemStack(Material.STICK)), item, skill = skill) as LoomPattern.Exchange.Ready
            ready.storage.single() shouldBe item
            skill.completed(bench) shouldBe skill.copy(xp = 180)
            skill.completed(bench).completed(bench) shouldBe skill.copy(xp = 180)
        }
    }

    test("local data belongs to the player and invalid or future data never becomes a new profile") {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.addPlayer("Weaver")
            val visitor = paper.addPlayer("Guest")
            val saved = FurnitureSkill(84, mapOf(WorkshopProduct.AMETHYST.id to 25))
            FurnitureSkills.save(owner, saved)
            FurnitureSkills.read(owner) shouldBe saved
            FurnitureSkills.read(visitor) shouldBe FurnitureSkill()
            val id = WorkshopProduct.RED.id
            for (raw in listOf("", "2|10", "1|-1", "1|181", "1|x", "1|4|abc=9", "1|4|$id=100", "1|4|$id=1|$id=2")) {
                FurnitureSkills.decode(raw) shouldBe null
            }
        }
    }

    test("a stale profile cannot issue an item and a failed exchange rolls back its skill change") {
        MockBukkitTestRuntime.open().use { paper ->
            val owner = paper.addPlayer("Weaver")
            val before = FurnitureSkill(11, mapOf(WorkshopProduct.PANEL.id to 90))
            val after = FurnitureSkill(12)
            FurnitureSkills.save(owner, before)
            var issued = 0
            FurnitureSkills.commit(owner, FurnitureSkill(), after) { issued++ } shouldBe false
            val failed = runCatching { FurnitureSkills.commit(owner, before, after) { error("exchange failed") } }
            failed.exceptionOrNull()?.message shouldBe "exchange failed"
            FurnitureSkills.read(owner) shouldBe before
            FurnitureSkills.commit(owner, before, after) { issued++ } shouldBe true
            FurnitureSkills.commit(owner, before, after) { issued++ } shouldBe false
            issued shouldBe 1
            FurnitureSkills.read(owner) shouldBe after
        }
    }

    test("a HuskSync snapshot moves skill with inventory and blocks access mid-transfer") {
        MockBukkitTestRuntime.open().use { paper ->
            val player = paper.addPlayer("Traveler")
            val plugin = paper.createSimplePlugin("HuskSync")
            val key = Identifier.from("arc", "furniture_skill")
            val api = mockk<BukkitHuskSyncAPI>()
            val user = mockk<BukkitUser>()
            val codec = slot<Serializer<Data>>()
            val custom = mutableMapOf<Identifier, Data>()
            every { api.registerDataSerializer<Data>(key, capture(codec)) } just Runs
            every { api.getUser(player) } returns user
            every { user.customDataStore } returns custom
            every { user.isLocked } returns false
            val spawn = SharedFurnitureSkills(plugin, api)
            spawn.read(player) shouldBe FurnitureSkill()
            val expected = FurnitureSkill(60, mapOf(WorkshopProduct.HINGE.id to 40))
            spawn.save(player, FurnitureSkills.encode(expected))
            val serialized = codec.captured.serialize(custom.getValue(key))
            custom.clear()
            val survival = SharedFurnitureSkills(plugin, api)
            every { user.isLocked } returns true
            survival.read(player) shouldBe null
            runCatching { survival.save(player, serialized) }.isFailure shouldBe true
            custom.isEmpty() shouldBe true
            codec.captured.deserialize(serialized).apply(user, mockk<HuskSync>())
            survival.read(player) shouldBe null
            every { user.isLocked } returns false
            survival.read(player) shouldBe expected
            codec.captured.deserialize("2|future").apply(user, mockk<HuskSync>())
            survival.read(player) shouldBe null
            codec.captured.serialize(custom.getValue(key)) shouldBe "2|future"
        }
    }
})
