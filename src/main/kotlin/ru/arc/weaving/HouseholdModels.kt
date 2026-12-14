package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val sides = listOf(-1, 1)

/** Upper feathers pivot at the brass shoulder pins. The primary feathers follow the same hinge. */
internal fun ExhibitFrame.postOwl(spread: Double) {
    val mail = spread > 0.0
    box("post", STRIPPED_DARK_OAK_WOOD, 0, 1.77, -.31, .23, 1.48, .23)
    box("mailbox", STRIPPED_MANGROVE_WOOD, 0, 1.325, .018, .82, .49, .73)
    box("step", DARK_OAK_PLANKS, 0, 1.115, .01, .93, .107, .84)
    box("roof", WAXED_OXIDIZED_CUT_COPPER, 0, 1.588, .02, .958, .101, .867)
    box("mouth", BLACK_CONCRETE, 0, 1.438, .388, .615, .077, .042)
    box("hood", GOLD_BLOCK, 0, 1.501, .445, .705, .042, .16, tilt = .13)
    box("crest", CUT_COPPER, 0, 1.267, .39, .142, .142, .057, roll = PI / 4)
    box("keyhole", POLISHED_BLACKSTONE, 0, 1.27, .428, .048, .073, .027)
    box("perch", STRIPPED_SPRUCE_WOOD, 0, 1.727, .056, .747, .105, .154)
    box("tail", OXIDIZED_COPPER, 0, 1.842, -.154, .161, .414, .115, tilt = -.19)
    box("body", CUT_COPPER, 0, 2.013, .041, .389, .493, .375)
    box("bib", STRIPPED_BIRCH_WOOD, 0, 2.034, .196, .305, .412, .139)
    box("chevron", RAW_GOLD_BLOCK, 0, 1.935, .275, .082, .082, .021, roll = PI / 4)
    box("collar", OXIDIZED_COPPER, 0, 2.233, .045, .429, .071, .426)
    box("head", CUT_COPPER, 0, 2.473, .034, .599, .432, .47)
    box("crown", EXPOSED_COPPER, 0, 2.675, .044, .487, .115, .41)
    box("beak", GOLD_BLOCK, 0, 2.369, .397, .105, .105, .104, roll = PI / 4)
    for (s in sides) {
        box("claw$s", GOLD_BLOCK, s * .108, 1.792, .123, .108, .117, .201)
        box("tuft$s", CUT_COPPER, s * .221, 2.72, .022, .107, .27, .278, roll = -s * .437)
        box("tip$s", GOLD_BLOCK, s * .277, 2.827, .027, .087, .09, .234, roll = -s * .437)
        box("mask$s", SMOOTH_SANDSTONE, s * .146, 2.477, .28, .245, .251, .095, roll = s * .135)
        box("iris$s", GOLD_BLOCK, s * .146, 2.491, .348, .151, .151, .068, roll = PI / 4, lit = mail)
        box("pupil$s", BLACK_CONCRETE, s * .146, 2.491, .389, .096, .126, .034)
        box("glint$s", PEARLESCENT_FROGLIGHT, s * .146 - .021, 2.522, .412, .034, .039, .015, lit = true)
        box("brow$s", STRIPPED_DARK_OAK_WOOD, s * .172, 2.628, .331, .332, .057, .104, roll = s * .278)
        box("cap$s", GOLD_BLOCK, s * .069, 2.09, .27, .119, .038, .035, roll = s * .472)

        // The narrow site leaves room for a high V, with the tips tucked behind the ears.
        val angle = .133 + 2.64 * spread
        val turn = 1.29 * sin(PI * spread) * (1.0 + .48 * (1.0 - sin(PI * spread)))
        fun feather(id: String, m: Material, u: Double, v: Double, z: Double, w: Double, h: Double, d: Double) {
            val out = u * cos(angle) + v * sin(angle)
            val x = .248 + out * cos(turn) + (z - .09) * sin(turn)
            val y = 2.142 + u * sin(angle) - v * cos(angle)
            box("wing$s-$id", m, s * x, y, .09 + (z - .09) * cos(turn) - out * sin(turn),
                w, h, d, roll = s * angle, yaw = s * turn, ticks = 4)
        }
        feather("root", WAXED_OXIDIZED_COPPER, .0, .119, -.053, .189, .368, .236)
        for (i in 0..2) {
            val length = .415 - .07 * i
            feather("quill$i", if (i == 1) WEATHERED_COPPER else OXIDIZED_COPPER,
                (i - 1) * .064, length / 2, .073, .053, length, .093)
            feather("gold$i", GOLD_BLOCK, (i - 1) * .064, length - .034, .126, .049, .053, .036)
        }
        box("pin$s", GOLD_BLOCK, s * .244, 2.139, .144, .115, .115, .099, roll = PI / 4)
    }
}

