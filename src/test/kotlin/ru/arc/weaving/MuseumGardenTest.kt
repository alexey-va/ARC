package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TranslatableComponent
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Slab
import org.bukkit.entity.ItemDisplay
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.UUID

class MuseumGardenTest : FunSpec({
    test("grow, take pollen, cross and cut once, without touching another visitor's berries") {
        val first = MuseumGardenCycle()
        val other = MuseumGardenCycle()
        var now = 123
        fun click(x: Int) {
            first.tick(now + 100) shouldBe false
            first.click(-13, now) shouldBe false
            first.click(if (x == -14) -12 else -14, now) shouldBe false
            first.click(x, now) shouldBe true
            first.click(x, now) shouldBe false
        }
        fun waitFor(next: GardenBeat) {
            now += first.beat.ticks
            first.tick(now - 1) shouldBe false
            first.click(-12, now - 1) shouldBe false
            first.click(-14, now - 1) shouldBe false
            first.tick(now) shouldBe true
            first.beat shouldBe next
        }
        first.beat.strawberry shouldBe GardenModel.STRAWBERRY_SHOOT
        click(-14)
        waitFor(GardenBeat.COLLECT)
        first.beat.strawberry shouldBe GardenModel.STRAWBERRY_FLOWER
        click(-12)
        waitFor(GardenBeat.POLLINATE)
        first.beat.tool shouldBe GardenTool.TAKE
        click(-14)
        waitFor(GardenBeat.TOUCH)
        first.beat.strawberry shouldBe GardenModel.STRAWBERRY_FLOWER
        waitFor(GardenBeat.RIPEN)
        waitFor(GardenBeat.HARVEST)
        first.beat.strawberry shouldBe GardenModel.STRAWBERRY_FRUIT
        first.beat.tool shouldBe GardenTool.READY
        click(-14)
        waitFor(GardenBeat.REGROW)
        first.beat.strawberry shouldBe GardenModel.STRAWBERRY_SHOOT
        waitFor(GardenBeat.LIFT)
        waitFor(GardenBeat.RESULT)
        first.beat.tool.model shouldBe GardenModel.SEED
        first.beat.blueberry shouldBe GardenModel.BLUE_BERRY
        other.beat shouldBe GardenBeat.GROW
        other.click(-14, now) shouldBe true
        waitFor(GardenBeat.GROW)
        other.beat shouldBe GardenBeat.FLOWER
        click(-14)
    }

    test("the two clickable boxes contain the rooted stems and only the active crop is outlined") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("rc_origin_spawn")
            val boxes = MuseumGardenBed.boxes(world)
            boxes.map { it.action } shouldBe listOf(-12, -14)
            val audience = SceneAudience.Private(UUID.randomUUID())
            val art = MuseumGardenArt()
            val seen = mutableSetOf<Int>()
            for (beat in GardenBeat.entries) {
                val frame = art.frame(world, audience, beat, workshopGold)
                frame.audience shouldBe audience
                val items = frame.parts.filterIsInstance<ScenePart.Item<String>>()
                items.size shouldBe 3
                for (part in items) {
                    part.itemTransform shouldBe ItemDisplay.ItemDisplayTransform.NONE
                    val stack = part.item()
                    stack.type shouldBe Material.PAPER
                    val model = stack.itemMeta.customModelDataComponent.floats.single().toInt()
                    seen.add(model)
                    if (part.key == "tool") {
                        model shouldBe beat.tool.model.cmd
                        continue
                    }
                    val at = part.pose.location()
                    val box = boxes.single { it.action == at.blockX }
                    val target = checkNotNull(box.nativeTarget)
                    box.planes.size shouldBe 6
                    target.location() shouldBe at.clone().subtract(.0, .5, .0)
                    target.location().y shouldBe 72.0625
                    target.location().z shouldBe -44.5
                    part.style.glowing shouldBe (beat.targetX == at.blockX)
                    // Outermost opaque leaf and tallest flower across all stages in the pack.
                    val blue = at.blockX == -12
                    (target.width >= if (blue) .984f else .847f) shouldBe true
                    (target.height >= if (blue) .875f else .569f) shouldBe true
                    model shouldBe if (blue) beat.blueberry.cmd else beat.strawberry.cmd
                }
                val label = frame.parts.filterIsInstance<ScenePart.Text<String>>().single()
                val icons = label.text.iterator(ComponentIteratorType.DEPTH_FIRST).asSequence()
                    .filterIsInstance<TranslatableComponent>().map { it.fallback() }.toList()
                icons shouldBe if (beat.targetX == null) emptyList() else listOf("ЛКМ", "ПКМ")
            }
            seen shouldBe setOf(16242, 16243, 16244, 16245, 16248, 16249, 16256, 16257)
        }
    }

    test("protect the loaded museum bay in both hands and leave ordinary plants and inventory alone") {
        MockBukkitTestRuntime.open().use { paper ->
            val world = paper.addSimpleWorld("rc_origin_spawn")
            val survival = paper.addSimpleWorld("survival")
            val player = paper.addPlayer("Gardener")
            val garden = MuseumGarden(paper.createSimplePlugin("Garden"), lazy { error("no rendering needed") })
            for (w in listOf(world, survival)) {
                w.loadChunk(-1, -3)
                for (x in -14..-12) {
                    w.getBlockAt(x, 72, -45).type = Material.GREEN_CARPET
                    w.getBlockAt(x, 72, -44).type = Material.STRIPPED_DARK_OAK_WOOD
                    val support = w.getBlockAt(x, 71, -45)
                    if (x == -13) support.type = Material.CHISELED_TUFF_BRICKS
                    else support.blockData = (Material.DARK_OAK_SLAB.createBlockData() as Slab).apply { type = Slab.Type.TOP }
                }
            }
            MuseumGardenBed.present(world) shouldBe true
            MuseumGardenBed.present(survival) shouldBe false
            player.inventory.setItemInMainHand(ItemStack(Material.WHEAT_SEEDS, 8))
            for (mode in listOf(GameMode.ADVENTURE, GameMode.CREATIVE)) {
                player.gameMode = mode
                for (x in -14..-12) for (y in 71..72) {
                    val base = world.getBlockAt(x, y, -45)
                    val attempt = BlockBreakEvent(base, player).also(garden::protect)
                    attempt.isCancelled shouldBe true
                    for (hand in listOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)) {
                        for (action in listOf(Action.RIGHT_CLICK_BLOCK, Action.LEFT_CLICK_BLOCK)) {
                            val hit = PlayerInteractEvent(player, action, null, base, BlockFace.UP, hand)
                            garden.use(hit)
                            hit.useInteractedBlock() shouldBe Event.Result.DENY
                            hit.useItemInHand() shouldBe Event.Result.DENY
                        }
                    }
                }
            }
            for (other in listOf(world.getBlockAt(-15, 72, -45), world.getBlockAt(-13, 72, -46),
                survival.getBlockAt(-14, 72, -45))) {
                BlockBreakEvent(other, player).also(garden::protect).isCancelled shouldBe false
                PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, other, BlockFace.UP, EquipmentSlot.HAND)
                    .also(garden::use).useInteractedBlock() shouldBe Event.Result.ALLOW
            }
            player.inventory.itemInMainHand shouldBe ItemStack(Material.WHEAT_SEEDS, 8)
            world.getBlockAt(-14, 72, -45).type = Material.AIR
            MuseumGardenBed.present(world) shouldBe false
            BlockBreakEvent(world.getBlockAt(-12, 72, -45), player).also(garden::protect).isCancelled shouldBe false
            garden.close()
        }
    }
})
