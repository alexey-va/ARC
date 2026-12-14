package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import org.bukkit.Sound
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val backbone = listOf(
    -2.12 to 3.287, -1.82 to 3.336, -1.52 to 3.469, -1.213 to 3.565,
    -.89 to 3.616, -.554 to 3.628, -.215 to 3.601, .126 to 3.534,
    .471 to 3.431, .84 to 3.281, 1.21 to 3.087, 1.57 to 2.886,
    1.96 to 2.751, 2.34 to 2.713, 2.718 to 2.797, 3.033 to 3.014, 3.211 to 3.344,
)
private val sections = listOf("Рёбра и лапы", "Хвост", "Крылья", "Череп")

internal class KineticDragon : Exhibit() {
    override val metal = true
    override val hint = "ПКМ · Собрать секцию   ЛКМ · Снять секцию"
    private var built = sections.size
    private var visitor: UUID? = null
    private var entered = 0L
    private var sweep = 0
    private var yaw = .075
    private var nod = .135

    override fun load(c: ExhibitContext) = restore(c.read("skeleton"))

    internal fun restore(value: String?) {
        built = value?.toIntOrNull()?.takeIf { it in 0..sections.size } ?: 0
    }

    internal fun assemble(remove: Boolean): Int {
        built = (built + if (remove) -1 else 1).coerceIn(0, sections.size)
        if (built < sections.size) follow(0, null)
        return built
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        if (c.owner != a.player.uniqueId) return
        val before = built
        val step = assemble(a.left)
        if (step != before) {
            c.write("skeleton", step.toString())
            c.sound(Sound.BLOCK_CHAIN_PLACE, .73f + step*.175f)
        }
        c.tell(a.player, if (step == sections.size) "Скелет собран · Пройди под драконом"
            else "Секции $step/4 · ПКМ — ${sections[step]}")
    }

    internal fun follow(now: Long, id: UUID?, x: Double = 0.0, z: Double = 0.0): Boolean {
        if (built < sections.size && id != null) return false
        if (visitor != id) {
            entered = now
            visitor = id
        }
        val count = if (id == null) 0 else (1 + (now - entered)/4).coerceIn(1, backbone.size.toLong()).toInt()
        val turn = if (id == null) .075 else (.155 + x*.047 + z*.128).coerceIn(-.285, .31)
        val pitch = if (id == null) .135 else (.478 + x*.097).coerceIn(.18, .766)
        if (sweep == count && abs(turn - yaw) < .008 && abs(pitch - nod) < .008) return false
        sweep = count
        yaw = turn
        nod = pitch
        return true
    }

    override fun tick(c: ExhibitContext): Boolean {
        if (built < sections.size) return false
        // Follow a visitor along the gallery, preferring the current guest over a new arrival.
        var id: UUID? = null
        var best = -1
        var x = 0.0
        var z = 0.0
        for (player in c.nearby) {
            val pos = c.local(player.location)
            if (abs(pos.x) > 3.43 || abs(pos.z) > 1.34 || pos.y !in -.7..1.0) continue
            val rank = (if (player.uniqueId == c.owner) 0 else 2) + (if (player.uniqueId == visitor) 1 else 0)
            if (rank <= best) continue
            if (!player.hasLineOfSight(c.at(pos.x, 3.12, 0))) continue
            best = rank
            id = player.uniqueId
            x = pos.x
            z = pos.z
            if (rank == 3) break
        }
        return follow(c.now, id, x, z)
    }

    override fun draw(f: ExhibitFrame) {
        // A rock crystal and four inset lights make the floor console readable from under the bones.
        f.box("mount", POLISHED_BLACKSTONE, 0, 1.068, 0, 1.057, .142, .94)
        f.box("cradle", CUT_COPPER, 0, 1.177, -.022, .497, .108, .489)
        f.box("egg", AMETHYST_BLOCK, 0, 1.381, -.022, .32, .32, .334, roll = .785)
        for (i in sections.indices) {
            f.box("progress$i", if (i < built) SEA_LANTERN else DEEPSLATE_TILES,
                (i-1.5)*.212, 1.108, .481, .157, .058, .047, lit = i < built)
        }
        for (i in listOf(2, 8)) {
            val (x, y) = backbone[i]
            f.box("ceiling$i", POLISHED_BLACKSTONE, x, 4.888, 0, .385, .164, .537)
            f.box("brass$i", EXPOSED_COPPER, x, 4.784, 0, .214, .065, .276)
            f.beam("wire$i", IRON_BLOCK, x, 4.757, .0, x, y, .0, .038)
        }
        val end = if (built >= 2) backbone.lastIndex else 10
        for (i in 0..end) {
            val (x, y) = backbone[i]
            val size = if (i < 9) .142 else .14 - .011*(i-9)
            if (i > 0) {
                val (px, py) = backbone[i-1]
                f.beam("spine$i", BONE_BLOCK, px, py, 0, x, y, 0, size)
            }
            f.box("joint$i", SMOOTH_SANDSTONE, x, y, 0, size*1.41, size*1.44, size*1.79, roll = .157*i)
            f.box("ember$i", if (sweep > i) SEA_LANTERN else DARK_PRISMARINE,
                x, y+.105, size*.805, size*.796, size*1.286, size*.771, roll = -.46, lit = sweep > i)
        }
        if (built >= 1) ribs(f)
        if (built >= 2) {
            f.beam("barb", BONE_BLOCK, 3.207, 3.334, 0, 3.224, 3.661, 0, .074)
            f.box("spade", SMOOTH_SANDSTONE, 3.216, 3.646, .0, .19, .211, .095, roll = .785)
        }
        if (built >= 3) wings(f)
        if (built >= 4) skull(f)
    }