private fun Material?.mailColor(fallback: Material) = when (this?.name?.substringBefore('_')) {
    "LEATHER" -> TERRACOTTA
    "COPPER" -> CUT_COPPER
    "GOLDEN" -> GOLD_BLOCK
    "DIAMOND" -> DIAMOND_BLOCK
    "NETHERITE" -> NETHERITE_BLOCK
    "CHAINMAIL" -> POLISHED_ANDESITE
    "TURTLE" -> MOSS_BLOCK
    "IRON" -> IRON_BLOCK
    "ELYTRA" -> LIGHT_GRAY_CONCRETE
    else -> fallback
}

internal fun ExhibitFrame.turnWardrobe(suits: List<Array<Material?>>, row: Int, phase: Double) {
    box("floor", STRIPPED_DARK_OAK_WOOD, 0, 1.09, 0, 2.934, .113, 1.14)
    box("rim", GOLD_BLOCK, 0, 1.117, .573, 2.791, .025, .02)
    box("canopy", DARK_OAK_PLANKS, 0, 2.799, 0, 2.915, .135, .943)
    box("crown", STRIPPED_SPRUCE_WOOD, 0, 2.904, 0, 2.638, .077, .793)
    box("track", WAXED_EXPOSED_COPPER, 0, 2.723, 0, 2.502, .065, .775)
    box("canopy-line", GOLD_BLOCK, 0, 2.806, .475, 2.778, .023, .017)
    box("pointer", GOLD_BLOCK, 0, 2.769, .489, .201, .201, .082, roll = PI / 4)
    box("mark", listOf(RED_WOOL, BLUE_WOOL, CYAN_WOOL)[row], 0, 2.769, .536, .123, .123, .046, roll = PI / 4)
    for (s in sides) {
        box("end$s", DARK_OAK_PLANKS, s * .948, .534, -.023, .872, .889, .928)
        box("door$s", STRIPPED_SPRUCE_WOOD, s * .948, .544, .461, .735, .711, .075)
        box("panel$s", STRIPPED_DARK_OAK_WOOD, s * .948, .544, .509, .535, .526, .061)
        box("pull$s", GOLD_BLOCK, s * .948, .563, .565, .149, .15, .076, roll = PI / 4)
        box("foot$s", STRIPPED_DARK_OAK_WOOD, s * 1.205, .103, -.005, .297, .194, .967)
        box("post$s", STRIPPED_DARK_OAK_WOOD, s * 1.37, 1.943, -.035, .126, 1.633, .763)
        box("inlay$s", STRIPPED_SPRUCE_WOOD, s * 1.367, 1.943, .346, .061, 1.538, .039)
        box("collar$s", GOLD_BLOCK, s * 1.367, 2.573, -.017, .193, .071, .845)
    }
    for (n in suits.indices) {
        val set = suits[n]
        val radians = n * 2 * PI / 3 - phase
        val x = 1.003 * sin(radians)
        val z = .302 * cos(radians)
        val ribbon = listOf(RED_WOOL, BLUE_WOOL, CYAN_WOOL)[n]
        val chest = set[2].mailColor(STRIPPED_BIRCH_WOOD)
        val leg = set[1].mailColor(STRIPPED_OAK_WOOD)
        fun panel(key: String, mat: Material, dx: Double, y: Double, dz: Double, w: Double, h: Double, d: Double, roll: Double = .0) {
            box("rail$n-$key", mat, x + dx, y, z + dz, w, h, d, roll = roll, ticks = 4)
        }
        panel("hook", GOLD_BLOCK, .0, 2.624, .0, .051, .14, .053)
        panel("mast", STRIPPED_DARK_OAK_WOOD, .0, 1.943, .0, .091, 1.395, .095)
        panel("head", set[3].mailColor(STRIPPED_OAK_WOOD), .0, 2.424, .0, .258, .253, .224)
        if (set[3] != null) {
            panel("visor", POLISHED_BLACKSTONE, .0, 2.419, .113, .205, .063, .025)
            panel("brim", set[3].mailColor(IRON_BLOCK), .0, 2.477, .112, .29, .047, .105)
        }
        panel("mantle", ribbon, .0, 2.266, .0, .354, .078, .236)
        panel("torso", chest, .0, 2.026, .0, .304, .412, .201)
        panel("sash", ribbon, -.04, 2.058, .111, .078, .409, .032, -.41)
        panel("belt", STRIPPED_DARK_OAK_WOOD, .0, 1.838, .009, .334, .071, .245)
        panel("clasp", GOLD_BLOCK, .0, 1.839, .145, .074, .076, .023)
        panel("stand", WAXED_CUT_COPPER, .0, 1.194, .0, .452, .087, .333)
        for (s in sides) {
            val wings = set[2] == ELYTRA
            if (wings) panel("wing$s", LIGHT_GRAY_WOOL, s * .172, 1.901, -.108, .153, .742, .067, s * .205)
            panel("arm$s", chest, s * .194, 2.124, -.003, .099, .241, .191, s * .209)
            panel("leg$s", leg, s * .08, 1.605, .0, .13, .398, .166)
            panel("shoe$s", set[0].mailColor(STRIPPED_DARK_OAK_WOOD), s * .081, 1.326, .041, .145, .175, .236)
        }
        text("number$n", (n + 1).toString(), x, 1.199, z + .185, .386, ticks = 4)
    }
}

