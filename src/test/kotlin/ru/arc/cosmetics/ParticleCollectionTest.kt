package ru.arc.cosmetics

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class ParticleCollectionTest : StringSpec({
    "only the three configured alias pairs are collapsed and keep their active state" {
        val unrelated = angel.copy(id = "another_wings")
        val permitted = definitions.values + unrelated
        val state = collection(permitted, angel.particles)
        state.presets.map { it.id }.toSet() shouldBe setOf("arc_angel", "arc_rainbow", "arc_raincloud", "another_wings")
        state.presets.filter { it.active }.map { it.id }.toSet() shouldBe setOf("arc_angel", "another_wings")
        state.outfitPreset() shouldBe "arc_angel"
        state.resolvePreset("another_wings") shouldBe null
    }

    "rank-only and certificate-only access use the same saved ID without granting the other option" {
        for (nativeId in listOf("angel", "arc_angel")) {
            val option = definitions.getValue(nativeId)
            val state = collection(listOf(option), option.particles)
            state.presets.single().collectionId() shouldBe "arc_angel"
            state.outfitPreset() shouldBe "arc_angel"
            state.resolvePreset("arc_angel")?.id shouldBe nativeId
            state.resolvePreset("angel") shouldBe null
        }
        val noPermission = collection(emptyList(), angel.particles)
        noPermission.outfitPreset() shouldBe null
        noPermission.resolvePreset("arc_angel") shouldBe null
    }

    "personal groups that shadow native commands prefer the remaining alias or block loading" {
        val permitted = listOf(angel, definitions.getValue("angel"))
        val fallback = collection(permitted, angel.particles, setOf("arc_angel"))
        fallback.presets.single().id shouldBe "angel"
        fallback.presets.single().active shouldBe true
        fallback.shadowedPresetIds shouldBe setOf("arc_angel")
        fallback.resolvePreset("arc_angel")?.id shouldBe "angel"

        val blocked = collection(permitted, angel.particles, setOf("arc_angel", "angel"))
        blocked.presets.single().id shouldBe "arc_angel"
        blocked.shadowedPresetIds shouldBe setOf("arc_angel", "angel")
        blocked.outfitPreset() shouldBe null
        blocked.resolvePreset("arc_angel") shouldBe null
    }

    "renamed, changed and missing aliases are kept independent of saved collection keys" {
        val rank = definitions.getValue("angel")
        for (conflict in listOf(rank.copy(name = "Different"), rank.copy(particles = rank.particles.take(1)))) {
            val state = collection(listOf(angel, conflict), angel.particles,
                native = definitions + (rank.id to conflict))
            state.presets.map { it.collectionId() }.toSet() shouldBe setOf("arc_angel", "angel")
            state.outfitPreset() shouldBe null
            state.resolvePreset("arc_angel") shouldBe null
        }
        collection(listOf(rank), rank.particles, native = definitions - "arc_angel").outfitPreset() shouldBe null
    }

    "outfits require an exact and unique active recipe and options the provider can restore" {
        for (active in listOf(emptyList(), angel.particles.take(1), angel.particles + angel.particles.first())) {
            collection(listOf(angel), active).outfitPreset() shouldBe null
        }
        val duplicateRecipe = rainbow.copy(particles = angel.particles)
        val duplicateRank = duplicateRecipe.copy(id = "rainbows")
        val ambiguous = collection(listOf(angel, duplicateRecipe), angel.particles,
            native = definitions + mapOf(duplicateRecipe.id to duplicateRecipe, duplicateRank.id to duplicateRank))
        ambiguous.outfitPreset() shouldBe null

        val cloudPart = cloud.particles.last()
        val initial = collection(listOf(cloud), listOf(cloudPart))
        val onePerStyle = initial.copy(presetsReplaceActive = false, onePerStyle = true)
        onePerStyle.outfitPreset() shouldBe null
        onePerStyle.resolvePreset("arc_raincloud") shouldBe null
    }

    "equivalent replacement recipes may differ in order but one per style uses the native order" {
        val otherOrder = cloud.copy(id = "raincloud", particles = cloud.particles.reversed())
        val native = definitions + (otherOrder.id to otherOrder)
        val plain = collection(listOf(cloud, otherOrder), cloud.particles, native = native)
        plain.presets.single().collectionId() shouldBe "arc_raincloud"

        val ordered = ParticlePresetsSnapshot(true, listOf(cloud, otherOrder), presetsReplaceActive = false, onePerStyle = true)
            .withParticleCollection(native)
        ordered.presets.size shouldBe 2
        ordered.resolvePreset("arc_raincloud") shouldBe null
    }

    "each approved themed preset has a canonical key while arbitrary native IDs stay outside outfits" {
        val themedIds = listOf("arc_angler", "arc_wayfarer", "arc_frost", "arc_meadow", "arc_ember", "arc_petals")
        for (id in themedIds) {
            val theme = angel.copy(id = id)
            val native = mapOf(id to theme)
            val state = collection(listOf(theme), theme.particles, native = native)
            state.presets.single().collectionId() shouldBe id
            state.resolvePreset(id)?.id shouldBe id
            state.outfitPreset() shouldBe id
            collection(emptyList(), theme.particles, native = native).resolvePreset(id) shouldBe null
            collection(listOf(theme), theme.particles, setOf(id), native).outfitPreset() shouldBe null
        }

        val custom = angel.copy(id = "arc_custom")
        val state = collection(listOf(custom), custom.particles, native = mapOf(custom.id to custom))
        state.resolvePreset(custom.id) shouldBe null
        state.outfitPreset() shouldBe null
    }
})

private val angel = ParticlePresetOption("arc_angel", "Крылья света", false,
    listOf(ParticlePresetSignature("dust", "wings", "255 255 255"), ParticlePresetSignature("dust", "halo", "255 255 0")))
private val rainbow = ParticlePresetOption("arc_rainbow", "Радужный след", false,
    listOf(ParticlePresetSignature("dust", "orbit", "rainbow"), ParticlePresetSignature("entity_effect", "feet", "rainbow")))
private val cloud = ParticlePresetOption("arc_raincloud", "Дождевая тучка", false,
    listOf(ParticlePresetSignature("cloud", "overhead", ""), ParticlePresetSignature("dripping_water", "overhead", "")))
private val definitions = listOf(angel, rainbow, cloud, angel.copy(id = "angel"), rainbow.copy(id = "rainbows"), cloud.copy(id = "raincloud"))
    .associateBy { it.id }

private fun collection(
    permitted: List<ParticlePresetOption>,
    particles: List<ParticlePresetSignature>,
    shadowed: Set<String> = emptySet(),
    native: Map<String, ParticlePresetOption> = definitions,
): ParticlePresetsSnapshot {
    val active = particles.groupingBy { it }.eachCount()
    val options = permitted.map { deriveParticlePresetOption(it.id, it.name, it.particles, active, true, false) }
    return ParticlePresetsSnapshot(true, options, particles.size, activeParticles = active, shadowedPresetIds = shadowed)
        .withParticleCollection(native)
}
