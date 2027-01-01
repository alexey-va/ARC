package ru.arc.staffspells

import org.bukkit.Material
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val STAFF_FAULT_VEIL_ID = "fault:q:veil"

/** A five-tooth ridge on the registered barrier plane. Recast launches the same tips along its normal. */
internal fun staffFaultBarrierParts(ageTicks: Int, yawRadians: Double) =
    faultTeeth(ageTicks.coerceAtLeast(0), yawRadians, released = false)

internal fun staffFaultBarrierShatterParts(ageTicks: Int, yawRadians: Double) =
    faultTeeth(ageTicks.coerceAtLeast(0), yawRadians, released = true)

private fun faultTeeth(age: Int, yaw: Double, released: Boolean): List<StaffDisplayPart> {
    val face = Quaternionf().rotationY(yaw.takeIf(Double::isFinite)?.toFloat() ?: 0f)
    val ground = if (released) 1f - smoothStaffConjuration(age / 5.0).toFloat() else 1f
    val pulse = (.5 + .5 * cos(age * PI / 5.25)).toFloat()
    return buildList(47) {
        // The narrow gaps between the teeth still stop magic at eye level. Show the real plane
        // with a thin translucent film and let it vanish the instant the teeth are launched.
        add(StaffDisplayPart(Material.PURPLE_STAINED_GLASS, Vector3f(0f, 1.4f, 0f),
            Vector3f(4.4f, 2.8f, .022f), Quaternionf(face), visible = !released, identity = STAFF_FAULT_VEIL_ID))
        fun seam(i: Int) = face.transform(Vector3f((i - 3) * .72f, .05f, if (i % 2 == 0) -.46f else -.68f))
        repeat(6) { i ->
            val w = (.064f + .035f * pulse) * ground.coerceAtLeast(.01f)
            add(conjurationLink("fault:q:seam:$i", Material.AMETHYST_BLOCK, seam(i), seam(i + 1), w, w)
                .copy(visible = ground > .01f))
        }
        fun tooth(i: Int, x: Float, lean: Float, height: Float, depth: Float, width: Float, lag: Double) {
            val rise = if (released) 1f else smoothStaffConjuration((age - lag) / 4.4).toFloat()
            val u = if (released) ((age - lag * .65) / 4.2).coerceIn(0.0, 1.0).toFloat() else 0f
            val shot = u * (1.55f - .55f * u)
            val breakUp = if (released) smoothStaffConjuration((age - 2.5 - lag) / 8.0).toFloat() else 0f
            val size = (.43f + .57f * rise) * (1f - .32f * shot) * (1f - .95f * breakUp)
            val root = Vector3f(x, .05f, -.3f)
                .lerp(Vector3f(x + lean * .6f, .83f + (height - 1.42f) * .53f, 1.84f), shot)
            val tip = Vector3f(x + lean, (.24f + .76f * rise) * height, depth * (.3f + .7f * rise))
                .lerp(Vector3f(x + lean * 1.35f, 1.02f + (height - 1.42f) * .74f, 2.94f), shot)
            val direction = Vector3f(tip).sub(root)
            val length = direction.length() * (1f - .91f * breakUp)
            val pivot = face.transform(root.lerp(tip, .5f)).add(0f, .22f * sin(shot * PI).toFloat() - .55f * breakUp, 0f)
            val q = Quaternionf(face).mul(Quaternionf().rotationTo(Vector3f(0f, 1f, 0f), direction.normalize()))
                .rotateY(lean * .74f).rotateX(breakUp * if (i % 2 == 0) 1.5f else -1.5f)
            val w = size * width
            fun point(a: Float, h: Float, d: Float) = q.transform(Vector3f(a * w, (h - .5f) * length, d * w)).add(pivot)
            fun cut(id: String, mat: Material, from: Float, to: Float, scale: Float) {
                add(StaffDisplayPart(mat, point(0f, (from + to) * .5f, 0f),
                    Vector3f(w * scale, length * (to - from), .74f * w * scale), Quaternionf(q),
                    identity = "fault:q:tooth:$i:$id"))
            }
            cut("heel", Material.OBSIDIAN, 0f, .49f, 1f)
            cut("ridge", Material.CRYING_OBSIDIAN, .47f, .73f, .71f)
            cut("edge", Material.OBSIDIAN, .71f, .89f, .43f)
            cut("tip", Material.AMETHYST_BLOCK, .88f, 1f, .2f)
            val end = point(0f, 1.01f, 0f)
            val bend = point(-.25f, .43f, -.39f)
            val thickness = (.066f + .03f * pulse) * size
            add(conjurationLink("fault:q:vein:$i:base", Material.PURPLE_CONCRETE,
                point(.23f, .1f, -.39f), bend, thickness, thickness))
            add(conjurationLink("fault:q:vein:$i:tip", Material.AMETHYST_BLOCK,
                bend, end, thickness, thickness))
            add(conjurationLink("fault:q:vein:$i:side", Material.AMETHYST_BLOCK,
                point(-.52f, .44f, -.15f), end, thickness, thickness))
            val glint = point(-.52f, .27f + .61f * pulse, -.4f)
            add(StaffDisplayPart(Material.PEARLESCENT_FROGLIGHT, glint,
                Vector3f(.09f, .22f, .09f).mul(size), Quaternionf(q), identity = "fault:q:glint:$i"))
        }
        tooth(0, -1.72f, -.16f, 2.31f, 1.08f, .77f, 1.31)
        tooth(1, -1.03f, -.21f, 1.39f, 1.11f, .65f, 0.0)
        tooth(2, -.26f, .11f, .99f, 1.48f, .65f, .46)
        tooth(3, .61f, .14f, 2.65f, 1.48f, .85f, .91)
        tooth(4, 1.56f, .36f, 1.74f, 1.12f, .78f, 1.68)
    }
}

