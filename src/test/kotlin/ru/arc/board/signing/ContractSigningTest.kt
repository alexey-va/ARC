package ru.arc.board.signing

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Input
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Shelf
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.util.BoundingBox
import org.bukkit.util.Vector
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.core.Tasks
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.ui.ControlIcons
import java.util.concurrent.CompletableFuture
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val signingSample = SigningSheet(
    "GrocerMC_1234567", "Marina_Zakharova",
    "Построить каменный мост через реку у мельницы. Поставить два фонаря на каждом берегу, " +
        "сделать настил из тёмного дуба и перила из дуба и ели.",
    "1 000 000", "999 999", "30 дней с подписания", true,
)

private class SigningFixture(val paper: MockBukkitTestRuntime) {
    val clock = TestTaskScheduler()
    var jump = false
    var sneak = false
    var stepBack = 0.0
    var supported = true
    var clear = true
    private var target: Vector? = null
    private val input = mockk<Input>(relaxed = true) {
        every { isJump } answers { jump }
        every { isSneak } answers { sneak }
    }
    val player = object : PlayerMock(paper.server, "Reader") {
        override fun getCurrentInput() = input
        override fun getEyeLocation() = super.getEyeLocation().add(0.0, 0.0, stepBack).apply {
            target?.let { direction = it.clone().subtract(toVector()) }
        }
    }
    val block = player.world.getBlockAt(4, 79, 4).apply { type = Material.STONE }
    private val top = BoundingBox(4.0, 79.0, 4.0, 5.0, 80.0, 5.0)
    val page = requireNotNull(ParchmentPlacement.fit(top, 0f, listOf(top)))
    val table = mockk<SigningTable> {
        every { find(player, block) } returns page
        every { supported(player, page) } answers { this@SigningFixture.supported }
        every { sees(player, any()) } answers { clear }
        every { valid(player, page) } answers { this@SigningFixture.supported && clear }
    }
    private val displays = mockk<PaperPacketDisplays>(relaxed = true)
    val edge = mockk<PacketBlockDisplay>(relaxed = true) { every { isValid } returns true }
    val words = mockk<PacketTextDisplay>(relaxed = true) { every { isValid } returns true }
    private val quill = mockk<PacketItemDisplay>(relaxed = true) { every { isValid } returns true }

    init {
        paper.server.addPlayer(player)
        player.teleport(Location(player.world, 4.5, 80.0, 4.5, 0f, 90f))
        every { displays.spawnBlock(any(), any()) } returns edge
        every { displays.spawnText(any(), any()) } returns words
        every { displays.spawnItem(any(), any()) } returns quill
    }

    val scene by lazy { ContractSigningScene(paper.createSimplePlugin("SigningTableTest"), table, lazyOf(displays)) }

    fun aim(customer: Boolean?) {
        target = customer?.let {
            page.anchor(null).toVector().add(Vector(-ContractParchment.signatureX(it),
                ContractParchment.TARGET_DEPTH, -ContractParchment.SIGN_Y).multiply(page.pixel))
        }
    }

    fun click(action: Action, hand: EquipmentSlot = EquipmentSlot.HAND, denied: Boolean = false): PlayerInteractEvent {
        val surface = if (action == Action.LEFT_CLICK_AIR || action == Action.RIGHT_CLICK_AIR) null else block
        return paper.callEvent(PlayerInteractEvent(player, action, null, surface, BlockFace.UP, hand).apply {
            if (denied) setUseInteractedBlock(Event.Result.DENY)
        })
    }
}

private fun withSigningScene(test: SigningFixture.() -> Unit) {
    MockBukkitTestRuntime.open().use { paper ->
        val fixture = SigningFixture(paper)
        Tasks.withScheduler(fixture.clock) { fixture.scene.use { fixture.test() } }
    }
}

