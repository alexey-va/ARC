package ru.arc.weaving

import io.kotest.core.spec.style.FunSpec
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Barrel
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import ru.arc.paper.actionpanel.ActionPanelPlacement
import ru.arc.paper.scene.SceneAudience
import ru.arc.paper.scene.SpatialInputProfile
import ru.arc.paper.scene.SpatialSceneScope
import ru.arc.paper.scene.SpatialReach
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.weaving.LoomPattern.Exchange
import ru.arc.weaving.PotteryButton.*
import ru.arc.weaving.PotterySession.Action
import ru.arc.weaving.PotterySession.Page
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class PotterySessionTest : FunSpec({
    test("two optional choices before the clay, then just a pattern, with no submenus") {
        Page.entries.toList() shouldBe listOf(Page.DESIGN, Page.CLAY, Page.READY, Page.CONFIRM,
            Page.FIRING, Page.FIRED, Page.CLOSED)
        Page.DESIGN.controls shouldBe listOf(START, SHAPE, GLAZE, CANCEL)
        Page.CLAY.controls shouldBe listOf(CANCEL)
        Page.READY.controls shouldBe listOf(KILN, PATTERN, RESET, CANCEL)
        Page.CONFIRM.controls shouldBe listOf(BACK, FIRE)
        Page.FIRING.controls shouldBe listOf(CANCEL)
        Page.FIRED.controls shouldBe listOf(TAKE, CANCEL)
        Page.CLOSED.controls shouldBe emptyList()
        val wheel = PotterySession(PotteryStudio.STARTER, 0)
        val neighbour = PotterySession(PotteryStudio.STARTER, 0)
        var time = 0L
        fun tap(button: PotteryButton): Action {
            time += 6
            return wheel.click(button, false, time)
        }
        tap(PATTERN) shouldBe Action.BUSY
        val forms = mutableSetOf<Int>()
        val variants = mutableSetOf<String>()
        repeat(6) {
            val model = wheel.design
            forms += model[PotteryField.SHAPE]
            val profile = model.wheelProfile().first.toList()
            repeat(8) {
                val glazed = wheel.design
                tap(START) shouldBe Action.OPEN
                repeat(6) { time += 6; wheel.press(true, time) }
                tap(GLAZE) shouldBe Action.BUSY
                tap(SHAPE) shouldBe Action.BUSY
                repeat(6) {
                    variants += wheel.design.encode()
                    PotteryDesign.decode(wheel.design.encode()) shouldBe wheel.design
                    tap(PATTERN) shouldBe Action.ADJUST
                }
                wheel.design shouldBe glazed
                tap(RESET) shouldBe Action.OPEN
                tap(GLAZE) shouldBe Action.ADJUST
                wheel.design.wheelProfile().first.toList() shouldBe profile
            }
            wheel.design shouldBe model
            tap(SHAPE) shouldBe Action.ADJUST
            val next = wheel.design
            next[PotteryField.GLAZE] shouldBe model[PotteryField.GLAZE]
            next[PotteryField.PATTERN] shouldBe model[PotteryField.PATTERN]
            check(next.wheelProfile().first.toList() != profile)
        }
        forms.size shouldBe 6
        variants.size shouldBe 288
        wheel.design shouldBe PotteryStudio.STARTER
        wheel.advance(time + 60) shouldBe true
        wheel.advance(time + 64) shouldBe false
        wheel.angle(time + 64) shouldBe 0.0
        neighbour.page shouldBe Page.DESIGN
        neighbour.design shouldBe PotteryStudio.STARTER
        neighbour.lastTouch shouldBe 0L
    }

    test("six separate aimed presses form a default pot in either mode and a miss never resets it") {
        for (free in listOf(false, true)) {
            val wheel = PotterySession(PotteryDesign(), 0)
            wheel.click(KILN, free, 6) shouldBe Action.BUSY
            wheel.press(true, 7) shouldBe Action.BUSY
            wheel.click(START, free, 8) shouldBe Action.OPEN
            wheel.page shouldBe Page.CLAY
            for (i in 0 until 6) {
                val t = 14L + i * 12
                wheel.click(KILN, free, t) shouldBe Action.BUSY
                wheel.click(GLAZE, free, t) shouldBe Action.BUSY
                wheel.press(false, t) shouldBe Action.MISS
                wheel.strokes shouldBe i
                wheel.press(true, t+1) shouldBe Action.BUSY
                wheel.press(true, t+6) shouldBe if (i < 5) Action.MOULD else Action.FINISHED
                wheel.press(true, t+7) shouldBe Action.BUSY
            }
            wheel.design shouldBe PotteryDesign()
            wheel.strokes shouldBe 6
            wheel.page shouldBe Page.READY
            wheel.click(SHAPE, free, 86) shouldBe Action.BUSY
            wheel.click(PATTERN, free, 92) shouldBe Action.ADJUST
            wheel.click(BACK, free, 98) shouldBe Action.BUSY
            wheel.page shouldBe Page.READY
            wheel.click(RESET, free, 104) shouldBe Action.OPEN
            wheel.strokes shouldBe 0
            wheel.page shouldBe Page.DESIGN
            wheel.click(KILN, free, 110) shouldBe Action.BUSY
            wheel.click(START, free, 116) shouldBe Action.OPEN
            wheel.click(CANCEL, free, 122) shouldBe Action.LEAVE
        }
    }

    test("held, hidden, stale, changed-mode and repeated confirmations cannot consume clay") {
        for (free in listOf(false, true)) {
            val wheel = PotterySession(PotteryDesign(), 0)
            wheel.click(START, free, 6)
            repeat(6) { wheel.press(true, 12L + 6 * it) }
            wheel.click(FIRE, free, 48) shouldBe Action.BUSY
            val kiln = wheel.panelLayout("8 комков глины").buttons.single { it.action == KILN }.rect
            wheel.click(KILN, free, 54) shouldBe Action.OPEN
            val confirm = wheel.panelLayout("8 комков глины").buttons.single { it.action == FIRE }.rect
            check(abs(kiln.center.y - confirm.center.y) > kiln.height)
            wheel.click(KILN, free, 60) shouldBe Action.BUSY
            wheel.click(FIRE, free, 61) shouldBe Action.BUSY
            wheel.click(BACK, free, 64) shouldBe Action.OPEN
            wheel.click(PATTERN, free, 70) shouldBe Action.ADJUST
            wheel.click(FIRE, free, 76) shouldBe Action.BUSY
            wheel.click(KILN, free, 82)
            wheel.click(FIRE, !free, 92) shouldBe Action.OPEN
            wheel.page shouldBe Page.READY
            wheel.click(KILN, free, 100)
            wheel.click(FIRE, free, 241) shouldBe Action.OPEN
            wheel.page shouldBe Page.READY
            wheel.click(KILN, free, 250)
            wheel.advance(391) shouldBe true
            wheel.page shouldBe Page.READY
            wheel.click(KILN, free, 400)
            wheel.click(FIRE, free, 408) { false } shouldBe Action.BLOCKED
            wheel.page shouldBe Page.READY
            wheel.click(FIRE, free, 414) shouldBe Action.BUSY
            wheel.click(KILN, free, 420)
            wheel.click(FIRE, free, 560) { true } shouldBe Action.FIRE
            wheel.click(FIRE, free, 564) { error("duplicate confirmation") } shouldBe Action.BUSY
        }
    }

    test("two distinctly fired kits keep their exact vessel, handle and glaze through place, pickup and transfer") {
        MockBukkitTestRuntime.open().use {
            val buyer = UUID.randomUUID()
            val pots = PotteryDesign.presets.take(2).mapIndexed { i, base ->
                val design = base.adjust(PotteryField.HANDLES, i+1).adjust(PotteryField.GLAZE, 3)
                val piece = checkNotNull(ExhibitProduct.create(design.encode(), design.title))
                val output = Cabinet.POTTERY.item(piece)
                val cost = WorkshopMaterial("CLAY_BALL", ItemStack(Material.CLAY_BALL), 8)
                fun craft(vararg stacks: ItemStack?, creative: Boolean = false) =
                    exchangeWorkshop(arrayOf(*stacks), output, listOf(cost), 1, creative)
                val seven = ItemStack(Material.CLAY_BALL, 7)
                craft(seven, null) shouldBe Exchange.Missing
                seven.amount shouldBe 7
                val nine = ItemStack(Material.CLAY_BALL, 9)
                craft(nine) shouldBe Exchange.Full
                nine.amount shouldBe 9
                (craft(null, creative = true) as Exchange.Ready).storage.single() shouldBe output
                val clay = ItemStack(Material.CLAY_BALL, 8)
                val kit = checkNotNull((craft(clay) as Exchange.Ready).storage.single())
                clay.amount shouldBe 8
                Cabinet.from(kit) shouldBe Cabinet.POTTERY
                val product = checkNotNull(ExhibitProduct.read(kit.persistentDataContainer))
                product shouldBe piece
                var item = kit
                for (owner in listOf(UUID.randomUUID(), buyer)) {
                    val tile = ItemStack(Material.BARREL).itemMeta.persistentDataContainer
                    val barrel = mockk<Barrel>()
                    every { barrel.persistentDataContainer } returns tile
                    CabinetSite(Cabinet.POTTERY, owner, BlockFace.EAST, ExhibitProduct.read(item.persistentDataContainer)).mark(barrel)
                    val read = checkNotNull(CabinetSite.read(barrel))
                    read.owner shouldBe owner
                    read.product shouldBe product
                    item = read.design.item(read.product)
                    item.isSimilar(kit) shouldBe true
                    val placed = MakerPottery().apply { restore(read.product?.blueprint, true) }
                    placed.blueprint() shouldBe design.encode()
                    val expected = ExhibitFrame().apply { design.draw(this, true, 0.0) }
                    ExhibitFrame().also(placed::draw).boxes shouldBe expected.boxes
                }
                item
            }
            pots.first().isSimilar(pots.last()) shouldBe false
        }
    }

    test("guild panel and personal marks rotate with the bench and fit the native interaction from the carpet") {
        MockBukkitTestRuntime.open().use { runtime ->
            val at = Location(runtime.addSimpleWorld("studio"), 49.5, 72.0, 32.5)
            val carrier = checkNotNull(potteryWheelFrame(at).controls.single().nativeTarget)
            val viewer = SceneAudience.Private(UUID.randomUUID())
            potteryFacing(" north ") shouldBe BlockFace.NORTH
            shouldThrow<IllegalArgumentException> { potteryFacing("NORTH_EAST") }
            shouldThrow<IllegalArgumentException> { potteryFacing("UP") }
            for (face in listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
                val eye = at.potteryPoint(face, 0.0, 1.6825, 2.4)
                val session = PotterySession(PotteryDesign(), 0)
                val panel = session.panel(at, face, "8 комков глины")
                val origin = (panel.placement as ActionPanelPlacement.Fixed).location()
                val next = session.panel(at, face, "8 комков глины", panel.context)
                check(next.context === panel.context)
                check(session.panel(at, face, "8 комков глины").context !== panel.context)
                val primary = panel.layout.buttons.first().rect
                val pointAtEdge = checkNotNull(panel.layout.guidePoint(at, face))
                check(pointAtEdge.distance(origin.clone().add(.0, primary.center.y, .0)) < primary.width / 2)
                check(pointAtEdge.distance(eye) < 3.0)
                val confirmation = PotterySession(PotteryStudio.STARTER, 0)
                confirmation.click(START, false, 8)
                confirmation.panelLayout("").guidePoint(at, face) shouldBe null
                repeat(6) { confirmation.press(true, 14L + it * 6) }
                confirmation.panelLayout("").guidePoint(at, face) shouldBe pointAtEdge
                confirmation.click(KILN, false, 56)
                confirmation.panelLayout("").guidePoint(at, face) shouldBe null
                val longNeck = checkNotNull(PotteryDesign.decode("v2-363333320101"))
                val lip = potteryMark(at, face, longNeck.drawClay(ExhibitFrame(), 5, 0.0), viewer)
                val farEye = at.potteryPoint(face, 0.0, 1.6825, 3.2)
                val lipDistance = lip.controls.single().planes.single().center().distance(farEye)
                check(lipDistance > 3.0 && lipDistance <= (lip.reach as SpatialReach.Fixed).blocks)
                check(3.2 - carrier.width * .5 < 3.0)
                if (face == BlockFace.NORTH) {
                    check(abs(eye.x - 49.5) < 1E-6 && abs(eye.z - 30.1) < 1E-6)
                    check(abs(origin.x - 47.98) < 1E-6 && abs(origin.z - 31.95) < 1E-6)
                }
                for (button in panel.layout.buttons) {
                    val point = origin.clone().add(0.0, button.rect.center.y, 0.0)
                    check(point.distance(eye) < 3.0)
                    check(point.distance(eye) < panel.options.reach)
                    check(1.52 - button.rect.width * .5 > carrier.width * .5)
                }
                for (design in PotteryDesign.presets + PotteryStudio.STARTER) for (step in 0..5) {
                    val mark = design.drawClay(ExhibitFrame(), step, PI / 3)
                    val target = potteryMark(at, face, mark, viewer)
                    target.scope shouldBe SpatialSceneScope.Viewer(viewer.viewerId)
                    target.input shouldBe SpatialInputProfile.EXTERNAL_RAY
                    val point = target.controls.single().planes.single().center()
                    check(point.distance(eye) < 3.0)
                    val local = point.clone().subtract(carrier.location())
                    check(abs(local.x) < carrier.width * .5 && abs(local.z) < carrier.width * .5)
                    check(local.y in 0.0..carrier.height.toDouble())
                }
            }
        }
    }

    test("one unhovered part leads from the design through all six contacts to separate firing confirmation") {
        val wheel = PotterySession(PotteryStudio.STARTER, 0)
        fun focus(): String? {
            val view = ExhibitFrame()
            view.studioWheel(wheel.design, .0, wheel.strokes.takeIf { wheel.page == Page.CLAY })
            view.potteryTablet(wheel.panelLayout("8 комков глины"))
            view.focus?.let { key -> view.boxes.count { it.key == key } shouldBe 1 }
            return view.focus
        }
        focus() shouldBe "tablet-START"
        wheel.click(SHAPE, false, 6)
        focus() shouldBe "tablet-START"
        wheel.click(GLAZE, false, 12)
        wheel.click(START, false, 18)
        repeat(6) {
            focus() shouldBe "touch-gold"
            wheel.press(true, 24L + 6 * it)
        }
        focus() shouldBe "tablet-KILN"
        wheel.click(KILN, false, 60)
        focus() shouldBe "tablet-FIRE"
        wheel.advance(201)
        focus() shouldBe "tablet-KILN"
    }

    test("the public wheel has no dead gold button and the home bench keeps its stamp") {
        val design = PotteryStudio.STARTER
        design.title shouldBe "Кувшин «Бирюза»"
        design[PotteryField.HANDLES] shouldBe 2
        for (step in listOf(null, 0, 3, 5)) {
            val view = ExhibitFrame()
            val mark = view.studioWheel(design, .0, step)
            (mark != null) shouldBe (step != null)
            (view.focus != null) shouldBe (step != null)
            view.boxes.none { it.key.startsWith("stamp-") } shouldBe true
            view.boxes.any { it.key == "wheel-0" } shouldBe true
        }
        val home = ExhibitFrame().also(MakerPottery()::draw)
        home.focus shouldBe null
        home.boxes.single { it.key == "stamp-button" }.material shouldBe Material.GOLD_BLOCK
    }

    test("clay deforms on the wheel, the aim moves and the lit contact remains on the front") {
        for (preset in PotteryDesign.presets) {
            for (height in listOf(0, 6)) {
                val design = preset.adjust(PotteryField.HEIGHT, height - preset[PotteryField.HEIGHT])
                var previous = 0.0
                for (step in 0..5) {
                    val frame = ExhibitFrame()
                    val mark = design.drawClay(frame, step, PI / 2)
                    val light = frame.boxes.single { it.key == "touch-light" }
                    light.x shouldBe mark.x.toFloat()
                    light.y shouldBe mark.y.toFloat()
                    light.z shouldBe mark.z.toFloat()
                    check(light.lit && mark.z > 0.0)
                    check(mark.x * (if (step % 2 == 0) -1 else 1) > 0)
                    val raw = frame.boxes.filterNot { it.key.startsWith("touch-") }
                    val top = raw.maxOf { it.y + it.height * .5 }
                    if (step == 1) check(top < previous) else check(top > previous)
                    previous = top
                    check(raw.all { it.height > 0 && it.width > 0 && it.depth > 0 })
                    check(abs(raw.minOf { it.y - it.height * .5 } - POTTERY_WHEEL_BASE) < .02)
                    check(frame.boxes.size <= 59)
                }
            }
        }
    }

    test("a narrow neck never hides the fifth mark behind the corner of a wide shoulder") {
        val wide = checkNotNull(PotteryDesign.decode("v2-060660020101"))
        for (frame in 0 until 14) {
            val view = ExhibitFrame()
            val mark = wide.drawClay(view, 4, frame * PI / 7)
            val front = view.boxes.filter { it.key.startsWith("pot-6-") }.maxOf {
                (abs(sin(it.yaw)) * it.width + abs(cos(it.yaw)) * it.depth) / 2
            }
            check(mark.z > front && mark.z < .61) { "frame=$frame mark=${mark.z} shoulder=$front" }
        }
    }

    test("the guild stall stays clear of the bookcases and hanging fence") {
        val frame = ExhibitFrame().apply { potteryStall() }
        val boxes = frame.boxes
        boxes.map { it.key }.distinct().size shouldBe boxes.size
        check(boxes.size in 35..96)
        for (box in boxes) {
            val t = box.transform(BlockFace.NORTH)
            for (i in 0..7) {
                val point = org.joml.Vector3f((i and 1).toFloat(), (i shr 1 and 1).toFloat(), (i shr 2).toFloat())
                t.leftRotation.transform(point.mul(t.scale)).add(t.translation)
                check(point.x in -2.6f..2.6f && point.z in -1.32f..1.32f && point.y in -.001f..3f) { box.key }
            }
        }
    }
})