internal fun staffMarkTetherParts(ageTicks: Int, targetOffset: org.bukkit.util.Vector): List<StaffDisplayPart> =
    markTether(ageTicks, finiteTetherEnd(targetOffset), 0)

internal fun staffMarkTetherBreakParts(ageTicks: Int, targetOffset: org.bukkit.util.Vector,
    heldTicks: Int = 30): List<StaffDisplayPart> =
    if (ageTicks !in 0 until 12) emptyList() else markTether(heldTicks, finiteTetherEnd(targetOffset), ageTicks)

/** The cuff axes follow the actual displacement. Both halves meet exactly before the snap. */
private fun markTether(age: Int, end: Vector3f, broken: Int): List<StaffDisplayPart> = buildList(32) {
    val along = Vector3f(end.x, 0f, end.z)
    if (along.lengthSquared() > .0001f) along.normalize() else along.set(1f, 0f, 0f)
    val across = Vector3f(-along.z, 0f, along.x)
    val snap = smoothStaffConjuration(broken / 3.5).toFloat()
    val recoil = snap + .14f * sin(PI * (broken / 5.0).coerceIn(0.0, 1.0)).toFloat()
    val fade = (1.0 - smoothStaffConjuration((broken - 4.0) / 8.0)).toFloat()
    val tension = (end.length() / 3f).coerceAtMost(1f) * (1f - snap)
    val middle = Vector3f(end).mul(.5f)
    repeat(2) { band ->
        val side = if (band == 0) -1f else 1f
        val pivot = if (band == 0) Vector3f(0f, -.55f, 0f) else Vector3f(end).add(0f, .55f, 0f)
        fun rim(i: Int): Vector3f {
            val a = (i - .5) * PI / 4 - side * age * .028
            val x = cos(a).toFloat() * (.97f + .40f * tension) - side * tension * .42f
            val z = sin(a).toFloat() * (.97f - .32f * tension)
            return Vector3f(pivot).fma(side * recoil * .57f + x * fade, along).fma(z * fade, across)
                .add(0f, side * recoil * (.25f * sin(a).toFloat() - .23f), 0f)
        }
        val width = (.233f - .082f * tension) * fade
        repeat(8) { i ->
            val start = rim(i)
            val hot = tension > .38f && side * Vector3f(start).sub(pivot).dot(along) < -.45f
            val material = if (hot) Material.PURPUR_BLOCK else if (i % 4 == 0) Material.AMETHYST_BLOCK
                else Material.CRYING_OBSIDIAN
            add(conjurationLink("mark:q:ring:$band:$i", material, start, rim(i + 1), width, width))
        }
        fun strand(i: Int): Vector3f {
            val t = i / 4f
            return Vector3f(pivot).lerp(middle, t * (1f - .83f * recoil))
                .fma(side * recoil * .57f, along)
                .fma(side * .125f * sin(PI * t).toFloat() * (1f - tension), across)
                .add(0f, side * .53f * sin(t * 1.7f) * sin(PI * snap).toFloat(), 0f)
        }
        val rope = (.181f - .064f * tension) * fade
        repeat(4) { i ->
            val start = strand(i)
            val finish = strand(i + 1)
            val material = if (i == 3 && tension > .5f) Material.PEARLESCENT_FROGLIGHT
                else if (i % 2 == 0) Material.AMETHYST_BLOCK else Material.PURPLE_STAINED_GLASS
            add(conjurationLink("mark:q:tether:$band:$i", material, start, finish, rope, rope))
            val glint = (.065f * tension * fade).coerceAtLeast(.001f)
            add(conjurationLink("mark:q:glint:$band:$i", Material.PEARLESCENT_FROGLIGHT,
                start.fma(-.072f, across).add(0f, .056f, 0f), finish.fma(-.072f, across).add(0f, .056f, 0f),
                glint, glint).copy(visible = tension > .08f))
        }
    }
}

