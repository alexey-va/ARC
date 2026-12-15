package ru.arc.weaving

import org.bukkit.Material.*
import kotlin.math.PI

internal fun ExhibitFrame.gallerySupport(kind: Cabinet) {
    val sides = listOf(-1, 1)
    when (kind) {
        Cabinet.RAILWAY -> {
            // A miniature bridge truss under the signal box.
            box("rail-tie", STRIPPED_DARK_OAK_WOOD, 0, .246, 0, .889, .102, .245)
            for (s in sides) {
                box("rail-sleeper$s", POLISHED_DEEPSLATE, .459 * s, .063, 0, .247, .126, .857)
                beam("rail-leg$s", POLISHED_BLACKSTONE, .459 * s, .093, 0, .31 * s, 1.048, 0, .166)
                box("rail-socket$s", CUT_COPPER, .312 * s, .984, 0, .251, .142, .667)
                beam("rail-truss$s", CUT_COPPER, .427 * s, .258, .018, .049 * s, .871, .018, .092)
                box("rail-rivet$s", GOLD_BLOCK, .428 * s, .246, .135, .105, .105, .056, roll = PI / 4)
            }
            box("rail-pin", POLISHED_DEEPSLATE, 0, .941, 0, .181, .197, .228)
        }
        Cabinet.OCEANARIUM -> for (s in sides) {
            box("reef-inlay$s", GOLD_BLOCK, 2.0271 * s, .606, .444, .047, .811, .032)
        }
        Cabinet.PLANETARIUM -> for (s in sides) {
            // Each copper arm of the astrolabe crosses a dark leg at a jewelled pin.
            box("sky-heel$s", POLISHED_BLACKSTONE, .43 * s, .121, 0, .348, .242, .746)
            box("sky-toe$s", POLISHED_BLACKSTONE, 1.855 * s, .068, 0, .378, .136, .909)
            beam("sky-leg$s", POLISHED_BLACKSTONE, 1.855 * s, .101, -.07, .395 * s, 1.048, -.07, .164)
            box("sky-bezel$s", GOLD_BLOCK, 1.083 * s, .602, -.019, .204, .204, .289, roll = PI / 4)
            box("sky-gem$s", AMETHYST_BLOCK, 1.083 * s, .602, .14, .123, .123, .054, roll = PI / 4)
        }
        Cabinet.TEMPEST -> for (s in sides) {
            // The low runners sweep back to the existing timber knees under the keel.
            box("keel-runner$s", DARK_OAK_PLANKS, 1.394 * s, .073, 0, .552, .146, .869)
            box("keel-band$s", GOLD_BLOCK, 1.394 * s, .074, .437, .476, .036, .029)
            box("keel-leg$s", STRIPPED_DARK_OAK_WOOD, .942 * s, .367, -.04, 1.059, .175, .392, -.513 * s)
            box("keel-joint$s", STRIPPED_SPRUCE_WOOD, .487 * s, .619, -.04, .235, .235, .645, PI / 4)
            box("keel-bolt$s", GOLD_BLOCK, .487 * s, .619, .301, .127, .127, .057, PI / 4)
        }
        Cabinet.CONSERVATORY -> for (s in sides) {
            // Slender, bent copper stays return the long shelf brackets to the splayed legs.
            for (z in sides) {
                beam("garden-leg$s-$z", STRIPPED_SPRUCE_WOOD, 1.897 * s, .083, .377 * z,
                    1.556 * s, 1.035, .377 * z, .158)
            }
            box("garden-shoe$s", OXIDIZED_COPPER, 1.897 * s, .063, 0, .263, .126, .984)
            box("garden-rail$s", DARK_OAK_PLANKS, 1.811 * s, .322, 0, .177, .145, .826)
            beam("garden-brace$s", WEATHERED_COPPER, 1.813 * s, .318, 0, .928 * s, .218, 0, .121)
            beam("garden-bend$s", OXIDIZED_COPPER, .951 * s, .213, 0, .512 * s, .483, 0, .128)
            box("garden-cuff$s", CUT_COPPER, .521 * s, .488, -.012, .168, .17, .584, .316 * s)
        }
        Cabinet.FOSSIL -> for (s in sides) {
            // Two articulated ribs cradle the amethyst. The knuckles echo the hanging skeleton.
            box("fossil-foot$s", POLISHED_BLACKSTONE, .397 * s, .066, 0, .312, .132, .813)
            box("fossil-ankle$s", SMOOTH_SANDSTONE, .397 * s, .163, 0, .185, .197, .357, .247 * s)
            beam("fossil-shin$s", BONE_BLOCK, .397 * s, .154, 0, .159 * s, .598, 0, .128)
            box("fossil-knee$s", SMOOTH_SANDSTONE, .159 * s, .598, 0, .17, .18, .221, .534 * s)
            beam("fossil-rib$s", BONE_BLOCK, .159 * s, .598, 0, .401 * s, 1.035, 0, .115)
            box("fossil-socket$s", CUT_COPPER, .395 * s, .973, 0, .193, .113, .58)
        }
        Cabinet.SKYWHALE -> {
            // A brass spindle with two upturned anchor flukes.
            box("anchor-foot", DARK_OAK_PLANKS, 0, .057, 0, .494, .114, .673)
            box("anchor-crown", OXIDIZED_COPPER, 0, .153, 0, .266, .137, .361)
            box("anchor-shank", GOLD_BLOCK, 0, .592, 0, .111, .792, .123)
            box("anchor-collar", CUT_COPPER, 0, .757, 0, .19, .097, .216)
            box("anchor-stock", STRIPPED_DARK_OAK_WOOD, 0, .986, 0, .724, .108, .43)
            for (s in sides) {
                beam("anchor-stay$s", CUT_COPPER, .042 * s, .759, 0, .314 * s, .969, 0, .091)
                beam("anchor-arm$s", OXIDIZED_COPPER, .061 * s, .157, 0, .401 * s, .297, 0, .109)
                beam("anchor-fluke$s", OXIDIZED_COPPER, .385 * s, .277, 0, .444 * s, .474, 0, .118)
                box("anchor-tip$s", GOLD_BLOCK, .444 * s, .474, 0, .155, .127, .158, -.291 * s)
            }
        }
        else -> Unit
    }
}