/** Nine numbered handles map to exactly one physical row, including empty cells. */
internal fun ExhibitFrame.shulkerRack(boxes: List<RackBox?>, page: Int, pulled: Int) {
    box("back", STRIPPED_DARK_OAK_WOOD, 0, 2.422, -.428, 4.491, 2.935, .112)
    box("sill", DARK_OAK_PLANKS, 0, 1.049, 0, 4.89, .164, 1.101)
    box("cap", WAXED_OXIDIZED_CUT_COPPER, 0, 3.809, 0, 4.911, .13, 1.059)
    box("lip", DARK_OAK_PLANKS, 0, 3.921, 0, 4.672, .114, .945)
    box("trim", GOLD_BLOCK, 0, 3.796, .528, 4.693, .03, .023)
    for (s in sides) {
        box("case$s", STRIPPED_DARK_OAK_WOOD, s * 1.412, .55, -.018, 1.803, .876, .963)
        box("base$s", DARK_OAK_PLANKS, s * 1.416, .104, .009, 1.853, .195, 1.035)
        box("panel$s", STRIPPED_SPRUCE_WOOD, s * 1.403, .557, .484, 1.645, .64, .094)
        box("brace$s", WAXED_OXIDIZED_CUT_COPPER, s * 1.393, .56, .545, 1.311, .113, .059)
        box("handle$s", GOLD_BLOCK, s * 1.393, .568, .59, .208, .181, .059, roll = PI / 4)
        box("post$s", WAXED_OXIDIZED_CUT_COPPER, s * 2.296, 2.42, .0, .208, 2.669, .919)
        box("edge$s", STRIPPED_DARK_OAK_WOOD, s * 2.292, 2.429, .457, .136, 2.518, .083)
        box("divider$s", DARK_OAK_PLANKS, s * .725, 2.439, -.029, .104, 2.659, .881)
    }
    for (level in 0..1) {
        box("rail$level", STRIPPED_SPRUCE_WOOD, 0, 1.961 + level * .9, .022, 4.391, .103, .917)
    }
    for (i in 0..2) {
        box("mark$i", if (i == page) GOLD_BLOCK else STRIPPED_DARK_OAK_WOOD, (i - 1) * .244,
            1.047, .565, .114, .067, .054)
    }
    boxes.forEachIndexed { index, box ->
        val x = (index % 3 - 1) * 1.45
        val y = 3.315 - (index / 3) * .9
        val z = if (index == pulled) .123 else .0
        val color = box?.color ?: STRIPPED_SPRUCE_WOOD
        fun face(key: String, mat: Material, dx: Double, dy: Double, dz: Double, w: Double, h: Double, d: Double) {
            box("rack$index-$key", mat, x + dx, y + dy, z + dz, w, h, d, ticks = 4)
        }
        face("base", if (box == null) STRIPPED_DARK_OAK_WOOD else color, .0, -.151, -.003, 1.216, .446, .715)
        face("top", color, .0, .224, -.005, 1.266, .279, .736)
        face("plate", POLISHED_BLACKSTONE, .0, .067, .362, .32, .196, .069)
        face("handle", if (box == null) EXPOSED_COPPER else GOLD_BLOCK, .0, .076, .437, .24, .084, .104)
        face("gauge", BLACK_CONCRETE, .067, -.212, .357, .823, .079, .033)
        face("tag", SMOOTH_SANDSTONE, -.464, -.208, .369, .203, .163, .043)
        if (box != null && box.filled > 0) {
            val length = .789 * box.filled / 27
            face("fill", OCHRE_FROGLIGHT, -.327 + length / 2, -.212, .385, length, .044, .017)
        }
        text("tag$index", (page * 9 + index + 1).toString(), x - .464, y - .209, z + .407,
            .461, 0x45231B, ticks = 4)
    }
}

