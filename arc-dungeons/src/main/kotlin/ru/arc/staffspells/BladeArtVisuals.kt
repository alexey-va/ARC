package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import ru.arc.eliteloot.BladeStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Birth is immediate. Later packets describe the pose at the end of the client's two-tick tween. */
internal fun bladeArtPacketAge(age: Int, move: BladeMove): Int {
    val step = StaffSpellDisplayEffects.FRAME_TICKS
    return if (age in 1 until move.duration - step) age + step else age
}

/** Local feet coordinates, +Z forward. Scene playback and the offline gallery use this same dispatch. */
internal fun bladeArtParts(style: BladeStyle, age: Int, move: BladeMove, points: List<Vector3f>,
    end: Vector3f): List<StaffDisplayPart> = when (style) {
    BladeStyle.RIFT -> bladeRiftArt(age, move, points, end)
    BladeStyle.PHOENIX -> bladePhoenixArt(age, move, points, end)
    BladeStyle.LOTUS -> bladeLotusArt(age, move, points, end)
    BladeStyle.WOLF -> bladeWolfArt(age, move, points, end)
    BladeStyle.DRAGON -> bladeDragonArt(age, move, points, end)
}

/** The crossed edges flash only on confirmed contact. The two guards then recoil in opposite directions. */
internal fun bladeGuardParts(age: Int): List<StaffDisplayPart> {
    if (age !in 0..7) return emptyList()
    val p = age / 8f
    val fade = 1f - p * p
    return buildList(20) {
        for (side in listOf(-1, 1)) {
            val q = Quaternionf().rotateZ(side * (.78f + p * .44f))
            val center = Vector3f(-side * p * .54f, 1.17f - p * .23f, 1.42f + side * .065f)
            fun edge(id: String, mat: Material, dy: Float, w: Float, h: Float) {
                val at = Vector3f(0f, dy * fade, 0f).rotate(q).add(center)
                add(StaffDisplayPart(mat, at, Vector3f(w, h, .066f).mul(fade), q,
                    identity = "guard:$side:$id"))
            }
            edge("blade", Material.IRON_BLOCK, .115f, .103f, 1.05f)
            edge("tip", Material.SEA_LANTERN, .68f, .065f, .1f)
            edge("hilt", Material.GOLD_BLOCK, -.41f, .37f, .083f)
            edge("grip", Material.POLISHED_BLACKSTONE, -.59f, .08f, .29f)
        }
        repeat(12) { i ->
            val theta = i * (PI / 6) + .13
            val radius = .14 + (1 - (1 - p) * (1 - p)) * (if (i % 2 == 0) 1.04 else .72)
            val at = Vector3f((cos(theta) * radius).toFloat(), (1.17 + sin(theta) * radius - p * p * .21).toFloat(),
                1.37f - (i % 3) * .09f * p)
            add(StaffDisplayPart(if (i % 3 == 0) Material.SEA_LANTERN else Material.GOLD_BLOCK, at,
                Vector3f(.28f * (1 - p), .054f * fade, .046f * fade),
                Quaternionf().rotateZ(theta.toFloat()), identity = "guard:spark:$i"))
        }
    }
}