    private fun ribs(f: ExhibitFrame) {
        for (i in 3..8) {
            val (x, y) = backbone[i]
            val length = .896 - .046*(i - 5.5)*(i - 5.5)
            for (s in listOf(-1, 1)) {
                val z = (.36 + .1*length)*s
                val mat = if (s == 1) BONE_BLOCK else SMOOTH_SANDSTONE
                val w = if (s == 1) .089 else .074
                f.beam("rib$i-$s", mat, x, y, 0, x+.097, y-length*.39, z, w)
                f.beam("rib-tip$i-$s", mat, x+.097, y-length*.39, z, x+.288, y-length, .115*s, w*.829)
            }
        }
        f.beam("sternum", SMOOTH_SANDSTONE, -.952, 2.885, 0, .69, 2.759, 0, .102)
        for (leg in listOf(-1, 1)) {
            val (x, y) = backbone[if (leg < 0) 3 else 9]
            val kneeX = x + leg*.379
            val ankleX = kneeX - .212
            val ankleY = y - 1.08
            val z = leg*.21
            f.beam("leg$leg", BONE_BLOCK, x, y, 0, kneeX, y-.517, z, .167)
            f.box("knee$leg", SMOOTH_SANDSTONE, kneeX, y-.517, z, .178, .18, .205, roll = .599)
            f.beam("shin$leg", BONE_BLOCK, kneeX, y-.517, z, ankleX, ankleY, z, .115)
            for (j in -1..1) {
                f.beam("claw$leg-$j", BONE_BLOCK, ankleX, ankleY, z,
                    ankleX-.235 + .086*j, ankleY-.153-.074*j, z+.109*j, .062)
            }
        }
    }

    private fun wings(f: ExhibitFrame) {
        // Two offset, open fans leave the vertebrae visible through the gaps between the spars.
        for (s in listOf(-1, 1)) {
            val z = s*.361
            val wristX = .421 + s*.32
            val wristY = 4.524 + s*.182
            val elbowX = -.303 + s*.21
            val mat = if (s == 1) BONE_BLOCK else SMOOTH_SANDSTONE
            f.beam("wing$s", mat, -.91, 3.604, -.044, elbowX, 4.156, z, .131)
            f.beam("radius$s", mat, elbowX, 4.156, z, wristX, wristY, z, .116)
            f.box("carpal$s", mat, wristX, wristY, z, .194, .182, .179, roll = .513)
            f.beam("thumb$s", mat, wristX, wristY, z, wristX+.194, wristY+.199, z, .068)
            for (j in 0..2) {
                val midX = wristX + 1.189 - .208*j
                val midY = wristY - .166 - .236*j
                val tipX = wristX + 2.112 - .394*j
                val tipY = wristY - .637 - .315*j
                f.beam("span$s-$j", mat, wristX, wristY, z, midX, midY, z+.038*j, .097-.009*j)
                f.beam("tip$s-$j", mat, midX, midY, z+.038*j, tipX, tipY, z+.052*j, .063-.007*j)
            }
        }
    }

    private fun skull(f: ExhibitFrame) {
        val cr = cos(nod)
        val sr = sin(nod)
        val cy = cos(yaw)
        val sy = sin(yaw)
        fun bone(key: String, mat: Material, u: Double, v: Double, z: Double, w: Double, h: Double, d: Double,
                 angle: Double = .0, lit: Boolean = false) {
            val dx = u*cr - v*sr
            f.box(key, mat, -2.12 + dx*cy + z*sy, 3.287 + u*sr + v*cr, -dx*sy + z*cy,
                w, h, d, roll = nod+angle, yaw = yaw, lit = lit, ticks = 5)
        }
        bone("skull", BONE_BLOCK, -.29, .026, .0, .703, .481, .506)
        bone("snout", SMOOTH_SANDSTONE, -.796, -.063, .0, .563, .226, .403, .08)
        bone("nose", BONE_BLOCK, -1.052, -.082, .0, .141, .223, .414, -.166)
        bone("jaw", BONE_BLOCK, -.647, -.412, .0, .805, .115, .311, .335)
        bone("jaw-hinge", SMOOTH_SANDSTONE, -.165, -.237, .0, .38, .193, .355, .491)
        for (s in listOf(-1, 1)) {
            bone("socket$s", POLISHED_BLACKSTONE, -.46, .014, s*.246, .241, .191, .061, .31)
            bone("pupil$s", if (sweep > 0) SEA_LANTERN else WARPED_PLANKS,
                -.484, .011, s*.281, .059, .113, .023, .11, sweep > 0)
            bone("brow$s", BONE_BLOCK, -.438, .143, s*.269, .372, .083, .105, -.289)
            bone("nostril$s", DEEPSLATE, -1.013, -.038, s*.214, .083, .066, .029, .344)
            bone("horn$s", BONE_BLOCK, -.055, .39, s*.199, .596, .143, .143, .617)
            bone("horn-tip$s", SMOOTH_SANDSTONE, .326, .629, s*.243, .374, .075, .09, .383)
            bone("tusk$s", BONE_BLOCK, -.958, -.238, s*.151, .075, .223, .076, .274)
            bone("tooth$s", BONE_BLOCK, -.715, -.214, s*.151, .058, .145, .063, -.163)
        }
    }
}
