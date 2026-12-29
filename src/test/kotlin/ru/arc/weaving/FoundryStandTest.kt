package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.lang.classfile.ClassFile
import java.lang.classfile.constantpool.MemberRefEntry

class FoundryStandTest : FunSpec({
    test("calls into Rebar and Pylon never require a shared Kotlin class loader") {
        val calls = listOf("FoundryMachines", "FoundryMachines\$Companion", "FoundryReload").flatMap { name ->
            val bytes = checkNotNull(FoundryStand::class.java.getResourceAsStream("$name.class")).use { it.readBytes() }
            ClassFile.of().parse(bytes).constantPool().filterIsInstance<MemberRefEntry>()
                .filter { it.owner().asInternalName().startsWith("io/github/pylonmc/") }
        }
        calls.any { it.owner().asInternalName().endsWith("BlockCreateContext\$PluginGenerate") } shouldBe true
        calls.filter { "Lkotlin/" in it.type().stringValue() } shouldBe emptyList()
    }

    test("only the surveyed eleven supports arm the three machine cells in the museum") {
        MockBukkitTestRuntime.open().use { paper ->
            val w = paper.addSimpleWorld("rc_origin_spawn")
            val other = paper.addSimpleWorld("vanilla")
            w.loadChunk(-1, -4)
            FoundryStand.present(w) shouldBe false
            val cells = (-13..-11).flatMap { x ->
                (-55..-51).filter { z -> x == -11 || z in -54..-52 }.map { z -> x to z }
            }
            cells.size shouldBe 11
            for ((x, z) in cells) {
                val type = if (z in setOf(-52, -54)) Material.CHISELED_TUFF_BRICKS else Material.WAXED_CHISELED_COPPER
                w.getBlockAt(x, 71, z).type = type
                other.getBlockAt(x, 71, z).type = type
            }
            FoundryStand.present(w) shouldBe true
            FoundryStand.present(other) shouldBe false
            for (x in -14..-10) for (y in 70..73) for (z in -56..-50) {
                val expected = (y == 71 && (x to z) in cells) ||
                    (y == 72 && x == -11 && z in setOf(-55, -53, -51))
                FoundryStand.at(w.getBlockAt(x, y, z)) shouldBe expected
                FoundryStand.at(other.getBlockAt(x, y, z)) shouldBe false
            }
            val player = paper.addPlayer("Visitor")
            val foundry = MuseumFoundry(paper.createSimplePlugin("Foundry"), lazy { error("no rendering") }, mutableMapOf())
            fun click(x: Int, z: Int, hand: EquipmentSlot) = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK,
                null, w.getBlockAt(x, 72, z), BlockFace.EAST, hand).also { foundry.use(it) }
            for (hand in listOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) {
                for (z in listOf(-55, -53, -51)) {
                    val event = click(-11, z, hand)
                    event.useInteractedBlock() shouldBe Event.Result.DENY
                    event.useItemInHand() shouldBe Event.Result.DENY
                }
            }
            click(-12, -53, EquipmentSlot.HAND).useInteractedBlock() shouldBe Event.Result.ALLOW
            w.getBlockAt(-13, 71, -52).type = Material.AIR
            FoundryStand.present(w) shouldBe false
            click(-11, -53, EquipmentSlot.HAND).useInteractedBlock() shouldBe Event.Result.ALLOW
            foundry.close()
        }
    }
})
