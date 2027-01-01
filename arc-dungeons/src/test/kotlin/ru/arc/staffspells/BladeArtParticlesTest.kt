package ru.arc.staffspells

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import org.bukkit.Location
import org.bukkit.Particle
import org.joml.Vector3f
import ru.arc.eliteloot.BladeStyle
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

class BladeArtParticlesTest : FreeSpec({
    val frame = BladeFrame(Location(null, 19.0, 40.0, -7.0, -72f, 85f))
    fun plan(style: BladeStyle, distance: Double = 0.0, move: BladeMove = BladeMove.AWAKENED): BladeArtPlan {
        val target = BladeContact(UUID.randomUUID(), Vector3f(0f, 0f, 1f), bladeContactTick(style, move, 0))
        return BladeArtPlan(frame, BladeGrip(style, style.id, 0), move, listOf(target), frame.at(.0, distance))
    }
    fun trace(plan: BladeArtPlan, age: Int) = bladeArtTrail(plan, age).map {
        frame.local(frame.origin.clone().add(it.offset))
    }

    "a wall-shortened dash and the two circular boundaries use the combat frame after a turn" {
        val rift = plan(BladeStyle.RIFT, 1.35)
        val banks = trace(rift, 0)
        (banks.size == 26 && banks.all { abs(abs(it.x) - .95f) < .001f }) shouldBe true
        (abs(banks.minOf { it.z } - .15f) < .001f && abs(banks.maxOf { it.z } - 1.35f) < .001f) shouldBe true
        for ((style, radius) in listOf(BladeStyle.LOTUS to 3.25f, BladeStyle.DRAGON to 3.6f)) {
            val art = plan(style)
            for (age in 0 until art.contacts.single().tick step 6) {
                val rim = trace(art, age)
                (rim.size == 40 && rim.all { abs(hypot(it.x, it.z) - radius) < .001f }) shouldBe true
                rim.all { bladeInArea(style, Vector3f(it).mul(.999f), 0f) &&
                    !bladeInArea(style, Vector3f(it).mul(1.001f), 0f) } shouldBe true
            }
        }
    }

    "the fire wave reaches the full width and depth of every damage band even after a short leap" {
        val art = plan(BladeStyle.PHOENIX, 1.25)
        for ((age, depth) in listOf(12 to 1.5f, 14 to 2.2f, 16 to 3.2f, 18 to 3.8f)) {
            bladeContactTick(art.style, art.move, 0, depth) shouldBe age
            val crest = trace(art, age)
            (crest.isNotEmpty() && crest.all { abs(it.z - 1.25f - depth) < .001f }) shouldBe true
            // Particles arrive immediately. The display packet must leave one tween earlier.
            val pose = bladeArtPacketAge(age - StaffSpellDisplayEffects.FRAME_TICKS, art.move)
            val lip = bladeArtParts(art.style, pose, art.move, art.points, art.finish)
                .filter { it.identity!!.startsWith("phoenix:lip:") }
            (lip.size == 4 && lip.all { abs(it.center.z - crest.first().z) < .001f && it.scale.y > .1f }) shouldBe true
            val width = .84f + .62f * depth
            (abs(crest.minOf { it.x } + width) < .001f && abs(crest.maxOf { it.x } - width) < .001f) shouldBe true
            if (age < 18) bladeContactTick(art.style, art.move, 0, depth + .001f) shouldBe age + 2
        }
        val end = Vector3f(0f, 0f, 2.4f)
        val wings = bladePhoenixArt(16, art.move, art.points, end).filter { it.identity!!.contains(":wing:") }
        wings.all { it.center.y > 1.93f } shouldBe true
    }

    "the next wolf leg starts on the previous safe landing, not on the mob or at the caster" {
        val art = plan(BladeStyle.WOLF).copy(contacts = listOf(
            BladeContact(UUID.randomUUID(), Vector3f(0f, 0f, 2f), 4, frame.at(.0, 1.05)),
            BladeContact(UUID.randomUUID(), Vector3f(-2f, 0f, 3f), 10, frame.at(-1.3, 2.3)),
        ))
        trace(art, 4) shouldBe emptyList()
        val leg = trace(art, 6)
        (abs(leg.first().z - 1.05f) < .001f && abs(leg.last().x + 2f) < .001f) shouldBe true
        trace(art, 10) shouldBe emptyList()
    }

    "the counter has no area warning and all feedback remains bounded and typed" {
        for (style in BladeStyle.entries) for (move in BladeMove.entries) {
            val art = plan(style, 2.0, move)
            bladeArtPacketAge(0, move) shouldBe 0
            bladeArtPacketAge(move.duration - 2, move) shouldBe move.duration - 2
            bladeArtPacketAge(move.duration, move) shouldBe move.duration
            val splash = bladeContactSparks(style, move)
            (splash.size in 1..20 && splash.any { it.count == 0 && it.speed > .0 }) shouldBe true
            for (age in 0..move.duration step 2) {
                val marks = bladeArtTrail(art, age)
                if (move == BladeMove.COUNTER || age == move.duration) marks shouldBe emptyList()
                (marks.size <= 40) shouldBe true
                (splash + marks).all { it.particle.dataType == Void::class.java ||
                    it.particle == Particle.DUST_COLOR_TRANSITION && it.data is Particle.DustTransition } shouldBe true
            }
        }
    }
})