class ContractSigningTest : StringSpec({
    "a signature stays fixed through steps, turns and crouching on every cardinal table edge" {
        val table = BoundingBox(0.0, .5, 0.0, 1.0, 1.0, 1.0)
        for (yaw in listOf(-102f, 20f, 92f, 210f)) for (customer in listOf(true, false)) {
            val page = requireNotNull(ParchmentPlacement.fit(table, yaw, listOf(table)))
            val at = page.anchor(null)
            val angle = Math.toRadians(at.yaw.toDouble() - 180)
            val near = Vector(sin(angle), 0.0, -cos(angle))
            val right = Vector(-cos(angle), 0.0, -sin(angle))
            val center = at.toVector()
            fun ray(height: Double, offset: Double, y: Double = 0.0, x: Double = 0.0): Location {
                val pos = center.clone().add(near.clone().multiply(.88)).add(right.clone().multiply(offset)).setY(height)
                val target = center.clone().add(near.clone().multiply((ContractParchment.SIGN_Y + y) * page.pixel))
                    .add(right.clone().multiply((x + ContractParchment.signatureX(customer)) * page.pixel)).setY(at.y + ContractParchment.TARGET_DEPTH * page.pixel)
                return Location(null, pos.x, pos.y, pos.z).setDirection(target.subtract(pos))
            }
            fun aim(eye: Location) = page.aim(eye, customer)?.takeUnless { it.blockedByRoller }
            at.pitch shouldBe -90f
            val standing = ray(1.62, 0.0)
            (aim(standing) != null) shouldBe true
            page.aim(standing, !customer) shouldBe null
            aim(standing.clone().subtract(0.0, .35, 0.0)) shouldBe null
            aim(standing.clone().apply { this.yaw += 180f }) shouldBe null
            for (height in listOf(1.27, 1.62, 2.12)) for (offset in listOf(-.24, 0.0, .26)) {
                (aim(ray(height, offset)) != null) shouldBe true
                for (sign in listOf(-1, 1)) {
                    (aim(ray(height, offset, sign * 8.4)) != null) shouldBe true
                    aim(ray(height, offset, sign * 8.6)) shouldBe null
                    aim(ray(height, offset, x = sign * 42.1)) shouldBe null
                }
                page.anchor(null) shouldBe at
            }
            page.closeEnough(standing.clone().add(4.0, 0.0, 0.0)) shouldBe false
            aim(ray(.95, 0.0)) shouldBe null
            aim(ray(1.05, 0.0)) shouldBe null
        }
    }

    "even the outside board finds the widest supported desk, and both fields remain reachable after stepping or crouching" {
        for ((width, depth, expected) in listOf(Triple(2, 1, 1.26), Triple(2, 2, 1.88), Triple(3, 2, 2.5))) {
            val table = (0 until width).flatMap { x -> (0 until depth).map { z ->
                BoundingBox(x.toDouble(), .5, z.toDouble(), x + 1.0, 1.0, z + 1.0)
            } }
            for (top in table) {
                val page = requireNotNull(ParchmentPlacement.fit(top, 0f, table))
                (abs(page.pixel * ContractParchment.WIDTH - expected) < 1e-6) shouldBe true
                val at = page.anchor(null)
                at.x shouldBe width / 2.0
                at.z shouldBe depth / 2.0
                for (height in listOf(1.62, 1.27)) for (step in listOf(0.0, .22)) for (customer in listOf(true, false)) {
                    val eye = Location(null, at.x + step, height, -.30 - step)
                    val target = at.toVector().add(Vector(-ContractParchment.signatureX(customer),
                        ContractParchment.TARGET_DEPTH, -ContractParchment.SIGN_Y).multiply(page.pixel))
                    eye.direction = target.subtract(eye.toVector())
                    page.aim(eye, customer)?.blockedByRoller shouldBe false
                    page.aim(eye, !customer) shouldBe null
                }
            }
        }
    }

    "crouching 0.75 from a 3 by 2 desk clears the crown, but a real obstruction never signs" {
        val table = (0..2).flatMap { x -> (0..1).map { z ->
            BoundingBox(x.toDouble(), 101.5, z.toDouble(), x + 1.0, 102.0, z + 1.0)
        } }
        val page = requireNotNull(ParchmentPlacement.fit(table.first(), 0f, table))
        for (customer in listOf(true, false)) {
            val target = Vector(if (customer) 2.01937 else .98063, 102.01232, .45423)
            fun eye(height: Double, distance: Double = .75) = Location(null, 1.5, height, -distance).apply {
                direction = target.clone().subtract(toVector())
            }
            val standing = eye(102.62)
            val crouched = eye(102.27)
            page.aim(standing, customer)?.blockedByRoller shouldBe false
            page.aim(standing.clone().subtract(0.0, .35, 0.0), customer) shouldBe null
            page.aim(crouched, !customer) shouldBe null
            val hit = requireNotNull(page.aim(crouched, customer))
            hit.blockedByRoller shouldBe false
            (hit.point.distance(target) < .0001) shouldBe true
            val hidden = requireNotNull(page.aim(eye(102.27, .90), customer))
            hidden.blockedByRoller shouldBe true
            page.aim(eye(102.15), customer)?.blockedByRoller shouldBe true
            page.aim(eye(102.27, .90), !customer) shouldBe null
            SigningPhase.READ.aimHint(true) shouldBe "Подойдите ближе к столу"
            for (phase in SigningPhase.entries) phase.aimHint(false) shouldBe phase.instruction
        }
    }

    "an oak shelf supports a wall charter on all four sides with a matching aim plane for both signers" {
        for ((turn, face) in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST).withIndex()) {
            fun rotate(point: Vector): Vector {
                var result = point
                repeat(turn) { result = Vector(11.0 - result.z, result.y, result.x - 10.0) }
                return result
            }
            val boxes = oakShelf().map { BoundingBox.of(rotate(it.min), rotate(it.max)) }
            val point = rotate(Vector(10.5, 102.0, .750822))
            val top = boxes.single { it.contains(point.clone().subtract(Vector(0.0, .001, 0.0))) }
            val page = requireNotNull(ParchmentPlacement.fitShelf(top, face, boxes))
            val at = page.anchor(null)
            val pixel = .94 / ContractParchment.WIDTH
            page.pixel shouldBe pixel
            at.pitch shouldBe 0f
            (at.direction.distance(face.direction) < 1e-6) shouldBe true
            val center = rotate(Vector(10.5, 102.0 + ContractParchment.DEPTH * pixel / 2, 1.0))
            (at.toVector().distance(center) < 1e-6) shouldBe true
            val roll = ContractParchment.rollers.getValue(1).single { it.key == "roll1" } as ParchmentPart.Roller
            (abs(at.y - (roll.y + roll.h / 2) * pixel - top.maxY) < 1e-6) shouldBe true
            for (sample in page.samples()) {
                (abs(sample.subtract(center).dot(face.direction) - .002) < 1e-6) shouldBe true
            }
            for (customer in listOf(true, false)) {
                val target = rotate(Vector(10.5 - ContractParchment.signatureX(customer) * pixel,
                    at.y - ContractParchment.SIGN_Y * pixel, 1 - ContractParchment.TARGET_DEPTH * pixel))
                fun eye(height: Double, z: Double = .15): Location {
                    val pos = rotate(Vector(10.5, height, z))
                    return Location(null, pos.x, pos.y, pos.z).setDirection(target.clone().subtract(pos))
                }
                val standing = eye(102.62)
                val crouched = eye(102.27)
                val hit = requireNotNull(page.aim(crouched, customer))
                hit.blockedByRoller shouldBe false
                (hit.point.distance(target) < .00001) shouldBe true
                page.aim(crouched, !customer) shouldBe null
                page.aim(standing.clone().subtract(0.0, .35, 0.0), customer) shouldBe null
                page.aim(eye(102.62, 1.5), customer) shouldBe null
                page.aim(eye(102.62, -3.0), customer) shouldBe null
                page.aim(standing, customer)?.blockedByRoller shouldBe false
                page.anchor(null) shouldBe at
            }
        }
    }

    "a wall charter requires the complete sill and uninterrupted backing without foreign obstacles" {
        val boxes = oakShelf()
        val top = boxes.first()
        fun fit(scene: List<BoundingBox>) = ParchmentPlacement.fitShelf(top, BlockFace.NORTH, scene)
        ParchmentPlacement.fit(top, 0f, boxes) shouldBe null
        val page = requireNotNull(fit(boxes))
        val wall = boxes[2]
        val gap = listOf(BoundingBox(10.0, 102.0, 1.0, 10.48, 103.0, 2.0),
            BoundingBox(10.52, 102.0, 1.0, 11.0, 103.0, 2.0))
        val obstruction = BoundingBox(10.48, 102.1, .95, 10.52, 102.6, 1.0)
        for (invalid in listOf(boxes.take(2), boxes.drop(2), boxes - boxes[1], boxes - wall + gap,
                boxes - wall + wall.clone().shift(0.0, 0.0, .01), boxes + obstruction)) {
            page.supported(invalid) shouldBe false
            fit(invalid) shouldBe null
        }
        page.supported(boxes) shouldBe true
        fit(boxes)?.anchor(null) shouldBe page.anchor(null)
        ParchmentPlacement.fitShelf(top, BlockFace.SOUTH, boxes) shouldBe null
        ParchmentPlacement.fitShelf(top, BlockFace.UP, boxes) shouldBe null
    }

    "replacing either support with an identical shape invalidates the displayed shelf charter" {
        val boxes = oakShelf()
        val shelf = mockk<Shelf> { every { facing } returns BlockFace.NORTH }
        val wall = mockk<BlockData>()
        val foot = mockk<Block> { every { blockData } returns shelf }
        val back = mockk<Block> {
            every { blockData } returns wall
            every { isEmpty } returns false
            every { collisionShape.boundingBoxes } returns listOf(boxes[2])
        }
        val air = mockk<Block> {
            every { blockData } returns mockk<BlockData>()
            every { isEmpty } returns true
        }
        val world = mockk<World> {
            every { maxHeight } returns 320
            every { getBlockAt(any<Location>()) } answers {
                val at = firstArg<Location>()
                when {
                    at.blockX != 10 -> air
                    at.blockY == 101 && at.blockZ == 0 -> foot
                    at.blockY == 102 && at.blockZ == 1 -> back
                    else -> air
                }
            }
        }
        val page = requireNotNull(ParchmentPlacement.fitShelf(boxes.first(), BlockFace.NORTH, boxes, world))
        page.unchanged() shouldBe true
        every { foot.blockData } returns mockk<Shelf>()
        page.unchanged() shouldBe false
        every { foot.blockData } returns shelf
        every { back.blockData } returns mockk<BlockData>()
        page.unchanged() shouldBe false
        every { back.isEmpty } returns true
        ParchmentPlacement.fitShelf(boxes.first(), BlockFace.NORTH, boxes, world) shouldBe null
    }

    "a wall charter grows over adjacent shelves but never spans a missing shelf or wall row" {
        for ((count, width) in listOf(1 to .94, 2 to 1.88, 3 to 2.50)) {
            val row = (0 until count).map { x -> oakShelf().map { it.clone().shift(x.toDouble(), 0.0, 0.0) } }
            val boxes = row.flatten()
            for (selected in row) {
                val page = requireNotNull(ParchmentPlacement.fitShelf(selected[1], BlockFace.NORTH, boxes))
                page.pixel shouldBe width / ContractParchment.WIDTH
                page.anchor(null).x shouldBe 10.0 + count / 2.0
                page.supported(boxes - row[count / 2][1]) shouldBe false
                page.supported(boxes - row[count / 2][2]) shouldBe false
                if (count > 1) page.supported(boxes - row[count / 2][3]) shouldBe false
            }
        }
    }

    "the backing, rollers and GUI feather touch their measured planes on slabs and a shallow shelf" {
        val wall = BoundingBox(0.0, 0.0, .5, 1.0, 2.0, 1.0)
        val shelf = BoundingBox(0.0, .5, 0.0, 1.0, 1.0, .5)
        for (top in listOf(shelf, BoundingBox(0.0, .5, 0.0, 1.0, 1.0, 1.0),
                BoundingBox(0.0, 0.0, 0.0, 1.0, .5, 1.0))) {
            val boxes = if (top == shelf) listOf(top, wall) else listOf(top)
            val placement = requireNotNull(ParchmentPlacement.fit(top, 0f, boxes))
            val at = placement.anchor(null)
            at.y shouldBe top.maxY
            (at.z + placement.pixel * ContractParchment.DEPTH / 2 <= top.maxZ - .02) shouldBe true
            val page = ContractParchment(signingSample)
            for (part in page.body.filterIsInstance<ParchmentPart.Roller>()) {
                (abs((part.z - part.d / 2) * placement.pixel) < 1e-4) shouldBe true
            }
            for (phase in listOf(SigningPhase.READ, SigningPhase.SUCCESS)) {
                val quill = page.controls(phase, 4).filterIsInstance<ParchmentPart.Quill>().single()
                val surface = if (phase == SigningPhase.READ) ContractParchment.TARGET_DEPTH else 1.8
                (abs((quill.z - ContractParchment.QUILL_SIZE / 32 - surface) * placement.pixel) < 1e-4) shouldBe true
            }
        }
    }

    "a seam is supported, a missing top, a gap, a lid or an overhang invalidates the whole sheet" {
        val table = (-1..1).map { BoundingBox(it.toDouble(), .5, 0.0, it + 1.0, 1.0, 1.0) }
        val page = requireNotNull(ParchmentPlacement.fit(table[1], 0f, table))
        page.supported(table) shouldBe true
        page.supported(table.drop(1)) shouldBe false
        page.supported(table - table[1]) shouldBe false
        page.supported(emptyList()) shouldBe false
        val overhang = BoundingBox(.3, 1.01, .3, .7, 1.4, .7)
        page.supported(table + overhang) shouldBe false
        ParchmentPlacement.fit(table[1], 0f, table + overhang) shouldBe null
        ParchmentPlacement.fit(table[1], 0f, emptyList()) shouldBe null
        val thin = BoundingBox(.42, 0.0, 0.0, .58, 1.0, 1.0)
        ParchmentPlacement.fit(thin, 0f, listOf(thin)) shouldBe null
        val closed = BoundingBox(0.0, 1.0, 0.0, 1.0, 1.3, 1.0)
        ParchmentPlacement.fit(table[1], 0f, table + closed) shouldBe null
    }

    "table selection survives crouching, jumping and attacks until an explicit return or timeout" {
        MockBukkitTestRuntime.open().use { paper ->
            val clock = TestTaskScheduler()
            Tasks.withScheduler(clock) {
                var sneak = false
                var jump = false
                var sprint = false
                val input = object : Input {
                    override fun isSneak() = sneak
                    override fun isForward() = false
                    override fun isBackward() = false
                    override fun isLeft() = false
                    override fun isRight() = false
                    override fun isJump() = jump
                    override fun isSprint() = sprint
                }
                val player = object : PlayerMock(paper.server, "Signatory") {
                    override fun getCurrentInput() = input
                    override fun isChunkSent(chunkKey: Long) = false
                }
                paper.server.addPlayer(player)
                val block = player.world.getBlockAt(4, 80, 4).apply { type = Material.CHEST }
                fun click(hand: EquipmentSlot, deny: Boolean = false) = paper.callEvent(
                    PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.UP, hand).apply {
                        if (deny) setUseInteractedBlock(Event.Result.DENY)
                    })
                fun hit() = paper.callEvent(
                    PlayerInteractEvent(player, Action.LEFT_CLICK_BLOCK, null, block, BlockFace.UP, EquipmentSlot.HAND))
                fun swap() = paper.callEvent(PlayerSwapHandItemsEvent(player, ItemStack.empty(), ItemStack.empty()))
                var cancelled = 0
                var unavailable = 0
                ContractSigningScene(paper.createSimplePlugin("SigningTest")).use { scene ->
                    fun open() = scene.open(player, signingSample, onCancel = { cancelled++ },
                        onUnavailable = { unavailable++ }) { error("Clicking a table must not submit a contract") }
                    open() shouldBe true
                    open() shouldBe true
                    for (event in listOf(click(EquipmentSlot.HAND, true), click(EquipmentSlot.OFF_HAND),
                        click(EquipmentSlot.HAND))) {
                        event.useInteractedBlock() shouldBe Event.Result.DENY
                        event.useItemInHand() shouldBe Event.Result.DENY
                    }
                    for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                        player.gameMode = mode
                        sneak = true
                        clock.tick()
                        swap().isCancelled shouldBe false
                        sneak = false
                        jump = true
                        clock.tick()
                        swap().isCancelled shouldBe false
                        jump = false
                        sprint = true
                        clock.tick()
                        swap().isCancelled shouldBe false
                        sprint = false
                        clock.tick()
                        hit().useInteractedBlock() shouldBe Event.Result.DENY
                        click(EquipmentSlot.HAND, true).useItemInHand() shouldBe Event.Result.DENY
                        block.type shouldBe Material.CHEST
                        cancelled shouldBe 0
                        unavailable shouldBe 0
                    }
                    swap().isCancelled shouldBe true
                    clock.tick()
                    cancelled shouldBe 1
                    swap().isCancelled shouldBe false
                    hit().useInteractedBlock() shouldBe Event.Result.ALLOW
                    click(EquipmentSlot.HAND).useInteractedBlock() shouldBe Event.Result.ALLOW
                    open() shouldBe true
                    clock.tick(3599)
                    unavailable shouldBe 0
                    clock.tick()
                    unavailable shouldBe 1
                    cancelled shouldBe 1
                    open() shouldBe true
                }
                click(EquipmentSlot.HAND).useInteractedBlock() shouldBe Event.Result.ALLOW
                hit().useInteractedBlock() shouldBe Event.Result.ALLOW
                swap().isCancelled shouldBe false
            }
        }
    }

    "one fresh main-hand click signs only the player's own line, once per page even while awaiting confirmation" {
        withSigningScene {
            for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                player.gameMode = mode
                for (customer in listOf(true, false)) for (action in listOf(Action.LEFT_CLICK_BLOCK, Action.RIGHT_CLICK_BLOCK)) {
                    val reply = CompletableFuture<Boolean>()
                    val submitted = mutableListOf<ParchmentPlacement>()
                    val finished = mutableListOf<Boolean>()
                    aim(customer)
                    val sheet = signingSample.copy(signerIsCustomer = customer, otherSigned = !customer)
                    scene.open(player, sheet, onFinish = { finished += it }) { placed ->
                        submitted += placed
                        reply
                    } shouldBe true
                    click(Action.RIGHT_CLICK_BLOCK)
                    clock.tick(8)
                    submitted.size shouldBe 0
                    val event = click(action)
                    event.useInteractedBlock() shouldBe Event.Result.DENY
                    event.useItemInHand() shouldBe Event.Result.DENY
                    submitted shouldBe listOf(page)
                    click(Action.LEFT_CLICK_BLOCK)
                    click(Action.RIGHT_CLICK_BLOCK)
                    clock.tick(10)
                    click(action)
                    submitted.size shouldBe 1
                    reply.complete(true)
                    clock.tick(3)
                    click(Action.LEFT_CLICK_BLOCK)
                    click(Action.RIGHT_CLICK_BLOCK)
                    clock.tick(48)
                    submitted.size shouldBe 1
                    finished shouldBe listOf(true)
                    block.type shouldBe Material.STONE
                }
            }
        }
    }

    "placement spam and Shift alone never sign, and a fresh click must pass the live field and sight checks" {
        withSigningScene {
            for (action in listOf(Action.LEFT_CLICK_BLOCK, Action.RIGHT_CLICK_BLOCK)) {
                var submitted = 0
                aim(true)
                scene.open(player, signingSample) { submitted++; CompletableFuture.completedFuture(true) } shouldBe true
                click(Action.RIGHT_CLICK_BLOCK)
                clock.tick(2)
                click(action)
                repeat(6) {
                    clock.tick(4)
                    click(Action.RIGHT_CLICK_BLOCK)
                }
                sneak = true
                clock.tick(35)
                sneak = false
                clock.tick(8)
                click(action, EquipmentSlot.OFF_HAND).useItemInHand() shouldBe Event.Result.DENY
                clock.tick(8)
                click(action, denied = true)
                clock.tick(8)
                // Turn between ticks: cached highlighting must not authorize the other field.
                aim(false)
                click(action)
                aim(null)
                clock.tick(8)
                click(action)
                aim(true)
                clock.tick(8)
                clear = false
                click(action)
                clear = true
                clock.tick(8)
                submitted shouldBe 0
                click(action)
                submitted shouldBe 1
            }
        }
    }

    "the swing generated by Q cannot sign on the drop tick or the following tick" {
        withSigningScene {
            var submitted = 0
            aim(true)
            scene.open(player, signingSample) { submitted++; CompletableFuture.completedFuture(true) } shouldBe true
            click(Action.RIGHT_CLICK_BLOCK)
            clock.tick(8)
            player.ticksLived = 100
            paper.callEvent(PlayerDropItemEvent(player, mockk()))
            click(Action.LEFT_CLICK_AIR)
            submitted shouldBe 0
            player.ticksLived = 101
            clock.tick()
            click(Action.LEFT_CLICK_AIR)
            submitted shouldBe 0
            player.ticksLived = 102
            clock.tick()
            click(Action.LEFT_CLICK_AIR)
            submitted shouldBe 1
        }
    }

    "an explicit item veto prevents either air click from authorizing a signature" {
        withSigningScene {
            for (action in listOf(Action.LEFT_CLICK_AIR, Action.RIGHT_CLICK_AIR)) {
                var submitted = 0
                aim(true)
                scene.open(player, signingSample) { submitted++; CompletableFuture.completedFuture(true) } shouldBe true
                click(Action.RIGHT_CLICK_BLOCK)
                clock.tick(8)
                paper.callEvent(PlayerInteractEvent(player, action, null, null, BlockFace.UP, EquipmentSlot.HAND).apply {
                    setUseItemInHand(Event.Result.DENY)
                })
                submitted shouldBe 0
                clock.tick(8)
                click(action)
                submitted shouldBe 1
            }
        }
    }

    "either mouse button can sign over air when the visible paper is in the way" {
        withSigningScene {
            for (action in listOf(Action.LEFT_CLICK_AIR, Action.RIGHT_CLICK_AIR)) {
                var submitted = 0
                aim(false)
                scene.open(player, signingSample.copy(signerIsCustomer = false, otherSigned = true)) {
                    submitted++
                    CompletableFuture.completedFuture(true)
                } shouldBe true
                click(Action.RIGHT_CLICK_BLOCK)
                clock.tick(8)
                click(action, denied = true)
                submitted shouldBe 1
            }
        }
    }

    "a page survives jumps, missed swings and a short retreat, with another placement after losing support or walking away" {
        withSigningScene {
            var cancelled = 0
            var unavailable = 0
            scene.open(player, signingSample, onCancel = { cancelled++ }, onUnavailable = { unavailable++ }) {
                error("Moving or missing the signature must never sign")
            } shouldBe true
            click(Action.RIGHT_CLICK_BLOCK)
            clock.tick(10)
            verify { words.showTo(player.uniqueId) }
            jump = true
            clock.tick()
            jump = false
            click(Action.LEFT_CLICK_BLOCK).useInteractedBlock() shouldBe Event.Result.DENY
            stepBack = 4.0
            clock.tick(10)
            stepBack = 0.0
            clock.tick(5)
            verify(exactly = 0) { edge.remove() }
            supported = false
            clock.tick(5)
            verify { edge.remove() }
            supported = true
            click(Action.RIGHT_CLICK_BLOCK)
            clock.tick(5)
            verify(exactly = 2) { table.find(player, block) }
            stepBack = 7.0
            clock.tick()
            stepBack = 0.0
            click(Action.RIGHT_CLICK_BLOCK)
            clock.tick(5)
            verify(exactly = 3) { table.find(player, block) }
            cancelled shouldBe 0
            unavailable shouldBe 0
            paper.callEvent(PlayerSwapHandItemsEvent(player, ItemStack.empty(), ItemStack.empty())).isCancelled shouldBe true
            clock.tick()
            cancelled shouldBe 1
        }
    }

    "normal, wide and unbroken 140-character terms are readable in full, with literal markup" {
        signingSample.terms.length shouldBe 140
        for (raw in listOf(signingSample.terms, "Ш".repeat(140), "ю".repeat(140), "<red>Shift</red> и 💰")) {
            val page = ContractParchment(signingSample.copy(terms = raw))
            val lines = page.body.filterIsInstance<ParchmentPart.Text>().filter { it.key.startsWith("terms") }
            lines.joinToString("") { (it.component() as TextComponent).content() }.replace(" ", "") shouldBe raw.replace(" ", "")
            lines.forEach { line ->
                val width = requireNotNull(DialogTextLayout.naturalWidth(Component.text(line.value))) * line.size
                (width <= 211.0 && line.y - 5 * line.size >= -62 && line.y + 5 * line.size <= -10) shouldBe true
            }
        }
    }

    "the signature hint shows both mouse buttons and the menu key, with white monetary glyphs" {
        val page = ContractParchment(signingSample)
        val label = ControlIcons.render(SigningPhase.AIM.instruction)
        fun keys(c: Component): List<String> = listOfNotNull((c as? TranslatableComponent)?.key()) + c.children().flatMap(::keys)
        keys(label) shouldBe listOf("arc.ui.control.lmb", "arc.ui.control.rmb", "arc.ui.control.f")
        val paper = page.body.filterIsInstance<ParchmentPart.Artwork>().single().component()
        paper.key() shouldBe "arc.ui.board.charter"
        paper.fallback() shouldBe "%s"
        paper.arguments().first().value() shouldBe Component.empty()
        for (amount in page.body.filterIsInstance<ParchmentPart.Text>().filter { it.key == "payment" || it.key == "penalty" }) {
            val coin = amount.component().children().single() as TextComponent
            coin.content() shouldBe "💰"
            coin.color() shouldBe NamedTextColor.WHITE
        }
        val zero = ContractParchment(signingSample.copy(penalty = "0"))
        zero.body.filterIsInstance<ParchmentPart.Text>().single { it.key == "penalty" }.value shouldBe "Нет"
    }

    "the native bitmap bearings keep both pieces centred through the stamp impact" {
        MockBukkitTestRuntime.open().use { paper ->
            val at = Location(paper.server.addSimpleWorld("Charter"), .5, 1.0, 1.0, 180f, -90f)
            val pixel = 2.5 / ContractParchment.WIDTH
            val layout = ParchmentLayout(at, pixel.toFloat())
            val page = ContractParchment(signingSample.copy(signerIsCustomer = false, otherSigned = true))
            for (tick in 15..19) {
                val parts = page.body + page.controls(SigningPhase.SUCCESS, tick)
                val sprites = parts.filterIsInstance<ParchmentPart.Artwork>()
                sprites.map { it.key } shouldBe listOf("charter", "wax")
                for (sprite in sprites) {
                    val pose = layout.part(sprite).pose.transformation()
                    // 26.3 bitmap advance uses the rightmost painted column. The seal has two clear columns.
                    val advance = if (sprite.key == "charter") 65 else 20
                    val left = pose.translation.x + (1 - advance / 2.0) * pose.scale.x * .025
                    val centerY = pose.translation.y + 6.0 * pose.scale.y * .025
                    (abs(left + sprite.w * pixel / 2) < 1e-6) shouldBe true
                    (abs(centerY + sprite.y * pixel) < 1e-6) shouldBe true
                    (sprite.y + sprite.h / 2 < ContractParchment.DEPTH / 2) shouldBe true
                }
            }
        }
    }

    "the nib travels inside the latest printed glyph for short, mixed-width and long names" {
        for (name in listOf("Mira", "GrocerMC", "iWi", "Marina_Zakharova", "i".repeat(16))) {
            val page = ContractParchment(signingSample.copy(customer = name))
            var previous = Double.NEGATIVE_INFINITY
            for (tick in 1..ContractParchment.INK_TICKS) {
                val parts = page.controls(SigningPhase.SUCCESS, tick)
                val ink = parts.filterIsInstance<ParchmentPart.Text>().single { it.key == "signature" }
                val pen = parts.filterIsInstance<ParchmentPart.Quill>().single()
                val nib = pen.x - ContractParchment.NIB_OFFSET * (cos(pen.radians) - sin(pen.radians))
                val width = requireNotNull(DialogTextLayout.naturalWidth(Component.text(ink.value))) * ink.size
                val last = DialogTextLayout.glyphWidth(ink.value.last()) * ink.size
                val end = ink.x + width / 2
                (nib in (end - last - 1e-6)..(end - ink.size)) shouldBe true
                (nib >= previous) shouldBe true
                name.startsWith(ink.value) shouldBe true
                if (tick == ContractParchment.INK_TICKS) ink.value shouldBe name
                previous = nib
            }
        }
    }

    "wax lands only after a successful second signature, with stable unique keys and a bounded scene" {
        for (second in listOf(false, true)) {
            val page = ContractParchment(signingSample.copy(signerIsCustomer = !second, otherSigned = second))
            for (phase in SigningPhase.entries) for (tick in 0..20) {
                val parts = page.body + page.controls(phase, tick)
                val keys = parts.map { it.key }
                (keys.size <= 60) shouldBe true
                keys.toSet().size shouldBe keys.size
                val success = phase == SigningPhase.SUCCESS
                keys.contains("sealLeft") shouldBe (success && second && tick > ContractParchment.INK_TICKS)
                keys.contains("wax") shouldBe (success && second && tick > ContractParchment.INK_TICKS)
                keys.contains("customerInk") shouldBe second
                if (!success) keys.contains("signature") shouldBe false
                if (success && tick >= ContractParchment.INK_TICKS) {
                    val signature = parts.filterIsInstance<ParchmentPart.Text>().single { it.key == "signature" }
                    signature.value shouldBe if (second) signingSample.contractor else signingSample.customer
                }
            }
        }
    }
})
