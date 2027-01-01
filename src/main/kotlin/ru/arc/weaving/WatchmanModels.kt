package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun drawWatchman(f: ExhibitFrame, design: Cabinet, yaw: Double) {
    val head = WatchHead(f, yaw)
    when (design) {
        Cabinet.SPEAR_GUARD -> f.spearGuard(head)
        Cabinet.FOREST_ARCHER -> f.forestArcher(head)
        Cabinet.NIGHT_WATCH -> f.nightWatch(head)
        Cabinet.COPPER_WARDEN -> f.copperWarden(head)
        Cabinet.DESERT_GUARD -> f.desertGuard(head)
        else -> error("Unknown watchman: $design")
    }
}

// Rotate both the centre and the local axes of every piece around the fixed gorget.
// The four-tick interpolation follows the existing exhibit audience cycle.
private class WatchHead(private val frame: ExhibitFrame, private val yaw: Double) {
    private val c = cos(yaw)
    private val s = sin(yaw)

    fun box(
        key: String, material: Material, x: Double, y: Double, z: Double, w: Double, h: Double, d: Double,
        roll: Double = .0, tilt: Double = .0, lit: Boolean = false,
    ) {
        frame.box("head-$key", material, x * c + z * s, y, -.04 + z * c - x * s, w, h, d,
            roll = roll, tilt = tilt, yaw = yaw, lit = lit, ticks = 4)
    }
}

private fun ExhibitFrame.boot(
    side: Int, x: Double, z: Double, thigh: Material, shin: Material, cuff: Material,
) {
    box("boot-$side", NETHERITE_BLOCK, x, .082, z + .036, .211, .164, .312, yaw = side * .11)
    beam("shin-$side", shin, x, .115, z, x, .504, z + .032, .174)
    box("cuff-$side", cuff, x, .415, z + .024, .202, .071, .205)
    beam("thigh-$side", thigh, x, .476, z + .032, side * .111, .916, -.049, .187)
}