private fun finiteTetherEnd(offset: org.bukkit.util.Vector): Vector3f {
    if (!offset.lengthSquared().isFinite()) return Vector3f()
    return Vector3f(offset.x.toFloat(), offset.y.toFloat(), offset.z.toFloat()).apply {
        if (lengthSquared() > 4.5f * 4.5f) normalize().mul(4.5f)
    }
}

/** Two hinged half-shells separate along the white seam. The six-point rime outlasts the chips. */
internal fun staffFrostThawParts(ageTicks: Int, yaw: Float = 0f): List<StaffDisplayPart> = buildList(36) {
    val open = smoothStaffConjuration((ageTicks - 1) / 4.0).toFloat()
    val thaw = (1.0 - smoothStaffConjuration((ageTicks - 4) / 5.0)).toFloat().coerceAtLeast(.001f)
    val turn = Quaternionf().rotationY(yaw)
    repeat(2) { half ->
        val side = if (half == 0) -1f else 1f
        val hinge = turn.transform(Vector3f(side * (.04f + .99f * open), .07f, -.57f))
        val tilt = Quaternionf(turn).rotateZ(-side * open * 1.1f)
        fun local(x: Float, y: Float, z: Float) = tilt.transform(Vector3f(x, y, z)).add(hinge)
        fun seam(i: Int) = when (i) {
            0 -> local(0f, .05f, -.178f)
            1 -> local(.095f, .57f, -.178f)
            2 -> local(-.045f, .92f, -.178f)
            3 -> local(.12f, 1.43f, -.178f)
            else -> local(0f, 2.03f, -.178f)
        }
        repeat(4) { i ->
            val angle = (side * (i + .5) * PI / 4).toFloat()
            add(StaffDisplayPart(if (i == 0) Material.LIGHT_BLUE_STAINED_GLASS else Material.ICE,
                local(.66f * sin(angle), .99f, .57f - .66f * cos(angle)),
                Vector3f(.532f, 1.97f, .17f).mul(thaw), Quaternionf(tilt).rotateY(-angle),
                visible = thaw > .001f, identity = "frost:q:shell:$half:$i"))
            add(conjurationLink("frost:q:seam:$half:$i", Material.SNOW_BLOCK, seam(i), seam(i + 1),
                .092f * thaw, .082f * thaw).copy(visible = thaw > .001f))
        }
    }
    val split = smoothStaffConjuration(ageTicks / 9.0).toFloat()
    val debris = (smoothStaffConjuration(ageTicks / 3.0) *
        (1 - smoothStaffConjuration((ageTicks - 7) / 6.0))).toFloat().coerceAtLeast(.001f)
    repeat(8) { i ->
        val a = i * PI / 4 + .25
        val radius = .58f + split * (1.48f + i % 3 * .28f)
        val lift = .46f + (1.1f + i % 3 * .37f) * sin(PI * split).toFloat()
        add(StaffDisplayPart(if (i % 2 == 0) Material.PACKED_ICE else Material.BLUE_ICE,
            Vector3f(cos(a).toFloat() * radius, lift, sin(a).toFloat() * radius),
            Vector3f(.43f, .83f + i % 3 * .18f, .38f).mul(debris),
            Quaternionf().rotationY((PI / 2 - a).toFloat()).rotateX(.18f + 1.64f * split)
                .rotateZ((if (i % 2 == 0) 1f else -1f) * (.25f + split)),
            visible = debris > .001f, identity = "frost:q:shard:$i"))
    }
    val ice = ((.58 + .42 * smoothStaffConjuration(ageTicks / 4.0)) *
        (1 - smoothStaffConjuration((ageTicks - 12) / 4.0))).toFloat().coerceAtLeast(.001f)
    repeat(6) { i ->
        val a = i * PI / 3 + .26
        fun arm(r: Float) = Vector3f(cos(a).toFloat() * r * ice, .046f, sin(a).toFloat() * r * ice)
        val join = arm(.79f)
        add(conjurationLink("frost:q:rime:$i", Material.PACKED_ICE, arm(.08f), arm(1.49f), .15f * ice, .096f * ice))
        add(conjurationLink("frost:q:fork:$i", Material.SNOW_BLOCK, join,
            Vector3f(join).add(cos(a + .88).toFloat() * .49f * ice, 0f, sin(a + .88).toFloat() * .49f * ice),
            .12f * ice, .085f * ice))
    }
}

