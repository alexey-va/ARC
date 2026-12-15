package ru.arc.weaving

import org.bukkit.Material.*
import kotlin.math.PI

/** Only fill the gap under a raised work surface or an unfinished set of feet. */
internal fun ExhibitFrame.workshopSupport(kind: Cabinet, product: Boolean) {
    val oak = STRIPPED_DARK_OAK_WOOD
    val spruce = STRIPPED_SPRUCE_WOOD
    val sides = listOf(-1, 1)
    when (kind) {
        Cabinet.PHOTO_BOOTH -> if (product) for (s in sides) {
            // The two diagonal brackets already in the frame meet these legs at the copper pivots.
            box("print-runner$s", oak, s * .711, .057, .018, .268, .114, .863)
            beam("print-leg$s", spruce, s * .711, .071, .03, s * .26, 1.007, .03, .165)
            box("print-hinge$s", CUT_COPPER, s * .474, .563, .03, .223, .198, .218)
            box("print-pin$s", oak, s * .474, .563, .145, .092, .092, .036, roll = PI / 4)
        }
        Cabinet.POTTERY -> if (product) {
            // A three-legged flower stand fits inside the octagonal platter.
            for (s in sides) {
                beam("vase-leg$s", oak, s * .386, .057, .266, s * .209, 1.052, .141, .115)
                box("vase-toe$s", OXIDIZED_COPPER, s * .386, .049, .266, .141, .098, .143)
                beam("vase-stay$s", spruce, s * .341, .311, .234, s * .039, .311, -.376, .061)
            }
            beam("vase-rear", oak, 0, .054, -.446, 0, 1.055, -.237, .12)
            box("vase-heel", OXIDIZED_COPPER, 0, .049, -.446, .144, .098, .147)
            box("vase-rail", spruce, 0, .314, .234, .683, .068, .064)
        }
        Cabinet.GLASSWORKS -> if (product) {
            box("lamp-shaft", POLISHED_BLACKSTONE, 0, .692, 0, .153, .714, .153)
            box("lamp-socket", CUT_COPPER, 0, .989, 0, .34, .116, .34)
            box("lamp-ring", WAXED_WEATHERED_COPPER, 0, .884, 0, .225, .092, .225)
            box("lamp-hub", CUT_COPPER, 0, .372, 0, .266, .173, .266)
            for (s in sides) for (z in sides) {
                beam("lamp-branch$s-$z", POLISHED_BLACKSTONE, s * .339, .074, z * .328,
                    s * .066, .368, z * .066, .104)
                box("lamp-toe$s-$z", CUT_COPPER, s * .339, .046, z * .328, .148, .092, .151)
            }
        }
        Cabinet.TAPESTRY -> for (s in sides) {
            if (product) {
                val x = .764 * s
                box("loom-runner$s", oak, x, .061, -.032, .224, .122, .966)
                beam("loom-rake$s", spruce, x, .085, -.207, .173 * s, 1.029, -.207, .157)
                beam("loom-spur$s", oak, x, .086, .356, .503 * s, .504, -.207, .091)
                box("loom-ferrule$s", EXPOSED_COPPER, x, .074, .417, .233, .134, .096)
            } else {
                val x = 1.20 * s
                box("loom-runner$s", oak, x, .069, -.017, .314, .138, 1.075)
                box("loom-upright$s", spruce, x, .548, -.12, .213, .934, .254)
                beam("loom-spur$s", spruce, x, .098, .408, x, .782, -.123, .132)
                box("loom-head$s", oak, x, .926, -.039, .272, .174, .959)
                box("loom-peg$s", EXPOSED_COPPER, x, .913, .442, .092, .092, .041, roll = PI / 4)
            }
        }
        Cabinet.UPHOLSTERY -> for (s in sides) {
            if (product) {
                // The trim on the original chair ends one block above the floor.
                for (z in sides) {
                    beam("chair-spindle$s-$z", oak, s * .54, .061, z * .453,
                        s * .417, 1.022, z * .393, .111)
                    box("chair-toe$s-$z", oak, s * .54, .05, z * .453, .145, .10, .145)
                }
                box("chair-stay$s", oak, s * .506, .325, 0, .074, .089, .885)
            } else {
                for (z in sides) {
                    beam("tailor-leg$s-$z", spruce, s * 1.223, .084, z * .407,
                        s * 1.116, 1.018, z * .347, .176)
                    box("tailor-toe$s-$z", oak, s * 1.223, .059, z * .407, .216, .118, .225)
                }
                box("tailor-head$s", STRIPPED_MANGROVE_WOOD, s * 1.136, .923, 0, .249, .175, .956)
                beam("tailor-knee$s", oak, s * 1.172, .537, .375, s * .736, 1.021, .367, .113)
            }
        }
        Cabinet.AUTOMATA -> for (s in sides) {
            if (product) {
                for (z in sides) {
                    beam("doll-leg$s-$z", STRIPPED_MANGROVE_WOOD, s * 1.147, .065, z * .384,
                        s * .992, 1.013, z * .32, .133)
                    box("doll-toe$s-$z", oak, s * 1.147, .057, z * .384, .187, .114, .181)
                }
                box("doll-cap$s", CUT_COPPER, s * 1.008, .907, 0, .196, .072, .819)
            } else {
                box("clockwork-foot$s", POLISHED_BLACKSTONE, s * 1.037, .065, 0, .327, .13, .981)
                for (z in sides) beam("clockwork-fork$s-$z", POLISHED_DEEPSLATE,
                    s * 1.037, .099, z * .369, s * 1.038, .966, z * .175, .152)
                box("clockwork-cap$s", POLISHED_BLACKSTONE, s * 1.038, .92, 0, .301, .186, .841)
                beam("clockwork-knee$s", CUT_COPPER, s * 1.037, .411, .304,
                    s * .628, 1.014, .277, .098)
                box("clockwork-bolt$s", COPPER_BLOCK, s * 1.038, .923, .437,
                    .112, .112, .053, roll = PI / 4)
            }
        }
        else -> Unit
    }
}