private fun ExhibitFrame.spearGuard(head: WatchHead) {
    for (s in -1..1 step 2) {
        val x = .157 * s
        val z = -.044 + .079 * s
        boot(s, x, z, POLISHED_DEEPSLATE, POLISHED_ANDESITE, NETHERITE_BLOCK)
        box("sabatons-$s", IRON_BLOCK, x + .014 * s, .106, z + .148, .226, .106, .12, yaw = s * .11)
        box("knee-$s", IRON_BLOCK, x, .516, z + .095, .218, .171, .115, tilt = -.14)
    }

    box("cape", RED_WOOL, .0, .934, -.304, .518, 1.243, .078, tilt = .126)
    for (s in -1..1 step 2) {
        box("fold-$s", RED_NETHER_BRICKS, s * .231, .912, -.32, .069, 1.176, .094, roll = s * .078, tilt = .126)
        box("chevron-$s", GOLD_BLOCK, s * .082, 1.206, -.321 + s * .002, .206, .039, .035, roll = s * .631, tilt = .126)
    }
    box("waist", NETHERITE_BLOCK, .0, .963, -.045, .436, .344, .328)
    box("surcoat", RED_WOOL, .0, .797, .143, .226, .424, .058, tilt = -.102)
    box("belt", STRIPPED_DARK_OAK_WOOD, .0, 1.006, -.023, .493, .096, .384)
    box("buckle", GOLD_BLOCK, .0, 1.009, .18, .111, .111, .034, roll = PI / 4)
    box("hauberk", POLISHED_ANDESITE, .0, 1.302, -.045, .432, .523, .35)
    box("cuirass", IRON_BLOCK, .0, 1.368, -.026, .503, .315, .385)
    box("sash", RED_WOOL, .0, 1.376, .172, .173, .322, .054)
    box("gorget", NETHERITE_BLOCK, .0, 1.562, -.039, .401, .108, .342)
    box("clasp", GOLD_BLOCK, .0, 1.485, .209, .083, .083, .039, roll = PI / 4)
    for (s in -1..1 step 2) {
        beam("sleeve-$s", POLISHED_DEEPSLATE, s * .294, 1.445, -.053, s * .347, 1.108, .017, .161)
        box("pauldron-$s", NETHERITE_BLOCK, s * .318, 1.439, -.059, .222, .205, .389, roll = s * -.194)
        box("edging-$s", GOLD_BLOCK, s * .332, 1.37, -.056, .247, .038, .406, roll = s * -.194)
        box("plate-$s", IRON_BLOCK, s * .307, 1.514, -.055, .226, .103, .358, roll = s * -.194)
    }
    beam("right-brace", POLISHED_ANDESITE, -.347, 1.095, .017, -.404, 1.217, .263, .146)
    box("right-fist", NETHERITE_BLOCK, -.404, 1.228, .252, .157, .163, .166)
    beam("left-brace", POLISHED_ANDESITE, .347, 1.095, .017, .217, 1.08, .257, .148)
    box("left-fist", NETHERITE_BLOCK, .217, 1.085, .264, .161, .171, .163)

    box("shaft", STRIPPED_SPRUCE_WOOD, -.404, 1.02, .271, .051, 1.979, .054)
    box("heel", NETHERITE_BLOCK, -.404, .063, .271, .075, .126, .074)
    box("socket", GOLD_BLOCK, -.404, 1.977, .271, .083, .139, .078)
    box("pennon", RED_WOOL, -.351, 1.895, .262, .079, .179, .039, roll = .248)
    box("blade", IRON_BLOCK, -.404, 2.09, .271, .126, .126, .065, roll = PI / 4)
    for (s in -1..1 step 2) {
        box("edge-$s", IRON_BLOCK, -.404 + s * .032, 2.188, .271 + s * .002, .052, .239, .053, roll = s * .258)
    }
    box("ridge", SMOOTH_QUARTZ, -.404, 2.201, .271, .029, .267, .075)

    // The lower diamond continues the rim to a point below the rectangular shield.
    box("shield", GOLD_BLOCK, .247, 1.063, .352, .476, .504, .087)
    box("shield-tip", GOLD_BLOCK, .247, .818, .348, .336, .336, .085, roll = PI / 4)
    box("field", RED_WOOL, .247, 1.052, .392, .419, .461, .048)
    box("field-tip", RED_WOOL, .247, .823, .387, .295, .295, .044, roll = PI / 4)
    box("pale", SMOOTH_QUARTZ, .247, .995, .419, .067, .551, .028)
    box("fess", SMOOTH_QUARTZ, .247, 1.086, .425, .376, .072, .034)
    box("boss", GOLD_BLOCK, .247, 1.086, .447, .131, .131, .047, roll = PI / 4)
    box("ruby", REDSTONE_BLOCK, .247, 1.086, .472, .071, .071, .028, roll = PI / 4)

    head.box("helm", POLISHED_ANDESITE, .0, 1.796, .0, .408, .398, .383)
    head.box("skull", IRON_BLOCK, .0, 1.954, -.005, .425, .135, .405)
    head.box("visor", BLACK_CONCRETE, .0, 1.828, .193, .394, .123, .065)
    head.box("jaw", IRON_BLOCK, .0, 1.692, .184, .351, .159, .118)
    head.box("brow", GOLD_BLOCK, .0, 1.904, .198, .46, .049, .099)
    head.box("nasal", GOLD_BLOCK, .0, 1.794, .241, .045, .317, .053)
    for (s in -1..1 step 2) {
        head.box("eye-$s", OCHRE_FROGLIGHT, s * .097, 1.824, .23, .102, .034, .019, roll = s * .1, lit = true)
        head.box("hinge-$s", GOLD_BLOCK, s * .208, 1.823, .02, .056, .117, .123)
        head.box("vent-$s", POLISHED_DEEPSLATE, s * .085, 1.695, .244, .029, .084, .019, roll = s * -.14)
    }
    head.box("comb", GOLD_BLOCK, .0, 2.03, -.021, .069, .084, .323)
    head.box("plume", RED_WOOL, .0, 2.118, -.069, .123, .142, .397, tilt = .224)
    head.box("quill", RED_WOOL, .0, 2.173, -.227, .101, .112, .282, tilt = -.213)
    head.box("tail", RED_WOOL, .0, 2.076, -.346, .089, .198, .112, tilt = .341)
}