/** A folded bud opens at the seed, independently of the rooted target's offset within the trap. */
private fun MutableList<StaffDisplayPart>.novaBud(age: Int, opening: Int) {
    val breath = .027f * sin(age * .4f)
    val open = smoothStaffConjuration(opening / 2.8).toFloat()
    val bud = (1.0 - smoothStaffConjuration((opening - 2) / 4.0)).toFloat().coerceAtLeast(.001f)
    repeat(8) { i ->
        val angle = i * PI / 4
        fun point(r: Float, y: Float) = Vector3f(cos(angle).toFloat() * r, y, sin(angle).toFloat() * r)
        val stem = point(.15f, .13f)
        val knee = point(.44f + open * .39f, .51f - .26f * open)
        val tip = point(.18f + breath + open * 1.14f, .91f + (i % 2) * .09f - open * .76f)
        fun petal(slot: Int, material: Material, start: Vector3f, end: Vector3f, width: Float) {
            add(conjurationLink("nova:q:petal:$i:$slot", material, start, end, width * bud, width * bud)
                .copy(visible = bud > .001f))
        }
        petal(0, if (i % 2 == 0) Material.FLOWERING_AZALEA_LEAVES else Material.MOSS_BLOCK, stem, knee, .29f)
        petal(1, if (i % 2 == 0) Material.LIME_CONCRETE else Material.FLOWERING_AZALEA_LEAVES, knee, tip, .241f)
        petal(2, if (i % 2 == 0) Material.VERDANT_FROGLIGHT else Material.PINK_CONCRETE,
            point(.315f + open * .39f, knee.y + .05f), Vector3f(tip).add(0f, .082f, 0f), .159f)
    }
}

internal fun staffNovaSeedParts(ageTicks: Int): List<StaffDisplayPart> = buildList(37) {
    val armed = smoothStaffConjuration(ageTicks / 8.0)
    repeat(12) { index ->
        val angle = index * PI / 6.0
        val radius = 1.30 * armed
        add(conjurationPart("nova:q:seed:ring:$index", if (index % 3 == 0) Material.DARK_OAK_WOOD
            else Material.MOSS_BLOCK,
            (cos(angle) * radius).toFloat(), (.16 + index % 3 * .07).toFloat(), (sin(angle) * radius).toFloat(),
            .28f, (.20 + armed * .12).toFloat(), .62f,
            0.0, if (index % 2 == 0) .12f else -.12f, localYaw = -angle))
    }
    novaBud(ageTicks, 0)
    add(StaffDisplayPart(Material.PEARLESCENT_FROGLIGHT, Vector3f(0f, .66f + .027f * sin(ageTicks * .4f), 0f),
        Vector3f(.44f), Quaternionf().rotationY(.785f), identity = "nova:q:seed:heart"))
}

internal fun staffNovaSeedBloomParts(ageTicks: Int, caught: Vector3f? = Vector3f(),
    heldTicks: Int = 0): List<StaffDisplayPart> {
    if (ageTicks !in 0 until 14) return emptyList()
    val bloom = smoothStaffConjuration(ageTicks / 5.0).toFloat()
    val fade = (1 - smoothStaffConjuration((ageTicks - 8) / 6.0)).toFloat()
    val growth = (bloom * fade).coerceAtLeast(.001f)
    return buildList(48) {
        novaBud(heldTicks + ageTicks, ageTicks)
        if (caught != null) repeat(6) { i ->
            val a = i * PI / 3 + .19
            val h = smoothStaffConjuration((ageTicks - (i % 2) * .6) / 3.7).toFloat()
            val grip = smoothStaffConjuration((ageTicks - 2) / 3.5).toFloat()
            fun point(angle: Double, r: Float, y: Float) =
                Vector3f(cos(angle).toFloat() * r, y, sin(angle).toFloat() * r)
            val foot = point(a, 1.31f, .08f)
            val knee = Vector3f(foot).lerp(point(a + .19, .85f, .138f + .25f * grip).fma(.5f, caught), h)
            val tip = point(a + .42 * grip, .31f + .82f * (1f - grip), .11f + .54f * grip).add(caught)
            val size = (h * fade).coerceAtLeast(.001f)
            add(conjurationLink("nova:q:grip:$i:root", Material.DARK_OAK_WOOD, foot, knee, .166f * size, .166f * size))
            add(conjurationLink("nova:q:grip:$i:tip", Material.MOSS_BLOCK, knee, Vector3f(knee).lerp(tip, h),
                .125f * size, .125f * size))
        }
        repeat(4) { i ->
            val a = i * PI / 2 + .38
            fun point(r: Float, y: Float) = Vector3f(cos(a).toFloat() * r, y, sin(a).toFloat() * r)
            val foot = point(1.32f, .12f)
            val tip = point(.38f + bloom * 1.37f, .13f + bloom * 2.2f)
            add(conjurationLink("nova:q:bloom:$i:shoot", Material.MOSS_BLOCK, foot, tip,
                .225f * growth, .24f * growth))
            add(StaffDisplayPart(Material.FLOWERING_AZALEA_LEAVES, Vector3f(tip).add(0f, -.08f, 0f),
                Vector3f(.65f, .34f, .76f).mul(growth), Quaternionf().rotateY(-a.toFloat()).rotateZ(.3f),
                identity = "nova:q:bloom:$i:leaf"))
            add(StaffDisplayPart(if (i % 2 == 0) Material.VERDANT_FROGLIGHT else Material.PINK_STAINED_GLASS,
                Vector3f(tip).add(0f, .2f, 0f), Vector3f(.24f, .36f, .26f).mul(growth),
                Quaternionf().rotateY(a.toFloat()).rotateZ(.45f), identity = "nova:q:bloom:$i:flower"))
        }
    }
}

