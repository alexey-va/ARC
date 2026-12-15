package ru.arc.weaving

import org.bukkit.Material.*
import kotlin.math.PI

/** Static parts shared by the assembly miniature and the placed model. Most frames already have feet. */
internal fun ExhibitFrame.openSupport(kind: Cabinet) {
    val sides = listOf(-1, 1)
    when (kind) {
        Cabinet.RAILWAY, Cabinet.OCEANARIUM, Cabinet.PLANETARIUM, Cabinet.TEMPEST,
        Cabinet.CONSERVATORY, Cabinet.FOSSIL, Cabinet.SKYWHALE -> gallerySupport(kind)
        Cabinet.POST_OWL -> {
            // A slim post with a splayed copper boot, like a freestanding letterbox.
            box("post-shoe", DARK_OAK_PLANKS, 0, .058, 0, .782, .116, .727)
            box("post-heel", CUT_COPPER, 0, .171, 0, .445, .141, .438)
            box("post-trunk", STRIPPED_DARK_OAK_WOOD, 0, .622, 0, .235, .793, .269)
            box("post-cap", CUT_COPPER, 0, 1.026, 0, .855, .096, .701)
            for (s in sides) {
                beam("perch-brace$s", STRIPPED_SPRUCE_WOOD, 0, .607, 0, .357 * s, .994, 0, .101)
                box("post-ring$s", GOLD_BLOCK, 0, .584 + .284 * s, 0, .261, .043, .295)
            }
        }
        Cabinet.DUET -> {
            // The lyre and the three pedals are visible between the two seats.
            for (s in sides) {
                beam("lyre$s", BLACK_CONCRETE, s * .158, .185, .229, s * .265, 1.108, .117, .067)
                beam("rod$s", GOLD_BLOCK, s * .071, .205, .218, s * .087, 1.063, .125, .019)
            }
            box("lyre-foot", NETHERITE_BLOCK, 0, .185, .248, .421, .137, .183)
            for (n in -1..1) box("pedal$n", GOLD_BLOCK, n * .111, .133, .393, .067, .055, .226, tilt = .177)
        }
        Cabinet.CHRONICLER -> {
            box("scribe-ring", CUT_COPPER, 0, 1.015, -.217, .665, .128, .691)
            for (s in sides) {
                box("scribe-foot$s", POLISHED_BLACKSTONE, s * .461, .071, -.088, .28, .142, .891)
                beam("scribe-strut$s", NETHERITE_BLOCK, s * .472, .082, -.343, s * .175, .992, -.263, .162)
                beam("scribe-rod$s", OXIDIZED_CUT_COPPER, s * .468, .115, .209, s * .201, .997, -.063, .083)
                box("scribe-cog$s", GOLD_BLOCK, s * .476, .166, .26, .146, .146, .051, roll = PI / 4)
            }
        }
        Cabinet.ORBITAL_DOCK -> {
            for (s in sides) {
                box("helm-foot$s", POLISHED_BLACKSTONE, .41 * s, .07, .007, .343, .14, .908)
                beam("helm-strut$s", POLISHED_DEEPSLATE, .406 * s, .086, .095, .08 * s, 1.038, .103, .203)
                beam("helm-brass$s", EXPOSED_COPPER, .408 * s, .112, .196, .085 * s, .997, .209, .044)
            }
            box("helm-bearing", NETHERITE_BLOCK, 0, .94, .104, .508, .154, .392)
        }
        Cabinet.SENTINELS -> {
            // Mark the solid centre of the threshold. Visitors walk on either side of the fire.
            for (s in sides) {
                beam("brazier-leg$s", POLISHED_BLACKSTONE, s * .366, .102, 0, -s * .248, .794, 0, .145)
                box("brazier-foot$s", NETHERITE_BLOCK, s * .356, .068, 0, .225, .136, .754)
                box("brazier-tip$s", GOLD_BLOCK, s * .385, .94, 0, .064, .254, .491, roll = -.418 * s)
                box("brazier-ember$s", ORANGE_CONCRETE, s * .161, 1.043, .02, .149, .312, .227, roll = -.211 * s, lit = true)
            }
            box("brazier-pin", GOLD_BLOCK, 0, .516, .083, .137, .137, .061, roll = PI / 4)
            box("brazier-dish", GILDED_BLACKSTONE, 0, .809, 0, .732, .145, .526)
            box("brazier-rim", GOLD_BLOCK, 0, .887, 0, .788, .05, .601)
            box("brazier-fire", SHROOMLIGHT, .006, 1.131, -.03, .232, .418, .297, roll = -.176, lit = true)
            box("brazier-core", OCHRE_FROGLIGHT, .021, 1.071, .137, .133, .265, .104, roll = .146, lit = true)
        }
        Cabinet.TAPESTRY, Cabinet.UPHOLSTERY, Cabinet.AUTOMATA -> workshopSupport(kind, product = false)
        else -> Unit
    }
}