private fun ExhibitFrame.forestArcher(head: WatchHead) {
    for (s in -1..1 step 2) {
        boot(s, .169 * s, -.058 - .115 * s, BROWN_WOOL, STRIPPED_DARK_OAK_WOOD, STRIPPED_SPRUCE_WOOD)
        box("coat-tail-$s", GREEN_WOOL, .119 * s, .819, -.043 + .003 * s, .225, .384, .349, roll = s * .121)
    }
    box("jerkin", STRIPPED_SPRUCE_WOOD, .0, 1.257, -.046, .417, .576, .304)
    box("belt", STRIPPED_DARK_OAK_WOOD, .0, .979, -.037, .468, .107, .377)
    box("buckle", GOLD_BLOCK, .0, .978, .148, .091, .065, .04)
    box("pouch", STRIPPED_SPRUCE_WOOD, -.233, .903, .058, .162, .178, .177, roll = -.097)
    box("flap", STRIPPED_OAK_WOOD, -.233, .938, .141, .171, .076, .048, roll = -.097)
    box("cape", GREEN_WOOL, -.013, 1.178, -.245, .48, .809, .079, tilt = .166)
    box("mantle", GREEN_WOOL, .0, 1.438, -.052, .587, .221, .393)
    box("strap", STRIPPED_DARK_OAK_WOOD, .012, 1.283, .142, .091, .701, .053, roll = -.641)
    box("scarf", DARK_PRISMARINE, .0, 1.554, -.014, .487, .142, .423)
    box("pin", GOLD_BLOCK, -.164, 1.507, .203, .087, .122, .036, roll = -.643)
    box("pin-stone", EMERALD_BLOCK, -.164, 1.507, .226, .048, .073, .027, roll = -.643)
    for (s in -1..1 step 2) {
        box("shoulder-$s", GREEN_WOOL, s * .302, 1.409, -.049, .195, .207, .333, roll = s * -.3)
        box("hem-$s", LIME_TERRACOTTA, s * .326, 1.341, -.045, .211, .043, .344, roll = s * -.3)
    }

    // One arm is bent back to the pouch. The other presents a strung longbow diagonally.
    beam("left-arm", BROWN_WOOL, -.299, 1.387, -.062, -.402, 1.144, -.039, .142)
    beam("left-bracer", STRIPPED_SPRUCE_WOOD, -.402, 1.144, -.039, -.277, 1.027, .117, .123)
    box("left-glove", STRIPPED_DARK_OAK_WOOD, -.273, 1.036, .107, .132, .128, .148, roll = .18)
    beam("right-arm", BROWN_WOOL, .303, 1.377, -.069, .343, 1.06, .026, .153)
    beam("right-bracer", STRIPPED_SPRUCE_WOOD, .343, 1.06, .026, .256, 1.083, .339, .142)
    box("right-glove", STRIPPED_DARK_OAK_WOOD, .254, 1.096, .337, .151, .158, .157, roll = .36)
    beam("wrap", STRIPPED_SPRUCE_WOOD, .167, 1.307, .351, .325, .842, .373, .057)
    box("upper-binding", GOLD_BLOCK, .186, 1.266, .353, .073, .045, .078, roll = .326)
    box("lower-binding", GOLD_BLOCK, .306, .899, .37, .073, .045, .078, roll = .326)
    beam("upper-limb", STRIPPED_OAK_WOOD, .18, 1.32, .349, -.067, 1.561, .323, .052)
    beam("upper-tip", STRIPPED_OAK_WOOD, -.054, 1.551, .324, -.421, 1.706, .294, .038)
    beam("lower-limb", STRIPPED_OAK_WOOD, .32, .864, .372, .368, .518, .376, .052)
    beam("lower-tip", STRIPPED_OAK_WOOD, .368, .531, .375, .318, .283, .365, .038)
    beam("string", BONE_BLOCK, -.415, 1.705, .294, .318, .293, .365, .016)
    box("upper-nock", GOLD_BLOCK, -.415, 1.705, .294, .063, .056, .064, roll = -.364)
    box("lower-nock", GOLD_BLOCK, .318, .293, .365, .057, .059, .062, roll = -.193)

    box("quiver", STRIPPED_DARK_OAK_WOOD, .124, 1.167, -.337, .218, .778, .187, roll = -.392)
    box("quiver-foot", STRIPPED_OAK_WOOD, -.012, .841, -.338, .246, .086, .204, roll = -.392)
    box("quiver-rim", STRIPPED_OAK_WOOD, .265, 1.508, -.342, .254, .098, .208, roll = -.392)
    for (s in -1..1) {
        val x = .281 + .06 * s
        val y = 1.943 - .083 * s
        beam("arrow-$s", STRIPPED_BIRCH_WOOD, x, 1.477, -.365, x + .113, y, -.365, .021)
        box("feather-$s", BONE_BLOCK, x + .105, y - .021, -.365, .052, .136, .048, roll = -.249 - .051 * s)
    }

    head.box("hood", GREEN_WOOL, .0, 1.816, -.036, .464, .402, .378)
    head.box("peak", GREEN_WOOL, .0, 2.005, -.083, .347, .15, .372, tilt = .132)
    head.box("point", GREEN_WOOL, .0, 1.957, -.279, .193, .129, .186, tilt = -.51)
    head.box("shadow", BLACK_CONCRETE, .0, 1.797, .143, .365, .29, .094)
    head.box("mask", DARK_PRISMARINE, .0, 1.692, .182, .321, .138, .081)
    for (s in -1..1 step 2) {
        head.box("eye-$s", VERDANT_FROGLIGHT, .088 * s, 1.811, .193, .072, .043, .02, roll = .12 * s, lit = true)
        head.box("cheek-$s", GREEN_WOOL, s * .189, 1.785, .136, .093, .348, .165, roll = s * .118)
        head.box("brow-$s", LIME_TERRACOTTA, s * .114, 1.923, .166 + .003 * s, .26, .119, .178, roll = -.319 * s)
    }
}

