package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import ru.arc.itemcatalog.filterFurnitureRecipes
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class CabinetTest : FunSpec({
    val xp = listOf(0, 4, 12, 24, 40, 60, 84, 112, 144, 180)

    test("all native designs use a visible bench and its real supplies, not fake ItemsAdder output IDs") {
        val pattern = mapOf("furnituresplus:red_wooden_chair" to Cabinet.TEA.recipe)
        val visible = pattern.keys + WorkshopProduct.entries.map { it.id } + ASSEMBLY_ID
        fun catalog(ids: Set<String>) = filterFurnitureRecipes(pattern, ids.toList(), includeCabinets = true)
        filterFurnitureRecipes(pattern, visible.toList()) shouldBe pattern
        catalog(visible).keys shouldBe pattern.keys + Cabinet.entries.map { it.id }
        catalog(visible - ASSEMBLY_ID) shouldBe emptyMap()
        catalog(visible - WorkshopProduct.HINGE.id) shouldBe emptyMap()
        catalog(visible - WorkshopProduct.RED.id).keys shouldBe setOf(
            Cabinet.ARCHIVE.id, Cabinet.RELIQUARY.id, Cabinet.HERBALIST.id, Cabinet.GRAMOPHONE.id,
            Cabinet.LIBRARY.id, Cabinet.CLOCK.id, Cabinet.ORGAN.id,
        ) + Cabinet.entries.filter { it.exhibit != null && WorkshopProduct.RED.id !in it.recipe.slots }.map { it.id }
        Cabinet.entries.size shouldBe 49
        Cabinet.entries.filter { it.exhibit == null }.map { it.level }.sorted() shouldBe listOf(2, 5, 6, 7, 8, 8, 9, 9, 10)
        for (c in Cabinet.entries) {
            val min = xp[c.level - 1]
            FurnitureSkill(min - 1).canAssemble(c.id, false) shouldBe false
            FurnitureSkill(min).canAssemble(c.id, false) shouldBe true
            FurnitureSkill().canAssemble(c.id, true) shouldBe true
        }
    }

    test("each complete job consumes the distinct materials exactly once, yields one empty kit and never eats another cabinet") {
        MockBukkitTestRuntime.open().use {
            val plain = PlainTextComponentSerializer.plainText()
            for (c in Cabinet.entries) {
                val kit = c.item()
                val meta = kit.itemMeta
                plain.serialize(meta.itemName()!!) shouldBe c.title
                meta.itemName()!!.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
                meta.lore()!!.first() shouldBe Component.empty()
                kit.type shouldBe Material.BARREL
                Cabinet.from(kit.clone()) shouldBe c
                Cabinet.from(ItemStack(Material.BARREL)) shouldBe null
                val order = checkNotNull(AssemblyPattern.create(c.id, c.recipe) { key ->
                    ItemStack(Material.PAPER).apply { editMeta { it.displayName(Component.text(key)) } }
                })
                val full = order.materials.map { it.sample.asQuantity(it.need) }.toTypedArray<ItemStack?>()
                val max = FurnitureSkill(180)
                val exchange = order.exchange(full, kit, skill = max) as LoomPattern.Exchange.Ready
                val result = exchange.storage.filterNotNull().single()
                Cabinet.from(result) shouldBe c
                result.amount shouldBe 1
                val barrel = full.indexOfFirst { it?.type == Material.BARREL }
                full[barrel] = kit
                order.exchange(full, kit) shouldBe LoomPattern.Exchange.Missing
                FurnitureSkill().completed(order).xp shouldBe 2
            }
        }
    }

    test("the placed identity is separate from the item and requires a complete owner and horizontal facing") {
        val id = UUID.randomUUID()
        for (design in Cabinet.entries) for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
            CabinetSite.decode("${design.id}|$id|$face") shouldBe CabinetSite(design, id, face)
        }
        for (broken in listOf("arc:none|$id|SOUTH", "arc:tea_cabinet|unknown|EAST", "arc:tea_cabinet|$id|UP",
            "arc:tea_cabinet|$id|EAST|extra", "arc:tea_cabinet")) CabinetSite.decode(broken) shouldBe null
    }

    test("the tabletop model covers exactly the placed parts and the clamp is always the last operation") {
        for (design in Cabinet.entries) {
            val parts = CabinetModel.parts(design, false)
            val plan = AssemblyPlan(design.id)
            val (miniature, placed) = plan.steps.flatMap { it.pieces }.partition { "emperor-miniature-" in it.key }
            miniature.size shouldBe if (design == Cabinet.THRONE) 4 else 0
            miniature.all { it.key.startsWith("fit/7/") } shouldBe true
            placed.size shouldBe parts.size
            placed.map { it.key.substringAfterLast('/') }.toSet() shouldBe parts.map { it.key }.toSet()
            plan.steps.size shouldBe if (design.exhibit == null && design.height == 4) 8 else 6
            val game = WorkshopMotion(LoomType.ASSEMBLY, 0, assemblyId = design.id)
            var tick = 0
            repeat(plan.steps.size) {
                game.touch(checkNotNull(game.target), tick) shouldBe WorkshopMotion.Sound.PUNCH
                tick += 8
                game.tick(tick)
            }
            game.finished shouldBe false
            game.touch(checkNotNull(game.target), tick) shouldBe WorkshopMotion.Sound.CLAMP
            game.tick(tick + 12)
            game.finished shouldBe true
        }
    }
})
