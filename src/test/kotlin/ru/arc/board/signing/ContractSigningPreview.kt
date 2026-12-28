package ru.arc.board.signing

import com.google.gson.Gson
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import org.bukkit.block.BlockFace
import org.bukkit.util.BoundingBox
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.paper.scene.ScenePart
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/** Snapshot the same layout and animation ticks that the packet scene consumes. */
object ContractSigningPreview {
    @JvmStatic
    fun main(args: Array<String>) {
        val sample = SigningSheet("GrocerMC", "Mira", "Построить каменный мост через реку у мельницы. Сделать два фонаря на каждом берегу и настил из тёмного дуба.", "12 500", "1 500", "7 дней с подписания", true)
        val long = sample.copy(customer = "GrocerMC_1234567", contractor = "Marina_Zakharova",
            terms = "Построить каменный мост через реку у мельницы. Поставить два фонаря на каждом берегу, сделать настил из тёмного дуба и перила из дуба и ели.",
            payment = "1 000 000", penalty = "999 999")
        val views = linkedMapOf<String, List<ParchmentPart>>()
        val hints = mutableMapOf("place" to ContractParchment.PLACE)
        val first = ContractParchment(sample)
        val second = ContractParchment(sample.copy(signerIsCustomer = false, otherSigned = true))
        val fullName = ContractParchment(long.copy(signerIsCustomer = false, otherSigned = true))
        fun capture(name: String, page: ContractParchment, phase: SigningPhase, ticks: Int = 0) {
            views[name] = page.body + page.controls(phase, ticks)
            hints[name] = phase.instruction(page === second || page === fullName)
        }
        capture("read", first, SigningPhase.READ)
        capture("long", ContractParchment(long), SigningPhase.READ)
        capture("wide", ContractParchment(long.copy(terms = "Ш".repeat(140))), SigningPhase.READ)
        capture("first", first, SigningPhase.SUCCESS, 26)
        capture("second", second, SigningPhase.SUCCESS, 26)
        capture("signedLong", fullName, SigningPhase.SUCCESS, 26)
        capture("review", second, SigningPhase.READ)
        views["invitation"] = second.body + second.invitation()
        hints["invitation"] = ""
        capture("aim", second, SigningPhase.AIM)
        capture("align", second, SigningPhase.ALIGN)
        capture("failed", first, SigningPhase.FAILURE)
        capture("release", first, SigningPhase.RELEASE)
        capture("pending", second, SigningPhase.PENDING)
        for (t in 1 until ContractParchment.HOLD_TICKS) capture("hold$t", second, SigningPhase.HOLD, t)
        for (t in 0..21) capture("ink$t", second, SigningPhase.SUCCESS, t)
        for (t in 1..ContractParchment.INK_TICKS) {
            capture("customer$t", first, SigningPhase.SUCCESS, t)
            capture("fullName$t", fullName, SigningPhase.SUCCESS, t)
        }
        fun fixture(top: BoundingBox, boxes: List<BoundingBox>) = buildMap<String, Any> {
            val page = requireNotNull(ParchmentPlacement.fit(top, 0f, boxes))
            val at = page.anchor(null)
            put("center", listOf(at.x, at.y, at.z))
            put("yaw", at.yaw)
            put("pitch", at.pitch)
            put("pixel", page.pixel)
            put("boxes", boxes.map { listOf(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ) })
        }
        fun desk(xs: IntRange, zs: IntRange) = xs.flatMap { x -> zs.map { z ->
            BoundingBox(x.toDouble(), .5, z.toDouble(), x + 1.0, 1.0, z + 1.0)
        } }
        val table = desk(-1..1, 0..1)
        val counter = desk(0..1, 0..0)
        val square = desk(0..1, 0..1)
        val shelf = BoundingBox(0.0, .5, 0.0, 1.0, 1.0, .5)
        val lower = BoundingBox(0.0, 0.0, 0.0, 1.0, .5, 1.0)
        val tables = mapOf("table" to fixture(table.first(), table), "counter" to fixture(counter.first(), counter),
            "square" to fixture(square.first(), square), "shelf" to fixture(shelf, listOf(shelf,
            BoundingBox(0.0, 0.0, .5, 1.0, 2.0, 1.0))), "lower" to fixture(lower, listOf(lower)))
        Files.writeString(Path.of(args.first()), Gson().toJson(mapOf("tables" to tables, "hints" to hints,
            "announcement" to offerAnnouncement(UUID(0, 1)),
            "aimX" to ContractParchment.signatureX(false), "aimY" to ContractParchment.SIGN_Y, "aimZ" to ContractParchment.TARGET_DEPTH,
            "quill" to ContractParchment.QUILL_SIZE, "views" to views)))
        if (args.size >= 2) {
            val page = if (args.getOrNull(2) == "shelf") {
                val boxes = oakShelf()
                requireNotNull(ParchmentPlacement.fitShelf(boxes.first(), BlockFace.NORTH, boxes))
            } else requireNotNull(ParchmentPlacement.fit(table.first(), 0f, table))
            MockBukkitTestRuntime.open().use { paper ->
                val at = page.anchor(paper.server.addSimpleWorld("SigningPreview"))
                val displays = views.mapValues { (name, parts) ->
                    val layout = ParchmentLayout(at, page.pixel.toFloat(), invitation = name == "invitation")
                    parts.map { snapshot(layout.part(it)) }
                }
                val camera = if (page.upright) mapOf("eye" to listOf(10.5, 102.62, .15),
                    "target" to listOf(at.x, at.y, at.z - page.pixel), "fov" to 70)
                else mapOf("eye" to listOf(.5, 2.12, -.37),
                    "target" to listOf(at.x, at.y + page.pixel, at.z - 25.0 * page.pixel), "fov" to 70)
                Files.writeString(Path.of(args[1]), Gson().toJson(mapOf("views" to displays, "camera" to camera)))
            }
        }
    }