private fun ExhibitFrame.nightWatch(head: WatchHead) {
    for (s in -1..1 step 2) {
        boot(s, .134 * s, -.057 - .07 * s, GRAY_WOOL, STRIPPED_DARK_OAK_WOOD, NETHERITE_BLOCK)
    }
    box("coat", BLUE_TERRACOTTA, .0, 1.159, -.045, .436, .782, .342)
    box("cloak", BLUE_WOOL, .0, .847, -.307, .616, 1.381, .093, tilt = .132)
    box("cloak-hem", BLUE_TERRACOTTA, .0, .206, -.39, .648, .094, .116, tilt = .132)
    box("mantle", BLUE_CONCRETE, .0, 1.416, -.065, .66, .279, .405)
    box("collar", BLACK_WOOL, .0, 1.551, -.051, .443, .137, .426)
    for (s in -1..1 step 2) {
        box("fold-$s", BLUE_CONCRETE, .192 * s, .855, -.331, .084, 1.308, .109, roll = s * .108, tilt = .13)
        box("skirt-$s", BLUE_TERRACOTTA, .127 * s, .779, -.026 + s * .003, .233, .441, .365, roll = s * .089)
        box("lapel-$s", BLUE_WOOL, .138 * s, 1.294, .141, .095, .474, .076, roll = -.247 * s)
        box("shoulder-$s", BLUE_WOOL, .304 * s, 1.43, -.046, .224, .272, .361, roll = -.259 * s)
        box("trim-$s", LIGHT_GRAY_WOOL, .329 * s, 1.348, -.043, .234, .037, .384, roll = -.259 * s)
    }
    box("star", IRON_BLOCK, .0, 1.203, -.318, .152, .152, .047, roll = PI / 4, tilt = .132)
    box("star-core", BLUE_WOOL, .0, 1.203, -.344, .09, .09, .023, roll = PI / 4, tilt = .132)
    box("belt", STRIPPED_DARK_OAK_WOOD, .0, .986, -.028, .505, .111, .406)
    box("buckle", GOLD_BLOCK, .0, .986, .178, .134, .081, .046)
    for (i in -1..1) box("button-$i", GOLD_BLOCK, .0, 1.305 + i * .121, .141, .047, .049, .044)

    beam("sleeve", BLUE_TERRACOTTA, .32, 1.423, -.05, .353, 1.066, -.096, .182)
    beam("elbow", BLUE_WOOL, .353, 1.081, -.095, .306, .822, .038, .151)
    box("glove", STRIPPED_DARK_OAK_WOOD, .308, .823, .047, .142, .179, .172, tilt = -.19)
    beam("arm", BLUE_TERRACOTTA, -.302, 1.447, -.076, -.35, 1.225, .128, .164)
    beam("forearm", BLUE_WOOL, -.35, 1.221, .117, -.331, 1.456, .328, .147)
    box("grip", STRIPPED_DARK_OAK_WOOD, -.331, 1.471, .341, .144, .146, .161, tilt = -.189)
    for (s in -1..1 step 2) {
        beam("handle-$s", GOLD_BLOCK, -.331 + .053 * s, 1.452, .347, -.331 + .089 * s, 1.292, .347, .024)
        for (t in -1..1 step 2) {
            box("bar-$s-$t", NETHERITE_BLOCK, -.331 + .098 * s, 1.101, .347 + .096 * t, .033, .264, .032)
        }
    }
    box("lantern-cap", GOLD_BLOCK, -.331, 1.293, .347, .174, .068, .168)
    box("lantern-roof", NETHERITE_BLOCK, -.331, 1.237, .347, .274, .062, .27)
    box("lantern-glow", OCHRE_FROGLIGHT, -.331, 1.101, .347, .196, .236, .195, lit = true)
    box("lantern-base", GOLD_BLOCK, -.331, .971, .347, .242, .053, .245)
    box("lantern-foot", NETHERITE_BLOCK, -.331, .927, .347, .192, .055, .196)

    head.box("hair", GRAY_WOOL, .0, 1.767, -.055, .389, .323, .305)
    head.box("face", WHITE_TERRACOTTA, .0, 1.787, .101, .344, .264, .192)
    head.box("beard", GRAY_WOOL, .0, 1.684, .161, .356, .146, .139)
    head.box("chin", LIGHT_GRAY_WOOL, .0, 1.65, .221, .123, .091, .051)
    head.box("nose", TERRACOTTA, .0, 1.763, .206, .049, .077, .081)
    for (s in -1..1 step 2) {
        head.box("eye-$s", BLACK_CONCRETE, s * .091, 1.797, .201, .042, .047, .022)
        head.box("brow-$s", GRAY_WOOL, s * .095, 1.843, .204, .104, .03, .04, roll = .136 * s)
        head.box("whisker-$s", LIGHT_GRAY_WOOL, s * .083, 1.707, .233 + .002 * s, .164, .051, .055, roll = -.236 * s)
    }
    head.box("brim", NETHERITE_BLOCK, .0, 1.91, .001, .612, .068, .547, tilt = .036)
    head.box("hat", BLUE_CONCRETE, .0, 2.028, -.025, .411, .209, .391)
    head.box("ribbon", BLACK_WOOL, .0, 1.988, -.024, .427, .079, .405)
    head.box("badge", GOLD_BLOCK, .0, 2.001, .188, .099, .099, .036, roll = PI / 4)
    head.box("badge-core", BLUE_WOOL, .0, 2.001, .207, .047, .047, .021, roll = PI / 4)
}