internal fun staffGaleCorridorParts(ageTicks: Int, length: Double = 6.5, halfWidth: Double = 2.0,
    yawRadians: Double = 0.0): List<StaffDisplayPart> {
    val age = ageTicks.coerceAtLeast(0)
    val reach = length.takeIf(Double::isFinite)?.coerceIn(3.0, 8.0) ?: 6.5
    val width = halfWidth.takeIf(Double::isFinite)?.coerceIn(1.0, 2.5) ?: 2.0
    val facing = Quaternionf().rotationY(yawRadians.toFloat())
    val sweep = smoothStaffConjuration(age / 10.0)
    val fade = 1.0 - smoothStaffConjuration((age - 10.0) / 10.0)
    val parts = ArrayList<StaffDisplayPart>(24)
    repeat(3) { stream ->
        // A bounded wind packet crosses local +X, the same direction as the tick-7 impulse.
        // Its trailing and leading tips stay within the fixed corridor throughout the sweep.
        fun point(t: Double) = Vector3f(
            (-width + sweep * width * 1.20 + t * width * 0.80).toFloat(),
            (0.72 + stream * 0.40 + sin(t * PI) * 0.35 + sin(age * 0.22 + t * PI + stream) * 0.12).toFloat(),
            (reach * (0.28 + stream * 0.29) + cos(t * PI + stream * 0.30) * 0.55).toFloat(),
        )
        repeat(8) { index ->
            val from = point(index / 8.0)
            val to = point((index + 1) / 8.0)
            val delta = Vector3f(to).sub(from)
            val rotation = Quaternionf().rotationTo(Vector3f(0f, 0f, 1f), Vector3f(delta).normalize())
            parts += StaffDisplayPart(
                if (index == 7) Material.SEA_LANTERN else if (stream == 1) Material.WHITE_STAINED_GLASS else Material.LIGHT_BLUE_STAINED_GLASS,
                facing.transform(Vector3f(from).add(to).mul(0.5f)),
                Vector3f(0.07f, (0.20 + sin((index + 0.5) * PI / 8.0) * 0.55).toFloat(), delta.length() + 0.025f)
                    .mul(fade.toFloat().coerceAtLeast(.001f)),
                Quaternionf(facing).mul(rotation),
                identity = "gale:q:corridor:$stream:$index",
            )
        }
    }
    return parts
}

internal fun staffTideCapsuleParts(ageTicks: Int): List<StaffDisplayPart> =
    tideGlobe(ageTicks.coerceAtLeast(0), release = null, broken = false)

internal fun staffTideCapsuleReleaseParts(ageTicks: Int): List<StaffDisplayPart> =
    staffTideCapsuleReleaseParts(ageTicks, STAFF_TIDE_CAPSULE_TICKS)

internal fun staffTideCapsuleReleaseParts(ageTicks: Int, held: Int): List<StaffDisplayPart> {
    if (ageTicks !in 0 until 10) return emptyList()
    return tideGlobe(held, ageTicks, broken = held < STAFF_TIDE_CAPSULE_TICKS)
}

internal const val STAFF_TIDE_CAPSULE_TICKS = 25