internal fun ExhibitFrame.secretShelves(progress: Double, pulled: Int) {
    val walnut = STRIPPED_DARK_OAK_WOOD
    val trim = STRIPPED_SPRUCE_WOOD
    box("upper-back", walnut, 0, 2.857, -.425, 4.651, 1.596, .137)
    box("transom", DARK_OAK_PLANKS, 0, 2.093, -.01, 4.92, .128, 1.018)
    box("architrave", trim, 0, 3.369, .0, 4.931, .157, 1.04)
    box("gold-line", GOLD_BLOCK, 0, 3.354, .527, 4.707, .03, .025)
    box("attic", DARK_OAK_PLANKS, 0, 3.536, 0, 4.728, .184, .952)
    box("crest", STRIPPED_MANGROVE_WOOD, 0, 3.687, .0, 2.473, .168, .887)
    box("gem", GOLD_BLOCK, 0, 3.727, .464, .315, .315, .109, roll = PI / 4)
    box("ruby", REDSTONE_BLOCK, 0, 3.727, .535, .196, .196, .066, roll = PI / 4)
    for (s in sides) {
        box("post$s", walnut, s * 2.332, 1.657, -.024, .17, 3.269, .954)
        box("capital$s", trim, s * 2.327, 3.152, -.004, .256, .182, 1.012)
        box("plinth$s", trim, s * 2.326, .128, .002, .3, .217, 1.047)
        box("spine$s", trim, s * 2.332, 1.621, .465, .081, 2.772, .059)
        box("end$s", GOLD_BLOCK, s * 2.326, 3.668, .036, .168, .178, .308, roll = PI / 4)
        box("slope$s", trim, s * 1.524, 3.648, .007, .751, .119, .754, roll = -s * .262)
    }
    // Stop every stationary shelf and face at the edge of the left 1×2 opening.
    for ((i, x) in listOf(-1.949, .003, .958, 1.835).withIndex()) {
        val width = if (i == 0) .62 else if (i == 3) .787 else .931
        val low = if (i == 1) 1 else 0
        for (row in low..1) {
            box("library$i-$row", BOOKSHELF, x, row + .493, -.014, width, .943, .855)
            box("bottom$i-$row", walnut, x, row + .057, .028, width + .012, .089, .926)
        }
    }
    box("upright", walnut, .48, 1.006, -.013, .108, 1.952, .936)
    box("fillet", trim, 1.417, .998, -.009, .116, 1.95, .955)
    val colors = listOf(RED_WOOL, BLUE_TERRACOTTA, WAXED_OXIDIZED_COPPER, ORANGE_TERRACOTTA,
        PURPLE_WOOL, GREEN_TERRACOTTA, CYAN_WOOL)
    for (i in colors.indices) {
        val x = (i - 3) * .61
        val height = 1.006 + listOf(.062, .115, -.014, .1, .069, -.033, .092)[i]
        val z = if (i == pulled) .156 else .0
        val center = 2.157 + height / 2
        box("book$i", colors[i], x, center, z - .012, .512, height, .696, ticks = 4)
        box("edge$i", walnut, x - .214, center, z + .348, .056, height * .969, .046, ticks = 4)
        for (s in sides) {
            box("band$i-$s", GOLD_BLOCK, x, center + s * height * .372, z + .367, .478, .04, .057, ticks = 4)
        }
        box("label$i", STRIPPED_BIRCH_WOOD, x, center, z + .351, .268, .239, .05, roll = PI / 4, ticks = 4)
        text("number$i", (i + 1).toString(), x, center, z + .394, .688, 0x3E2315, ticks = 4)
    }
    // Each half turns around its outer stile. At 90° even the rear faces clear the opening.
    val rotation = PI * .5 * progress
    for (s in sides) {
        val hinge = -1 + s * .608
        fun leaf(key: String, mat: Material, u: Double, y: Double, front: Double, w: Double, h: Double, d: Double) {
            val x = hinge + s * (-u * cos(rotation) + front * sin(rotation))
            val z = -.024 + u * sin(rotation) + front * cos(rotation)
            box("leaf$s-$key", mat, x, y, z, w, h, d, yaw = s * rotation, ticks = 4)
        }
        leaf("back", walnut, .306, 1.011, -.06, .569, 1.993, .074)
        leaf("stile", trim, .558, 1.014, .031, .087, 1.982, .121)
        for (k in 0..3) {
            leaf("shelf$k", trim, .267, .06 + .642 * k, .039, .512, .079, .166)
            if (k < 3) leaf("books$k", BOOKSHELF, .266, .387 + .642 * k, .022, .492, .567, .119)
        }
        leaf("hinge", GOLD_BLOCK, .039, 1.264, .135, .068, .27, .066)
    }
}

