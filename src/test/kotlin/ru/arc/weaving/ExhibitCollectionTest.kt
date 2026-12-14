package ru.arc.weaving

import com.google.gson.Gson
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Vector
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.io.File

class ExhibitCollectionTest : FunSpec({
    val all = Cabinet.entries.filter { it.exhibit != null }
    test("forty independent mechanisms, fitting instructions, recipes and stable, bounded previews") {
        all.map { it.number } shouldBe (1..40).toList()
        Cabinet.entries.map { it.id }.distinct().size shouldBe 49
        all.map { it.recipe.slots.filterNotNull().sorted() }.distinct().size shouldBe 40
        val preview = all.map { design ->
            val plan = checkNotNull(design.exhibit)
            val prototype = checkNotNull(design.prototype)
            check(plan.create() !== prototype)
            plan.width shouldBe design.radius * 2 + 1
            check(plan.width in listOf(1, 3, 5, 7) && plan.height in 2..5)
            val art = ExhibitFrame().also(prototype::draw)
            val parts = CabinetModel.parts(design, false)
            val pedestal = CabinetModel.parts(design, false, includeExhibit = false)
            parts.size shouldBe pedestal.size + art.boxes.size
            check(art.items.isEmpty() && art.boxes.size in 20..165) { "$design has ${art.boxes.size} blocks" }
            val keys = art.boxes.map { it.key } + art.labels.map { it.key }
            keys.distinct().size shouldBe keys.size
            check(prototype.hint.isNotBlank())
            for (p in parts) {
                check(p.material != Material.AIR && p.ticks in 0..59) { "$design $p" }
                check(p.transform(BlockFace.NORTH).translation.isFinite)
            }
            mapOf("id" to design.number, "title" to design.title, "level" to design.level, "hint" to prototype.hint,
                "ingredients" to design.recipe.slots.filterNotNull(), "parts" to parts, "texts" to art.labels.map {
                    mapOf("key" to it.key, "text" to it.text, "color" to it.color, "scale" to it.pos.width,
                        "x" to it.pos.x, "y" to it.pos.y, "z" to it.pos.z)
                })
        }
        System.getenv("ARC_EXHIBIT_PREVIEW")?.let { File(it).writeText(Gson().toJson(preview)) }
    }

    test("ray selects the photographed button and the horizontal board independently") {
        val eye = Vector(.8, 1.7, 2.2)
        val ray = Vector(-.6, -.5, -2.0).normalize()
        val p = projectExhibit(eye, ray, .52, 1.2, 1.5, 3.0, null)
        check(p.distance(Vector(.2, 1.28, .2)) < .00001)
        val tilted = projectExhibit(eye, ray, -.11, null, 1.5, 3.0, null)
        check(kotlin.math.abs(tilted.z + .11) < .00001)
        projectExhibit(eye, ray, .52, 1.2, 1.5, 3.0, -10).x shouldBe -.76
    }

    test("private metadata never reaches display packets and products cannot fall back to a station") {
        MockBukkitTestRuntime.open().use {
            for (design in all) {
                for (p in CabinetModel.parts(design, false)) check(p.material.isBlock) { "$design/$p" }
            }
            val secret = NamespacedKey("arc", "private_example")
            val original = ItemStack(Material.WRITTEN_BOOK).apply {
                editMeta { meta ->
                    meta.displayName(Component.text("private"))
                    meta.persistentDataContainer.set(secret, PersistentDataType.STRING, "private")
                }
            }
            val picture = displayCopy(original)
            picture.type shouldBe original.type
            picture.persistentDataContainer.has(secret) shouldBe false
            picture.itemMeta.hasDisplayName() shouldBe false
            original.persistentDataContainer.has(secret) shouldBe true
            ExhibitProduct.create("x".repeat(1025), "Ваза") shouldBe null
            ExhibitProduct.create("", "Ваза") shouldBe null
            ExhibitProduct.create("x", "§cВаза") shouldBe null
            all.count { it.makesProducts } shouldBe 9
            val product = checkNotNull(ExhibitProduct.create("1|2|3", "Ваза"))
            for (design in all.filter { it.makesProducts }) {
                val kit = design.item(product).clone()
                Cabinet.from(kit) shouldBe design
                ExhibitProduct.read(kit.persistentDataContainer) shouldBe product
                ExhibitProduct.marked(design.item().persistentDataContainer) shouldBe false
            }
        }
    }
})