/** Seven rising streams meet at the pole. Only a broken prison throws water sideways. */
private fun tideGlobe(held: Int, release: Int?, broken: Boolean): List<StaffDisplayPart> {
    val drain = release ?: 0
    val rise = smoothStaffConjuration(held / 6.9)
    val runoff = (drain / 7.4).coerceAtMost(1.0)
    val fall = runoff * runoff
    val open = if (broken) smoothStaffConjuration(drain / 4.0) else 0.0
    val fade = (1 - smoothStaffConjuration((drain - 5.0) / 5)).toFloat()
    val radius = 1.245 + .037 * sin(.49 * held)
    val name = if (release == null) "tide:q:capsule" else "tide:q:release"
    return buildList(48) {
        repeat(7) { strand ->
            val phase = 2 * PI * strand / 7 - .143 * held - .087 * drain
            val lead = .21 + .79 * smoothStaffConjuration((held - .24 * (strand % 3)) / (5.8 + .46 * (strand % 3)))
            fun point(u: Double): Vector3f {
                val f = u * lead
                val lat = .052 + 3.03 * f
                val angle = phase + 3.08 * f + .22 * sin(5.2 * f - .28 * held + strand * 1.07)
                val y = .053 + radius * (1 - cos(lat)) - (2.71 + .1 * sin(strand * 5.0)) * fall + .24 * sin(open * PI)
                val wet = (1 - smoothStaffConjuration((y - .012) / .28)) * runoff
                val reach = radius * sin(lat) + .87 * (1 - rise) * u + .08 * fall
                val r = reach + (.21 + .88 * f + .6 * fall - reach) * wet + open * (1.14 + u * .36)
                return Vector3f((cos(angle) * r).toFloat(), y.coerceAtLeast(.055 + strand * .006).toFloat(),
                    (sin(angle) * r).toFloat())
            }
            var start = point(0.0)
            repeat(6) { index ->
                val u = (index + .5) / 6.0
                val end = point((index + 1) / 6.0)
                val crest = sin((u - .031 * held) * PI * 2.88 + strand * 2.12)
                val width = (.108 + .59 * sin(PI * u) + .18 * (1 - rise)) * (.96 + .17 * crest)
                val normal = Vector3f(start).add(end).apply {
                    y = if (start.y < .18f && end.y < .18f) -2f else y - (2 * radius * (1 - fall)).toFloat()
                }
                val part = tideGaleRibbonLink(when {
                    strand % 3 == 0 && index == 4 -> Material.WHITE_STAINED_GLASS
                    strand == 1 || strand == 5 -> Material.CYAN_STAINED_GLASS
                    else -> Material.LIGHT_BLUE_STAINED_GLASS
                }, start, end, width.toFloat(), .069f, normal, "$name:body:$strand:$index")
                part.scale.mul(fade)
                add(part)
                start = end
            }
        }
        repeat(6) { index ->
            val a = index * PI / 3 - .15 * held - .09 * drain
            val height = (.82 + .6 * sin(held * .43 + index * 2.1)) * (1 - fall)
            val r = 1.32 + .27 * sin(.38 * held + index) + .46 * fall + 1.12 * open
            val y = .09 + (height + .37) * rise * (1 - fall)
            add(StaffDisplayPart(if (index % 2 == 0) Material.WHITE_STAINED_GLASS else Material.SEA_LANTERN,
                Vector3f((cos(a) * r).toFloat(), y.toFloat(), (sin(a) * r).toFloat()),
                Vector3f(.095f, .14f, .09f).mul(fade), Quaternionf().rotateY(-a.toFloat()).rotateX(.76f),
                identity = "$name:drop:$index"))
        }
    }
}

/** The flip unlocks the second Q. Waiting out the window simply drains the sand. */
internal fun staffRequiemHourglassParts(ageTicks: Int, yawRadians: Double = 0.0): List<StaffDisplayPart> =
    requiemGlass(ageTicks, yawRadians, null, 4.1)

internal fun staffRequiemImpactParts(ageTicks: Int, radius: Double = 4.0, heldAge: Int = 42,
    yawRadians: Double = 0.0): List<StaffDisplayPart> =
    requiemGlass(heldAge, yawRadians, ageTicks, radius.takeIf(Double::isFinite)?.coerceIn(2.0, 5.0) ?: 4.1)

