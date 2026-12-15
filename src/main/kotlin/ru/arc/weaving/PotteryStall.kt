package ru.arc.weaving

import org.bukkit.Material.*
import kotlin.math.PI

internal fun ExhibitFrame.potteryStall() {
    val kiln = 2.075
    box("stall-plinth", POLISHED_BLACKSTONE, kiln, .078, -.23, 1.016, .156, 1.22)
    box("stall-base", MUD_BRICKS, kiln, .314, -.233, .97, .316, 1.14)
    box("stall-vent", POLISHED_BLACKSTONE, kiln, .31, .346, .458, .103, .042)
    box("stall-hearth", SMOOTH_RED_SANDSTONE, kiln, .522, -.193, 1.014, .1, 1.30)
    box("stall-kiln", ORANGE_TERRACOTTA, kiln, .958, -.31, .989, .772, 1.002)
    box("stall-brow", ORANGE_TERRACOTTA, kiln, 1.215, .183, .978, .224, .171)

    // The hot brick lining sits behind a chamfered sandstone arch.
    box("stall-throat", POLISHED_BLACKSTONE, kiln, .826, .231, .706, .508, .118)
    box("stall-vault", POLISHED_BLACKSTONE, kiln, 1.084, .228, .465, .238, .117)
    box("stall-firebrick", MAGMA_BLOCK, kiln, .812, .298, .559, .439, .052, lit = true)
    box("stall-coals", SHROOMLIGHT, kiln, .748, .336, .49, .282, .043, lit = true)
    box("stall-flame", SHROOMLIGHT, kiln - .053, .914, .332, .161, .262, .038, roll = -.2, lit = true)
    box("stall-heart", OCHRE_FROGLIGHT, kiln + .094, .772, .369, .126, .307, .045, roll = .174, lit = true)
    box("stall-ember", OCHRE_FROGLIGHT, kiln - .058, .703, .369, .181, .17, .041, lit = true)
    for (s in listOf(-1, 1)) {
        box("stall-jamb$s", SANDSTONE, kiln + s * .402, .844, .298, .179, .544, .245)
        box("stall-arch$s", SMOOTH_SANDSTONE, kiln + s * .264, 1.166, .302, .182, .357, .25, roll = s * PI / 4)
    }
    box("stall-keystone", CUT_SANDSTONE, kiln, 1.255, .318, .293, .189, .269)
    box("stall-grate", POLISHED_BLACKSTONE, kiln, .646, .404, .677, .065, .061)

    box("stall-shoulder", ORANGE_TERRACOTTA, kiln, 1.391, -.206, .996, .174, 1.134)
    box("stall-dome", TERRACOTTA, kiln, 1.557, -.242, .858, .158, .989)
    box("stall-crown", TERRACOTTA, kiln, 1.704, -.273, .696, .136, .833)
    box("stall-collar", OXIDIZED_COPPER, kiln, 1.828, -.314, .555, .112, .643)
    box("stall-stack", BRICKS, kiln, 2.207, -.34, .396, .646, .455)
    box("stall-cap-band", OXIDIZED_COPPER, kiln, 2.507, -.34, .442, .064, .496)
    box("stall-cap", POLISHED_BLACKSTONE, kiln, 2.59, -.34, .516, .12, .563)
    box("stall-flue", BLACK_CONCRETE, kiln, 2.654, -.34, .32, .012, .346)

    val rack = -2.045
    box("stall-woodbin", STRIPPED_DARK_OAK_WOOD, rack, .065, -.163, .994, .13, 1.108)
    box("stall-bin-back", DARK_OAK_PLANKS, rack, .407, -.627, .928, .554, .144)
    box("stall-log", SPRUCE_LOG, rack, .246, -.106, .226, .896, .232, tilt = PI / 2)
    for (s in listOf(-1, 1)) {
        box("stall-bin$s", STRIPPED_SPRUCE_WOOD, rack + s * .43, .407, -.135, .111, .554, .98)
        box("stall-log$s", SPRUCE_LOG, rack + s * .241, .246, -.117 + s * .026, .228, .894, .232, tilt = PI / 2)
        box("stall-split$s", STRIPPED_SPRUCE_LOG, rack + s * .129, .466, -.11 - s * .025, .244, .858, .208, tilt = PI / 2)
        box("stall-post$s", STRIPPED_SPRUCE_WOOD, rack + s * .415, 1.142, -.64, .125, .692, .141)
        beam("stall-brace$s", DARK_OAK_PLANKS, rack + s * .415, 1.04, -.64, rack + s * .415, 1.5, -.18, .092)
    }
    box("stall-shelf-low", STRIPPED_OAK_WOOD, rack, .74, -.155, 1.054, .112, 1.155)
    box("stall-shelf-high", STRIPPED_OAK_WOOD, rack, 1.54, -.179, 1.019, .104, 1.087)
    box("stall-apron", STRIPPED_DARK_OAK_WOOD, rack, 1.452, .276, .966, .072, .11)
    PotteryDesign.presets[1].drawSample(this, "stall-bowl", rack, .796, -.084, .74)
    PotteryDesign.presets[0].drawSample(this, "stall-amphora", rack, 1.592, -.104, .68)

    for (s in listOf(-1, 1)) {
        box("stall-pier$s", MUD_BRICKS, s * 1.49, .13, -1.018, .387, .26, .356)
    }
    box("stall-wall", TERRACOTTA, 0, .52, -1.018, 3.635, .52, .344)
    box("stall-ledge", SMOOTH_RED_SANDSTONE, 0, .826, -1.018, 3.701, .092, .404)
}