private fun ExhibitFrame.copperWarden(head: WatchHead) {
    for (s in -1..1 step 2) {
        val x = .182 * s
        val z = -.044 + .084 * s
        box("sole-$s", NETHERITE_BLOCK, x, .063, z + .036, .273, .126, .397)
        box("foot-$s", CUT_COPPER, x, .173, z + .027, .259, .145, .363)
        box("toe-$s", OXIDIZED_COPPER, x, .151, z + .183, .265, .097, .112)
        box("piston-$s", IRON_BLOCK, x, .346, z, .157, .255, .17)
        box("knee-$s", COPPER_BLOCK, x, .493, z, .239, .207, .263)
        box("hub-$s", POLISHED_BLACKSTONE, x, .493, z + .137, .142, .14, .048, roll = PI / 4)
        beam("rod-$s", EXPOSED_COPPER, x, .559, z, s * .126, .861, -.046, .181)
    }

    box("pelvis", CUT_COPPER, .0, .856, -.041, .528, .203, .404)
    box("coupling", POLISHED_BLACKSTONE, .0, 1.009, -.041, .393, .194, .336)
    box("seal", OXIDIZED_COPPER, .0, 1.007, -.037, .426, .043, .359)
    box("boiler", COPPER_BLOCK, .0, 1.314, -.042, .564, .484, .47)
    box("yoke", EXPOSED_COPPER, .0, 1.486, -.039, .617, .217, .418)
    box("neck", POLISHED_BLACKSTONE, .0, 1.614, -.04, .341, .144, .316)
    box("breastplate", CUT_COPPER, .0, 1.342, .166, .45, .368, .115)
    box("grille", NETHERITE_BLOCK, .0, 1.329, .232, .312, .217, .045)
    for (i in -1..1) {
        box("intake-$i", DIAMOND_BLOCK, .079 * i, 1.329, .256, .042, .126, .023, lit = true)
    }

    for (s in -1..1 step 2) {
        val x = .358 * s
        val y = .816 + s * .117
        val z = .194 + s * .094
        box("joint-$s", NETHERITE_BLOCK, x, 1.445, -.053, .244, .282, .361)
        box("shoulder-$s", COPPER_BLOCK, x, 1.53, -.036, .268, .256, .47)
        box("cap-$s", OXIDIZED_COPPER, x, 1.64, -.039, .249, .082, .411)
        box("bolt-$s", EXPOSED_COPPER, x, 1.525, .202, .136, .136, .067, roll = PI / 4)
        beam("arm-$s", POLISHED_BLACKSTONE, x, 1.397, -.041, x, 1.109, -.029, .171)
        box("elbow-$s", OXIDIZED_COPPER, x, 1.132, -.048, .218, .171, .228)
        beam("gauntlet-$s", CUT_COPPER, x, 1.094, -.033, x, y, z, .211)
        box("palm-$s", NETHERITE_BLOCK, x, y, z, .238, .241, .222)
        for (t in -1..1 step 2) {
            box("finger-$s-$t", COPPER_BLOCK, x + .062 * t, y - .041, z + .089, .104, .224, .104)
        }
        box("thumb-$s", EXPOSED_COPPER, x - .113 * s, y + .048, z + .103, .089, .126, .144)
    }

    box("pack", POLISHED_DEEPSLATE, .0, 1.311, -.32, .456, .486, .163)
    for (s in -1..1 step 2) {
        box("cylinder-$s", COPPER_BLOCK, .149 * s, 1.35, -.38, .173, .571, .203)
        box("valve-$s", OXIDIZED_COPPER, .149 * s, 1.57, -.378, .196, .072, .219)
        box("outlet-$s", POLISHED_BLACKSTONE, .149 * s, 1.642, -.385, .107, .063, .108)
    }

    // One large glass eye in a stepped brass housing. The crown clears the fixed shoulder caps.
    head.box("shell", COPPER_BLOCK, .0, 1.888, -.005, .488, .412, .408)
    head.box("crown", CUT_COPPER, .0, 2.084, -.007, .403, .095, .347)
    head.box("fin", OXIDIZED_COPPER, .0, 2.138, -.01, .117, .067, .263)
    head.box("socket", POLISHED_BLACKSTONE, .0, 1.904, .201, .396, .288, .092)
    head.box("housing", GOLD_BLOCK, .0, 1.906, .244, .247, .211, .071)
    head.box("rim", GOLD_BLOCK, .0, 1.906, .249, .187, .186, .072, roll = PI / 4)
    head.box("lens", DIAMOND_BLOCK, .0, 1.906, .283, .169, .157, .069, lit = true)
    head.box("iris", BLACK_CONCRETE, .0, 1.905, .317, .078, .116, .036)
    head.box("reflection", SEA_LANTERN, -.032, 1.954, .338, .036, .036, .024, lit = true)
    for (s in -1..1 step 2) {
        head.box("bearing-$s", EXPOSED_COPPER, .248 * s, 1.875, -.014, .087, .212, .246)
        head.box("wheel-$s", OXIDIZED_COPPER, .293 * s, 1.875, -.014, .067, .134, .134, tilt = PI / 4)
    }
}

