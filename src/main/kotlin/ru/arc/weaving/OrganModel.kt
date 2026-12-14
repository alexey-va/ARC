package ru.arc.weaving

import org.bukkit.Material.*

/** A pair of gabled pipe towers around the standard sliding cabinet. The inlays show on both faces. */
internal object OrganModel {
    fun parts(): List<LoomDisplayPart> = buildList {
        val sides = listOf(-1, 1)
        // The narrow edge of each outer post frames its side panel.
        for (s in sides) {
            add(LoomDisplayPart("organ-4-plinth$s", DARK_OAK_PLANKS, s * 1.49f, .067f, .021f, 1.968f, .134f, 1.083f))
            add(LoomDisplayPart("organ-4-panel$s", STRIPPED_MANGROVE_WOOD, s * 1.434f, .547f, 0f, 1.856f, .826f, .89f))
            add(LoomDisplayPart("organ-4-sill$s", DARK_OAK_PLANKS, s * 1.457f, 1.015f, .002f, 1.914f, .11f, 1.034f))
            add(LoomDisplayPart("organ-4-stile$s", STRIPPED_DARK_OAK_WOOD, s * .592f, .545f, 0f, .154f, .824f, 1f))
            add(LoomDisplayPart("organ-4-diamond$s", GOLD_BLOCK, s * 1.839f, .556f, 0f, .316f, .316f, .944f, roll = .7853982f))
            add(LoomDisplayPart("organ-4-stone$s", OXIDIZED_COPPER, s * 1.839f, .556f, 0f, .242f, .242f, .982f, roll = .7853982f))
            for (p in sides) {
                val x = s * (1.839f + p * .503f)
                val post = if (p > 0) "outer$s" else "inner$s"
                add(LoomDisplayPart("organ-4-post-$post", STRIPPED_DARK_OAK_WOOD, x, 1.627f, -.012f, .151f, 2.992f, .936f))
                add(LoomDisplayPart("organ-4-reed-$post", STRIPPED_MANGROVE_WOOD, x, 2.157f, -.005f,
                    if (p > 0) .177f else .081f, 1.628f, if (p > 0) .672f else .974f))
                add(LoomDisplayPart("organ-4-cap-$post", GOLD_BLOCK, x, 3.045f, -.004f, .217f, .126f, .993f))
                add(LoomDisplayPart("organ-4-gable-$post", DARK_OAK_PLANKS, s * (1.839f + p * .28f), 3.281f,
                    -.012f, .709f, .168f, 1.02f + p * .008f, roll = -s * p * .584f))
            }
            add(LoomDisplayPart("organ-4-boss$s", GOLD_BLOCK, s * 2.428f, 2.157f, -.005f, .023f, .327f, .327f, tilt = .7853982f))
            add(LoomDisplayPart("organ-4-enamel$s", OXIDIZED_COPPER, s * 2.44f, 2.157f, -.005f, .032f, .24f, .24f, tilt = .7853982f))
            add(LoomDisplayPart("organ-4-chest$s", DARK_OAK_PLANKS, s * 1.839f, 1.2025f, .008f, 1.239f, .265f, 1.061f))
            add(LoomDisplayPart("organ-4-band$s", GOLD_BLOCK, s * 1.839f, 1.205f, .01f, 1.258f, .042f, 1.074f))
            add(LoomDisplayPart("organ-4-peak$s", GOLD_BLOCK, s * 1.839f, 3.483f, .008f, .185f, .185f, 1.072f, roll = .7853982f))
        }
        add(LoomDisplayPart("organ-4-windchest", DARK_OAK_PLANKS, 0f, 1.299f, -.185f, 2.553f, .458f, .626f))
        add(LoomDisplayPart("organ-4-fascia", STRIPPED_MANGROVE_WOOD, 0f, 1.361f, -.179f, 2.431f, .248f, .672f))
        add(LoomDisplayPart("organ-4-rail", GOLD_BLOCK, 0f, 1.456f, -.169f, 2.477f, .036f, .705f))

        // Two octaves from C to C, with no sharp after E or B.
        add(LoomDisplayPart("organ-5-bed", POLISHED_BLACKSTONE, 0f, 1.129f, .364f, 2.306f, .118f, .518f))
        for (i in 0..14) {
            add(LoomDisplayPart("organ-5-natural$i", SMOOTH_QUARTZ, (i - 7) * .149f, 1.225f, .415f, .14f, .076f, .425f))
            if (i < 14 && i % 7 != 2 && i % 7 != 6) {
                add(LoomDisplayPart("organ-5-sharp$i", BLACK_CONCRETE, (i - 6.5f) * .149f, 1.297f, .329f, .083f, .072f, .277f))
            }
        }
        for (s in sides) {
            add(LoomDisplayPart("organ-5-cheek$s", STRIPPED_DARK_OAK_WOOD, s * 1.186f, 1.225f, .35f, .128f, .332f, .557f))
            for (i in 0..1) {
                add(LoomDisplayPart("organ-5-stop$s-$i", SMOOTH_QUARTZ, s * 1.185f, 1.404f, .304f + i * .193f, .088f, .063f, .088f))
            }
        }
        add(LoomDisplayPart("organ-5-footboard", POLISHED_BLACKSTONE, 0f, .045f, .584f, .929f, .078f, .095f))
        for (i in -2..2) {
            add(LoomDisplayPart("organ-5-pedal$i", GOLD_BLOCK, i * .169f, .102f, .591f, .112f, .05f, .098f, tilt = -.023f))
        }

        for (s in sides) {
            for (i in -1..1) {
                val x = s * (1.839f + i * .273f)
                pipe("organ-6-wing$s-${i + 1}", x, 1.331f, if (i == 0) 3.34f else 3.156f,
                    if (i == 0) .024f else -.048f, if (i == 0) .265f else .211f, covered = true)
            }
            for (i in 0..1) {
                pipe("organ-6-flute$s-$i", s * (.796f + i * .257f), 1.522f, 2.795f - i * .266f,
                    -.217f, .215f - i * .018f)
            }
        }

        // The two halves of the arch meet under the keystone at slightly different depths.
        pipe("organ-7-principal", 0f, 1.522f, 3.952f, -.048f, .283f)
        for (s in sides) {
            pipe("organ-7-tenor$s", s * .281f, 1.522f, 3.584f, -.091f, .239f)
            pipe("organ-7-alto$s", s * .536f, 1.522f, 3.169f, -.147f, .213f)
            add(LoomDisplayPart("organ-7-swell$s", STRIPPED_DARK_OAK_WOOD, s * .658f, 2.415f, -.094f,
                1.47f, .136f, .728f + s * .009f, roll = -s * .397f))
            add(LoomDisplayPart("organ-7-gilt$s", GOLD_BLOCK, s * .658f, 2.415f, -.094f,
                1.456f, .036f, .749f + s * .009f, roll = -s * .397f))
        }
        add(LoomDisplayPart("organ-7-seal", GOLD_BLOCK, 0f, 2.687f, -.094f, .285f, .285f, .78f, roll = .7853982f))
        add(LoomDisplayPart("organ-7-heart", OXIDIZED_COPPER, 0f, 2.687f, -.094f, .206f, .206f, .807f, roll = .7853982f))
    }

    private fun MutableList<LoomDisplayPart>.pipe(
        key: String, x: Float, y: Float, top: Float, z: Float, width: Float, covered: Boolean = false,
    ) {
        add(LoomDisplayPart("$key-shaft", GOLD_BLOCK, x, (y + top) / 2, z, width, top - y, width))
        add(LoomDisplayPart("$key-mouth", BLACK_CONCRETE, x, y + width * 1.28f, z + width * .5f,
            width * .66f, width * .325f, .026f, tilt = -.19f))
        if (covered) {
            add(LoomDisplayPart("$key-lip", GOLD_BLOCK, x, y + width * 1.078f, z + width * .54f,
                width * .85f, .032f, .075f, tilt = .25f))
        } else {
            add(LoomDisplayPart("$key-bore", BLACK_CONCRETE, x, top, z, width * .754f, .013f, width * .754f))
        }
    }
}
