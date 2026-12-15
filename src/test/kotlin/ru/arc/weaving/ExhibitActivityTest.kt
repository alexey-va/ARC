package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class ExhibitActivityTest : FunSpec({
    test("a nearby piano is heard every four ticks despite 120 remote machines, negative chunks and two viewers") {
        val world = UUID.randomUUID()
        val audience = ExhibitAudience<Int>()
        repeat(120) { audience.attach(it, world, it * 6 + 100, 70, 0) }
        audience.attach(120, world, -17, 70, -17)
        audience.attach(121, UUID.randomUUID(), -17, 70, -17)
        audience.attach(122, world, -17, 90, -17)
        val score = SalonScore(24)
        score.load("0,1;4,2;8,3;12,4")
        score.start(0) shouldBe true
        val heard = mutableListOf<Int>()
        repeat(4) { round ->
            repeat(2) { audience.observe(world, -5.0, 71.0, -16.5) }
            audience.schedule() shouldBe emptyList()
            repeat(4) { phase ->
                audience.visit { id ->
                    id shouldBe 120
                    score.advance(4L * round + phase) { heard += it }
                }
            }
        }
        heard shouldBe listOf(1, 2, 3, 4)
        audience.schedule() shouldBe listOf(120)
        audience.schedule() shouldBe emptyList()
        audience.touched(120)
        audience.schedule() shouldBe listOf(120)
        audience.detach(120)
        audience.observe(world, -16.5, 71.0, -16.5)
        audience.schedule()
        audience.visit { error("Detached scene") }
    }

    test("a dense hall advances fairly and never spikes beyond the per-tick limit") {
        val world = UUID.randomUUID()
        val audience = ExhibitAudience<Int>()
        repeat(221) { audience.attach(it, world, 0, 65, 0) }
        val visits = IntArray(221)
        repeat(7) {
            audience.observe(world, .5, 66.0, .5)
            audience.schedule()
            repeat(4) {
                var count = 0
                audience.visit { id -> visits[id]++; count++ }
                count shouldBe 32
            }
        }
        visits.min() shouldBe 4
        visits.max() shouldBe 5
    }

    test("moving preserves design-specific recordings and models but never passwords, permissions or ownership") {
        MockBukkitTestRuntime.open().use {
            val source = ItemStack(Material.BARREL).itemMeta.persistentDataContainer
            fun set(field: String, value: String) = source.set(exhibitKey(field), PersistentDataType.STRING, value)
            set("performance", "0,6;0,18;16,22")
            set("model", "1,1,1,\"")
            set("spines", "012")
            set("dish1", "CAKE.1")
            set("tray1", "BREAD.2")
            set("vows", "anonymous")
            set("chronicle", "private")
            val piano = Cabinet.DUET.item()
            piano.editMeta { ExhibitSettings.copy(Cabinet.DUET, source, it.persistentDataContainer) }
            val restored = ItemStack(Material.BARREL).itemMeta.persistentDataContainer
            ExhibitSettings.copy(Cabinet.DUET, piano.clone().persistentDataContainer, restored)
            restored.keys shouldBe setOf(exhibitKey("performance"))
            restored.get(exhibitKey("performance"), PersistentDataType.STRING) shouldBe "0,6;0,18;16,22"
            ExhibitSettings.resetWarning(Cabinet.DUET, restored, true) shouldBe null
            check(ExhibitSettings.resetWarning(Cabinet.DUET, restored, false) != null)
            for (design in listOf(Cabinet.SECRET_PASSAGE, Cabinet.CHRONICLER, Cabinet.OATHS)) {
                check(ExhibitSettings.resetWarning(design, source, true) != null)
            }
            val model = ItemStack(Material.BARREL).itemMeta.persistentDataContainer
            ExhibitSettings.copy(Cabinet.DIORAMA, source, model)
            model.keys shouldBe setOf(exhibitKey("model"))
            check(ShowShell.decode(model.get(exhibitKey("model"), PersistentDataType.STRING)) != null)
            for (design in Cabinet.entries.filter(Cabinet::makesProducts)) {
                val parts = CabinetModel.productBase(design)
                check(parts.none { "drawer" in it.key || "pull" in it.key })
                check(parts.none { it.key == "case" || it.key == "seal" })
                if (design in setOf(Cabinet.POTTERY, Cabinet.LATHE, Cabinet.MARQUETRY, Cabinet.DRAFTING)) {
                    check(parts.isEmpty())
                } else {
                    check(parts.any { it.y - it.height / 2 <= .005 })
                }
            }
        }
    }
})
