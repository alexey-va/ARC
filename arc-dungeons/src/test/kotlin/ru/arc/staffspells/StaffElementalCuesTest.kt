package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Material
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.hypot

class StaffElementalCuesTest : FreeSpec({
    "only the next charged icicle flashes in the keyframe before its own launch" {
        val bodies = (0..10).map { staffIcicleChargeParts(1.0, it) }
        for (age in 0..26 step StaffSpellDisplayEffects.FRAME_TICKS) {
            val lit = bodies.indices.filter { slot ->
                val body = bodies[slot]
                val parts = staffReleasedBodyParts(StaffSpell.ICICLE, body, age, slot)
                parts.take(8).map { it.identity } shouldBe body.map { it.identity }
                val glints = parts.count { it.identity!!.startsWith("icicle:glint:") }
                if (glints > 0) {
                    glints shouldBe 2
                    parts[1].material shouldBe Material.SNOW_BLOCK
                } else parts shouldBe body
                glints > 0
            }
            lit shouldBe bodies.indices.filter { staffIcicleLaunchDelay(it) == age + 2 }
        }
    }

    "a low ceiling shortens only the falling object's warning and does not invent an impact" {
        val floor = Location(null, 2.0, 64.0, 6.0)
        val rims = List(3) { i -> StaffLandingCue(i, floor, floor.clone().add(i * 2.0, .5 * i, 0.0)) }
        val zone = rims.flatMap { it.parts(0, meteor = true) }
        zone.size shouldBe 48
        zone.map { it.identity }.distinct().size shouldBe 48
        zone.take(16).all { abs(hypot(it.center.x.toDouble(), it.center.z.toDouble()) - STAFF_METEOR_RADIUS) < .001 } shouldBe true
        rims[0].height = 1.5
        rims[0].parts(2, true).count { it.material == Material.OCHRE_FROGLIGHT } shouldBe 4
        val waiting = rims[1].parts(2, true)
        waiting.map { it.material }.toSet() shouldBe setOf(Material.ORANGE_CONCRETE, Material.YELLOW_CONCRETE)
        waiting.zip(rims[1].parts(6, true)).any { (a, b) -> abs(a.scale.y - b.scale.y) > .15f } shouldBe true
        rims[0].height = 0.0
        rims[0].parts(4, true).all { it.material == Material.MAGMA_BLOCK || it.material == Material.BLACKSTONE } shouldBe true
        rims[0].parts(14, true).isEmpty() shouldBe true
        rims[1].cancelled = true
        rims[1].parts(14, true).isEmpty() shouldBe true
        rims[2].parts(14, true).size shouldBe 16

        val star = StaffLandingCue(1, floor, floor)
        val armed = star.parts(6, false)
        armed.size shouldBe 12
        star.height = 0.0
        star.parts(8, false).count { it.material == Material.SNOW_BLOCK } shouldBe 6
        val split = star.parts(10, false)
        split.map { it.identity } shouldBe armed.map { it.identity }
        split.zip(armed).all { (piece, base) -> piece.center.y > base.center.y + .2f } shouldBe true
        star.parts(14, false).isEmpty() shouldBe true
    }

    "native blast radius extends both the comet rim and each locked meteor warning" {
        val factor = StaffEliteEnchantments.fromContributions(listOf("on_blast_radius_factor" to 1.4)).radiusMultiplier
        val burst = 6.0 * factor // Maximum configured base radius, beyond the old eight-block visual cutoff.
        val rim = staffDisplayParts(StaffSpell.EMBER, 4, 20, 0.0, burst, impact = true)
            .filter { it.identity!!.startsWith("ring:") }
        rim.size shouldBe 14
        rim.all { abs(hypot(it.center.x.toDouble(), it.center.z.toDouble()) -
            burst * kotlin.math.cos(Math.PI / 14)) < .001 } shouldBe true
        val floor = Location(null, 2.0, 64.0, 6.0)
        val radius = STAFF_METEOR_RADIUS * factor
        val cue = StaffLandingCue(1, floor, floor, radius)
        cue.parts(6, meteor = true).all {
            abs(hypot(it.center.x.toDouble(), it.center.z.toDouble()) - radius) < .001
        } shouldBe true
    }

    "radial icicles linger on hit directions while adjacent sectors disappear" {
        val held = BooleanArray(12)
        held[staffIcicleFacet(0.0, -4.0)] = true
        held[staffIcicleFacet(2.0, .1)] = true
        val late = staffIcicleRadialParts(10, held).filter { it.visible }
        late.size shouldBe 6
        late.map { it.identity!!.split(':')[3] }.toSet() shouldBe setOf("9", "0")
        late.count { it.material == Material.SNOW_BLOCK } shouldBe 2
        staffIcicleRadialParts(10).none { it.visible } shouldBe true
        staffIcicleRadialParts(16, held).none { it.visible } shouldBe true
    }

    "thaw leaves frost on the floor and a spent seed sends roots only to a captured target" {
        val thaw = staffFrostThawParts(12)
        thaw.filter { it.identity!!.contains(":shell:") }.none { it.visible } shouldBe true
        thaw.count { it.identity!!.contains(":rime:") && it.center.y < .05f } shouldBe 6
        staffNovaSeedBloomParts(4, null).none { it.identity!!.contains(":grip:") } shouldBe true
        val caught = Vector3f(.8f, .12f, -.34f)
        val tips = staffNovaSeedBloomParts(6, caught).filter { it.identity!!.contains(":grip:") && it.identity!!.endsWith(":tip") }
        tips.size shouldBe 6
        tips.forEach { part ->
            val end = part.rotation.transform(Vector3f(0f, 0f, (part.scale.z - .02f) * .5f)).add(part.center).sub(caught)
            (abs(hypot(end.x.toDouble(), end.z.toDouble()) - .31) < .001) shouldBe true
        }
    }

    "the ember front follows a turn and leaves cold coals on its first step" {
        val points = listOf(Vector3f(), Vector3f(0f, 0f, 1f), Vector3f(1f, 0f, 1f), Vector3f(2f, 0f, 1f))
        val parts = staffEmberTrailParts(points, Vector3f(), 3, 8)
        parts.single { it.identity == "ember:q:ground:0" }.material shouldBe Material.COAL_BLOCK
        parts.single { it.identity == "ember:q:ground:3" }.material shouldBe Material.MAGMA_BLOCK
        val flame = parts.single { it.identity == "ember:q:front:0" }
        (flame.center.x > 2f && abs(flame.center.z - 1f) < .01f) shouldBe true
    }
})