private fun requiemGlass(heldAge: Int, yaw: Double, release: Int?, reach: Double): List<StaffDisplayPart> {
    if (release != null && release !in 0 until 14) return emptyList()
    val age = heldAge.coerceAtLeast(0)
    val flip = smoothStaffConjuration((age - 2) / 14.0)
    val turn = PI * (1.0 - flip)
    val heading = yaw.takeIf(Double::isFinite)?.toFloat()?.takeIf(Float::isFinite) ?: 0f
    val frame = Quaternionf().rotationY(heading).rotateZ(turn.toFloat())
    val size = ((.32 + .62 * smoothStaffConjuration(age / 8.0)) *
        smoothStaffConjuration((74 - age) / 8.0)).toFloat().coerceAtLeast(.001f)
    val pivot = (4.29 + .29 * sin(turn) + .065 * sin(age * .25)).toFloat()
    val flow = smoothStaffConjuration((age - 15) / 31.0).toFloat()
    val shot = (release ?: 0) / 13f
    val fade = (1.0 - smoothStaffConjuration((shot - .35) / .64)).toFloat().coerceAtLeast(.001f)
    val parts = ArrayList<StaffDisplayPart>(if (release == null) 37 else 32)

    // The impact starts with the exact held pose, even for an early recast.
    // These same 24 pieces then separate under gravity, without a second shell.
    fun piece(id: String, mat: Material, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float,
        roll: Float = 0f) {
        val center = frame.transform(Vector3f(x, y, z).mul(size)).add(0f, pivot, 0f)
        val rotation = Quaternionf(frame).rotateZ(roll)
        if (shot > 0f) {
            val i = parts.size
            val a = heading + i * 2.4f
            val speed = shot * reach.toFloat() * (.62f + .084f * (i % 5))
            center.add(sin(a) * speed, shot * (1.48f + .47f * (i % 6) - 7.55f * shot), cos(a) * speed)
            rotation.rotateX(shot * (2 + i % 4)).rotateZ(shot * (i % 7 - 3))
            center.y = maxOf(center.y, .52f * maxOf(w, h, d) * size * fade)
        }
        parts += StaffDisplayPart(mat, center, Vector3f(w, h, d).mul(size * fade), rotation,
            identity = "requiem:q:glass:$id")
    }
    repeat(2) { i ->
        val s = if (i == 0) -1f else 1f
        piece("cap:$i", Material.POLISHED_BLACKSTONE, 0f, s * 1.814f, 0f, 3.17f, .236f, 2.21f)
        piece("rim:$i", Material.GOLD_BLOCK, 0f, s * 1.676f, 0f, 3.25f, .122f, 2.29f)
        piece("post:$i", Material.GOLD_BLOCK, s * 1.438f, 0f, 0f, .147f, 3.46f, .166f)
        piece("pivot:$i", if (age in 18..46) Material.OCHRE_FROGLIGHT else Material.AMETHYST_BLOCK,
            s * 1.438f, 0f, -.012f, .36f, .36f, .293f, (PI / 4).toFloat())
        piece("flask:$i", Material.LIGHT_BLUE_STAINED_GLASS, 0f, s * 1.242f, 0f, 1.824f, .751f, 1.72f)
        piece("taper:$i", Material.WHITE_STAINED_GLASS, 0f, s * .633f, 0f, 1.136f, .493f, 1.11f)
        piece("neck:$i", Material.WHITE_STAINED_GLASS, 0f, s * .216f, 0f, .499f, .416f, .491f)
        repeat(2) { edge ->
            val x = if (edge == 0) -1f else 1f
            piece("edge:$i:$edge", Material.SEA_LANTERN, x * .528f, s * .51f, -.235f,
                .084f, 1.127f, .09f, -x * s * .751f)
        }
        val fill = (if (i == 0) flow else 1f - flow).coerceAtLeast(.001f)
        val surface = if (i == 0) 1.581f - fill * .293f else 1.321f - flip.toFloat() * .28f
        piece("sand:$i", Material.GOLD_BLOCK, 0f, s * surface, 0f, 1.40f * fill, .541f * fill, 1.28f * fill)
        piece("heap:$i", Material.OCHRE_FROGLIGHT, 0f, s * (surface - .34f * fill), 0f,
            .802f * fill, .204f * fill, .795f * fill)
    }
    piece("waist", Material.GOLD_BLOCK, 0f, 0f, 0f, .442f, .142f, .437f)
    val stream = if (age in 16..45) .072f else .001f
    piece("stream", Material.OCHRE_FROGLIGHT, 0f, -.114f * flow, 0f, stream, 1.96f - .29f * flow, stream)

    if (release == null) {
        val grow = size * smoothStaffConjuration(age / 9.0).toFloat().coerceAtLeast(.001f)
        repeat(12) { i ->
            val a = heading + (i * PI / 6).toFloat()
            val large = i % 3 == 0
            val r = reach.toFloat() - if (large) .4f else .27f
            parts += StaffDisplayPart(if (large) Material.GOLD_BLOCK else Material.QUARTZ_BLOCK,
                Vector3f(sin(a) * r, .068f, cos(a) * r), Vector3f(if (large) .259f else .153f,
                    .099f, if (large) .736f else .416f).mul(grow), Quaternionf().rotationY(a),
                identity = "requiem:q:clock:$i")
        }
        val a = heading + (2 * PI * ((age - 18) / 28.0).coerceIn(0.0, 1.0)).toFloat()
        parts += StaffDisplayPart(Material.GOLD_BLOCK, Vector3f(sin(a) * 1.94f, .11f, cos(a) * 1.94f),
            Vector3f(.118f, .068f, 2.89f).mul(grow), Quaternionf().rotationY(a),
            visible = age in 18..46, identity = "requiem:q:hand")
    } else {
        repeat(8) { i ->
            val a = heading + (i * PI / 4).toFloat()
            val r = reach.toFloat() * (.5f + .5f * shot)
            val length = (reach.toFloat() * (1 - shot)).coerceAtLeast(.001f)
            parts += StaffDisplayPart(if (i % 2 == 0) Material.OCHRE_FROGLIGHT else Material.GOLD_BLOCK,
                Vector3f(sin(a) * r, .092f + .18f * sin(shot * PI.toFloat()), cos(a) * r),
                Vector3f(.145f * fade, .088f * fade, length),
                Quaternionf().rotationY(a).rotateZ(shot * 2f), identity = "requiem:q:crack:$i")
        }
    }
    return parts
}