    private fun snapshot(part: ScenePart<String>) = buildMap<String, Any> {
        fun Vector3f.values() = listOf(x, y, z)
        fun Quaternionf.values() = listOf(x, y, z, w)
        val at = part.pose.location()
        val transform = part.pose.transformation()
        put("key", part.key)
        put("pos", listOf(at.x, at.y, at.z))
        put("yaw", at.yaw)
        put("pitch", at.pitch)
        put("translation", transform.translation.values())
        put("left", transform.leftRotation.values())
        put("scale", transform.scale.values())
        put("right", transform.rightRotation.values())
        put("billboard", part.style.billboard.name.lowercase())
        if (part.style.glowing) put("glow", requireNotNull(part.style.glowColor).asRGB())
        put("interpolation", part.style.interpolationDuration)
        val light = requireNotNull(part.style.brightness)
        put("brightness", (light.blockLight shl 4) or (light.skyLight shl 20))
        when (part) {
            is ScenePart.Text -> {
                put("type", "text")
                put("text", GsonComponentSerializer.gson().serializeToTree(part.text))
                put("background", part.textStyle.background?.asARGB() ?: 0)
                put("opacity", part.textStyle.opacity)
                put("flags", 0)
                put("width", part.textStyle.lineWidth)
            }
            is ScenePart.Item -> {
                put("type", "item")
                put("item", part.item().type.key.asString())
                put("context", part.itemTransform.name.lowercase())
            }
            is ScenePart.Block -> {
                put("type", "block")
                put("block", part.block().material.key.asString())
            }
        }
    }
}

/** Paper 26.3, oak_shelf[facing=north] at (10,101,0). The top spans two adjacent collision boxes. */
internal fun oakShelf() = listOf(
    BoundingBox(10.0, 101.75, .6875, 11.0, 102.0, .8125),
    BoundingBox(10.0, 101.25, .8125, 11.0, 102.0, 1.0),
    BoundingBox(10.0, 102.0, 1.0, 11.0, 103.0, 2.0),
    BoundingBox(10.0, 103.0, 1.0, 11.0, 104.0, 2.0),
)
