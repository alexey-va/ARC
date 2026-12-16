package ru.arc.weaving

import org.bukkit.Material.*
import kotlin.math.PI
import kotlin.math.sin

/** A fireclay hood on the stopped wheel. The pot rests on its own shelf above the glowing grate. */
internal fun ExhibitFrame.studioKiln(design: PotteryDesign, secondsLeft: Int) {
    potteryWheelBody(0.0)
    box("kiln-foot", POLISHED_BLACKSTONE, 0, 1.43, 0, 1.342, .08, 1.127)
    box("kiln-coals", MAGMA_BLOCK, 0, 1.51, 0, 1.19, .08, 1.024, lit = true)
    box("kiln-shelf", SMOOTH_RED_SANDSTONE, 0, 1.575, 0, 1.26, .05, 1.065)
    box("kiln-back", RED_TERRACOTTA, 0, 2.084, -.505, 1.24, .97, .094)
    for (side in listOf(-1, 1)) {
        box("kiln-wall$side", BRICKS, side * .581, 2.02, -.034, .144, 1.1, .993)
        box("kiln-jamb$side", CUT_SANDSTONE, side * .584, 1.919, .47, .158, .894, .16)
        box("kiln-arch$side", SMOOTH_SANDSTONE, side * .432, 2.448, .472,
            .153, .402, .163, roll = side * PI / 4)
        // Keep the fire at the edge of the opening, clear of the glaze. Bank it in the final seconds.
        val flame = (.25 + .12 * sin(secondsLeft * 2.4 + side)) * minOf(secondsLeft / 3.0, 1.0)
        box("kiln-flame$side", SHROOMLIGHT, side * .445, 1.593 + flame / 2, .4,
            .098, flame + .02, .112, roll = side * .09, lit = true, ticks = 18)
        box("kiln-core$side", OCHRE_FROGLIGHT, side * .432, 1.595 + flame / 4, .45,
            .061, flame / 2 + .01, .052, lit = true, ticks = 18)
    }
    box("kiln-lintel", SMOOTH_SANDSTONE, 0, 2.57, .475, .642, .132, .166)
    box("kiln-key", COPPER_BLOCK, 0, 2.56, .495, .149, .166, .157)
    box("kiln-roof", ORANGE_TERRACOTTA, 0, 2.608, -.035, 1.327, .116, 1.054)
    box("kiln-crown", TERRACOTTA, 0, 2.711, -.06, 1.109, .09, .923)
    box("kiln-flue", BRICKS, 0, 2.825, -.122, .395, .138, .42)
    box("kiln-cap", OXIDIZED_COPPER, 0, 2.924, -.122, .463, .06, .488)
    box("kiln-vent", BLACK_CONCRETE, 0, 2.957, -.122, .295, .006, .32)

    // Reuse every vessel key and the actual fired dimensions. Only this personal frame adds the shelf.
    val first = boxes.size
    design.drawVessel(this, true, .0)
    for (i in first until boxes.size) {
        val part = boxes[i]
        boxes[i] = part.copy(y = part.y + 1.60f, lit = true, ticks = 4)
    }
}