internal fun ExhibitFrame.guestShelf() {
    val oak = STRIPPED_OAK_WOOD
    val teal = WAXED_OXIDIZED_CUT_COPPER
    val china = SMOOTH_QUARTZ
    box("sideboard", STRIPPED_SPRUCE_WOOD, 0, 1.083, -.018, 2.89, .133, 1.066)
    box("counter", CALCITE, 0, 1.192, 0, 2.968, .086, 1.134)
    box("runner", RED_WOOL, 0, 1.25, .075, 2.602, .035, .906)
    box("back", STRIPPED_BIRCH_WOOD, 0, 1.97, -.423, 2.688, 1.52, .121)
    box("shelf", oak, 0, 2.095, -.158, 2.74, .096, .813)
    box("cornice", teal, 0, 2.764, -.121, 2.943, .137, .882)
    box("cove", STRIPPED_DARK_OAK_WOOD, 0, 2.867, -.151, 2.692, .074, .788)
    box("line", GOLD_BLOCK, 0, 2.754, .324, 2.801, .027, .022)
    for (s in sides) {
        box("low$s", STRIPPED_DARK_OAK_WOOD, s * .949, .562, -.01, .875, .943, .947)
        box("door$s", teal, s * .947, .551, .481, .737, .762, .08)
        box("panel$s", OXIDIZED_COPPER, s * .949, .558, .534, .562, .597, .042)
        box("knob$s", GOLD_BLOCK, s * .712, .657, .571, .091, .124, .071)
        box("foot$s", STRIPPED_SPRUCE_WOOD, s * 1.185, .091, .0, .243, .179, .986)
        box("column$s", oak, s * 1.321, 1.971, -.123, .122, 1.465, .702)
        box("brace$s", teal, s * 1.153, 1.899, .068, .091, .417, .292, roll = s * .754)
        for (j in 0..1) {
            val x = s * (.644 + .372 * j)
            box("cup$s-$j", if (j == 1) LIGHT_BLUE_CONCRETE else china, x, 2.26, -.031, .219, .214, .216)
            box("rim$s-$j", GOLD_BLOCK, x, 2.365, -.029, .234, .026, .234)
            box("tea$s-$j", BROWN_TERRACOTTA, x, 2.38, -.027, .181, .016, .172)
            box("ear$s-$j", china, x + s * .19, 2.262, -.019, .035, .129, .043)
            for (k in sides) box("grip$s-$j-$k", china, x + s * .15, 2.262 + k * .056, -.02, .108, .033, .04)
        }
    }
    for (i in -1..1) {
        val x = i * .82
        box("base$i", SMOOTH_SANDSTONE, x, 1.286, .205, .482, .047, .452)
        box("dish$i", china, x, 1.331, .205, .664, .048, .577)
        box("gilt$i", GOLD_BLOCK, x, 1.359, .48, .563, .022, .034)
    }
    box("pot", WHITE_GLAZED_TERRACOTTA, 0, 2.339, -.062, .487, .38, .447)
    box("lip", teal, 0, 2.536, -.06, .428, .062, .398)
    box("lid", china, 0, 2.595, -.056, .304, .062, .284)
    box("peg", GOLD_BLOCK, 0, 2.646, -.059, .082, .079, .081)
    box("spout", china, .321, 2.444, -.064, .104, .337, .099, roll = -.705)
    box("ear", teal, -.368, 2.388, -.066, .051, .251, .081)
    for (s in sides) box("loop$s", teal, -.295, 2.388 + s * .106, -.067, .163, .047, .069)
}