private fun ExhibitFrame.desertGuard(head: WatchHead) {
    for (s in -1..1 step 2) {
        val x = .178 * s
        val z = -.051 + s * .108
        box("boot-$s", STRIPPED_DARK_OAK_WOOD, x, .081, z + .054, .208, .162, .332, yaw = .114 * s)
        box("toe-$s", STRIPPED_SPRUCE_WOOD, x + .018 * s, .12, z + .186, .185, .129, .133, tilt = -.261, yaw = .114 * s)
        beam("shin-$s", STRIPPED_SPRUCE_WOOD, x, .129, z, .156 * s, .471, -.015 + .054 * s, .169)
        box("robe-$s", SMOOTH_SANDSTONE, .141 * s, .624, -.047 + .03 * s, .249, .741, .392, roll = s * .135)
        box("hem-$s", YELLOW_TERRACOTTA, .184 * s, .307, -.048 + .03 * s, .263, .07, .407, roll = s * .135)
    }
    box("tunic", BONE_BLOCK, .0, 1.231, -.053, .453, .583, .353)
    box("vest", CYAN_WOOL, .0, 1.348, -.066, .494, .372, .311)
    box("tabard", CYAN_WOOL, .014, .733, .155, .202, .581, .052, tilt = -.122)
    box("border", GOLD_BLOCK, .014, .482, .186, .216, .038, .064, tilt = -.122)
    box("sash", ORANGE_TERRACOTTA, .0, .996, -.014, .54, .165, .403, roll = -.08)
    box("knot", RED_SANDSTONE, -.23, 1.001, .163, .145, .122, .12, roll = PI / 4)
    box("ribbon", ORANGE_TERRACOTTA, -.218, .858, .161, .096, .34, .077, roll = -.172, tilt = -.159)
    box("collar", DARK_PRISMARINE, .0, 1.552, -.047, .456, .152, .412)
    box("scarf", CYAN_WOOL, -.095, 1.379, -.229, .268, .375, .094, roll = .376, tilt = .126)
    box("scarf-tail", CYAN_WOOL, -.111, 1.053, -.268, .221, .554, .066, roll = -.184, tilt = .146)
    box("fringe", GOLD_BLOCK, -.156, .812, -.302, .232, .045, .081, roll = -.184, tilt = .146)
    for (s in -1..1 step 2) {
        box("braid-$s", GOLD_BLOCK, s * .121, 1.336, .132, .039, .366, .042, roll = -.324 * s)
        box("sleeve-$s", SMOOTH_SANDSTONE, s * .299, 1.374, -.046, .211, .317, .333, roll = -.245 * s)
        box("band-$s", YELLOW_TERRACOTTA, s * .332, 1.259, -.043, .235, .068, .353, roll = -.245 * s)
    }

    beam("arm", TERRACOTTA, -.332, 1.248, -.039, -.367, 1.058, -.011, .146)
    beam("brace", DARK_PRISMARINE, -.365, 1.079, -.011, -.302, 1.001, .097, .158)
    box("fist", BROWN_CONCRETE, -.296, 1.01, .11, .143, .166, .13, roll = -.349)
    beam("elbow", TERRACOTTA, .333, 1.261, -.027, .382, .985, .067, .15)
    beam("vambrace", DARK_PRISMARINE, .382, 1.013, .054, .317, .882, .316, .153)
    box("grip", BROWN_CONCRETE, .31, .887, .323, .163, .156, .166, roll = -.387)
    beam("hilt", STRIPPED_DARK_OAK_WOOD, .416, .841, .35, .168, .95, .35, .062)
    box("pommel", GOLD_BLOCK, .42, .838, .35, .081, .085, .083, roll = -.427)
    box("guard", GOLD_BLOCK, .186, .944, .35, .051, .313, .103, roll = -.415)
    box("guard-gem", DIAMOND_BLOCK, .191, .942, .408, .067, .067, .035, roll = PI / 4)
    // The cutting edge widens at the belly, then hooks sharply back to the point.
    box("blade-root", IRON_BLOCK, .048, 1.004, .35, .099, .307, .048, roll = 1.161)
    box("blade-belly", IRON_BLOCK, -.165, 1.124, .35, .124, .267, .043, roll = .972)
    box("blade-curve", IRON_BLOCK, -.316, 1.283, .35, .104, .224, .039, roll = .616)
    box("blade-tip", IRON_BLOCK, -.404, 1.454, .35, .055, .204, .035, roll = .332)
    box("blade-point", IRON_BLOCK, -.44, 1.575, .35, .029, .104, .03, roll = .137)
    beam("fuller", SMOOTH_QUARTZ, .16, 1.01, .373, -.088, 1.117, .373, .021)

    head.box("face", TERRACOTTA, .0, 1.775, .002, .373, .32, .367)
    head.box("veil", DARK_PRISMARINE, .0, 1.689, .153, .39, .142, .142)
    head.box("mask", CYAN_WOOL, .0, 1.73, .209, .382, .079, .062, roll = -.082)
    for (s in -1..1 step 2) {
        head.box("eye-$s", BONE_BLOCK, .089 * s, 1.81, .186, .092, .042, .024)
        head.box("pupil-$s", BLACK_CONCRETE, .081 * s, 1.81, .199, .043, .051, .019)
        head.box("brow-$s", BROWN_CONCRETE, .09 * s, 1.848, .199, .132, .028, .031, roll = .138 * s)
    }
    head.box("cloth", SMOOTH_SANDSTONE, .0, 1.922, -.04, .473, .174, .396)
    head.box("drape", BONE_BLOCK, .0, 1.81, -.184, .409, .386, .152)
    head.box("wrap", WHITE_WOOL, .0, 2.013, -.018, .519, .172, .479, roll = -.124)
    head.box("top", BONE_BLOCK, .0, 2.105, -.024, .376, .118, .389, roll = .042)
    head.box("pleat", BONE_BLOCK, -.106, 1.962, .181, .308, .114, .147, roll = -.389)
    head.box("fold", SMOOTH_SANDSTONE, .107, 1.952, .183, .306, .123, .156, roll = .326)
    head.box("brooch", GOLD_BLOCK, .0, 1.95, .263, .112, .112, .045, roll = PI / 4)
    head.box("turquoise", DIAMOND_BLOCK, .0, 1.95, .286, .066, .066, .029, roll = PI / 4)
}