internal fun staffOssuaryJawParts(ageTicks: Int, closing: Boolean = false): List<StaffDisplayPart> {
    val age = ageTicks.coerceAtLeast(0)
    val arm = if (closing) 1.0 else smoothStaffConjuration(age / 6.0)
    val latch = if (closing) 1.0 else smoothStaffConjuration((age - 4.0) / 2.0)
    // The trigger time is not known in advance. Start at the armed pose, slam on the first
    // two-tick keyframe, rebound once, then drive the spent trap back through the floor.
    val snap = if (closing) (age * .5).coerceAtMost(1.0) else 0.0
    val rebound = if (closing) (1.0 - kotlin.math.abs(age - 4) * .5).coerceAtLeast(0.0) else 0.0
    val sink = if (closing) smoothStaffConjuration((age - 5.0) / 3.0) else 0.0
    val hingeY = (.17 - .54 * (1.0 - arm) - 2.83 * sink).toFloat()
    val parts = ArrayList<StaffDisplayPart>(48)
    repeat(2) { jaw ->
        val side = if (jaw == 0) -1.0 else 1.0
        val angle = .04 + .12 * arm + 1.18 * snap * snap - (if (jaw == 0) .27 else .19) * rebound
        val hinge = Quaternionf().rotationZ((side * angle).toFloat())
        fun at(a: Double, h: Double = 0.0, inward: Double = 0.0): Vector3f =
            hinge.transform(Vector3f((side * (2.03 * sin(a) - inward)).toFloat(), h.toFloat(),
                (-1.82 * cos(a)).toFloat())).add(0f, hingeY, 0f)
        val key = "ossuary:q:jaw:$jaw"
        repeat(8) { i ->
            parts += conjurationLink("$key:bone:$i", Material.BONE_BLOCK,
                at(i * PI / 8.0), at((i + 1) * PI / 8.0), .32f, .28f)
        }
        repeat(5) { i ->
            val a = (i + 1 + side * .225) * PI / 6.0
            val h = (.72 + (i + jaw) % 2 * .26) * arm
            val elbow = at(a, .12 + h * .61, .09 * arm)
            val w = (.29 * arm).toFloat().coerceAtLeast(.001f)
            parts += conjurationLink("$key:tooth:$i", Material.BONE_BLOCK, at(a, .12), elbow, w, w)
            parts += conjurationLink("$key:tip:$i", Material.CALCITE, elbow,
                at(a, .12 + h, .34 * arm), w * .5f, w * .5f)
        }
        val z = side.toFloat() * 1.82f
        parts += StaffDisplayPart(Material.POLISHED_BLACKSTONE, Vector3f(0f, hingeY, z),
            Vector3f(.56f, .42f, .46f), Quaternionf(), identity = "$key:pin")
        parts += StaffDisplayPart(Material.SEA_LANTERN, Vector3f(0f, hingeY, z * 1.13f),
            Vector3f(.24f, .18f, .064f).mul(latch.toFloat().coerceAtLeast(.001f)), Quaternionf(),
            identity = "$key:light")
        // Four studs on each lip break loose on impact. They are never reassigned new handles.
        repeat(4) { i ->
            val f = if (closing) ((age - 2.0) / 6.0).coerceIn(0.0, 1.0) else 0.0
            val p = at((i + 1) * PI / 5.0, .12, -.125)
            p.add((side * f * (.72 + i * .18)).toFloat(), (f * (5.7 - 5.1 * f)).toFloat(),
                ((i - 1.5) * f * .81).toFloat())
            val s = (.145 * (1.0 - f)).toFloat().coerceAtLeast(.001f)
            parts += StaffDisplayPart(if (i % 2 == 0) Material.CALCITE else Material.SEA_LANTERN,
                p, Vector3f(s, s * 1.49f, s), Quaternionf(hinge).rotateX((i + f * 5).toFloat()),
                identity = "$key:stud:$i")
        }
    }
    return parts
}

internal fun staffOssuaryJawClosingParts(ageTicks: Int): List<StaffDisplayPart> =
    staffOssuaryJawParts(ageTicks.coerceIn(0, 8), closing = true)

private fun conjurationPart(
    identity: String,
    material: Material,
    x: Float,
    y: Float,
    z: Float,
    sx: Float,
    sy: Float,
    sz: Float,
    yaw: Double,
    roll: Float,
    localYaw: Double = 0.0,
): StaffDisplayPart {
    val orientation = Quaternionf().rotationY(yaw.toFloat())
    val center = orientation.transform(Vector3f(x, y, z))
    val rotation = Quaternionf(orientation).rotateY(localYaw.toFloat()).rotateZ(roll)
    return StaffDisplayPart(material, center, Vector3f(sx, sy, sz), rotation, identity = identity)
}

private fun conjurationLink(identity: String, material: Material, from: Vector3f, to: Vector3f,
    width: Float, height: Float): StaffDisplayPart {
    val delta = Vector3f(to).sub(from)
    val length = delta.length().coerceAtLeast(.001f)
    return StaffDisplayPart(material, Vector3f(from).add(to).mul(.5f),
        Vector3f(width, height, length + .02f), Quaternionf().rotationTo(Vector3f(0f, 0f, 1f),
            if (delta.lengthSquared() > .00001f) delta.normalize() else Vector3f(0f, 0f, 1f)), identity = identity)
}

private fun smoothStaffConjuration(value: Double): Double {
    val t = value.coerceIn(0.0, 1.0)
    return t * t * (3.0 - 2.0 * t)
}
