package ru.arc.weaving

import org.bukkit.Material
import org.bukkit.Material.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A twelve-hour dial viewed from local +Z, with positive X on the player's right. */
internal object ClockModel {
    private const val AXLE = 2.64f
    private const val TURN = (2 * PI).toFloat()
    private const val EIGHTH_TURN = TURN / 8

    fun parts(minute: Int): List<LoomDisplayPart> = frame + hands(minute)

    fun hands(minute: Int): List<LoomDisplayPart> = buildList {
        val hour = minute % 720 * TURN / 720
        val minuteHand = minute % 60 * TURN / 60
        add(LoomDisplayPart("clock-7-hand-hour", GOLD_BLOCK, .20f * sin(hour), AXLE + .20f * cos(hour),
            .539f, .081f, .52f, .032f, lit = true, roll = -hour))
        add(LoomDisplayPart("clock-7-hand-hour-tip", GOLD_BLOCK, .451f * sin(hour), AXLE + .451f * cos(hour),
            .542f, .137f, .137f, .039f, lit = true, roll = EIGHTH_TURN - hour))
        add(LoomDisplayPart("clock-7-hand-minute", SEA_LANTERN, .286f * sin(minuteHand), AXLE + .286f * cos(minuteHand),
            .58f, .044f, .744f, .026f, lit = true, roll = -minuteHand))
        add(LoomDisplayPart("clock-7-hand-minute-tip", DIAMOND_BLOCK, .65f * sin(minuteHand), AXLE + .65f * cos(minuteHand),
            .581f, .082f, .082f, .035f, lit = true, roll = EIGHTH_TURN - minuteHand))
    }

    private val frame = buildList {
        add(LoomDisplayPart("clock-4-trunk", NETHERITE_BLOCK, 0f, 1.58f, -.041f, 1.025f, 1.04f, .763f))
        add(LoomDisplayPart("clock-4-panel", DARK_PRISMARINE, 0f, 1.513f, .341f, .841f, .859f, .047f))
        add(LoomDisplayPart("clock-4-hatch", CHISELED_TUFF_BRICKS, 0f, 1.422f, -.428f, .812f, .648f, .069f))
        for (s in listOf(-1, 1)) {
            add(LoomDisplayPart("clock-4-base$s", NETHERITE_BLOCK, s * .982f, .085f, -.006f, .952f, .17f, 1.026f))
            add(LoomDisplayPart("clock-4-rail$s", GOLD_BLOCK, s * .939f, .176f, -.006f, .871f, .041f, .95f))
            add(LoomDisplayPart("clock-4-plinth$s", CHISELED_TUFF_BRICKS, s * .893f, .313f, -.006f, .791f, .244f, .863f))
            add(LoomDisplayPart("clock-4-cap$s", NETHERITE_BLOCK, s * .924f, .457f, -.006f, .857f, .087f, .92f))
            val pier = s * 1.188f
            add(LoomDisplayPart("clock-4-pier$s", POLISHED_BASALT, pier, 1.757f, -.025f, .22f, 2.53f, .67f))
            add(LoomDisplayPart("clock-4-stripe$s", OXIDIZED_COPPER, pier, 1.747f, .317f, .141f, 2.502f, .049f))
            add(LoomDisplayPart("clock-4-moulding$s", GOLD_BLOCK, pier, 1.746f, .346f, .031f, 2.503f, .036f))
            add(LoomDisplayPart("clock-4-collar$s", GOLD_BLOCK, pier, 3.037f, -.025f, .285f, .091f, .79f))
            add(LoomDisplayPart("clock-4-capital$s", NETHERITE_BLOCK, pier, 3.104f, -.025f, .388f, .091f, .838f))
            add(LoomDisplayPart("clock-4-flute$s", OXIDIZED_COPPER, s * 1.3f, 1.739f, -.025f, .043f, 2.477f, .266f))
            add(LoomDisplayPart("clock-4-spine$s", DARK_PRISMARINE, pier, 1.746f, -.37f, .136f, 2.496f, .044f))
            add(LoomDisplayPart("clock-4-socket$s", NETHERITE_BLOCK, pier, .609f, -.025f, .292f, .229f, .784f))
            add(LoomDisplayPart("clock-4-foot$s", GOLD_BLOCK, pier, .731f, -.025f, .284f, .066f, .792f))
            add(LoomDisplayPart("clock-4-band$s", GOLD_BLOCK, pier, 1.844f, -.025f, .299f, .084f, .804f))
            add(LoomDisplayPart("clock-4-brace$s", NETHERITE_BLOCK, s * .866f, 1.855f, -.021f, .821f, .141f, .521f))
        }
        for (s in listOf(-1, 1)) {
            val x = s * .789f
            val y = if (s < 0) 1.103f else 1.312f
            add(LoomDisplayPart("clock-5-chain$s", GOLD_BLOCK, x, (1.825f + y) / 2, .109f, .031f, 1.825f - y, .031f))
            add(LoomDisplayPart("clock-5-weight$s", OXIDIZED_COPPER, x, y, .109f, .171f, .376f, .171f))
            for (end in listOf(-1, 1)) {
                add(LoomDisplayPart("clock-5-ferrule${s}_$end", GOLD_BLOCK, x, y + end * .168f, .109f, .212f, .082f, .212f))
            }
        }
        add(LoomDisplayPart("clock-5-rod", GOLD_BLOCK, 0f, 1.523f, .39f, .046f, .39f, .075f))
        for (i in 0..3) {
            add(LoomDisplayPart("clock-5-bob$i", GOLD_BLOCK, 0f, 1.344f, .409f + i * .004f,
                .142f, .343f, .092f, roll = i * EIGHTH_TURN))
        }
        add(LoomDisplayPart("clock-5-jewel", EMERALD_BLOCK, 0f, 1.344f, .466f, .146f, .146f, .053f, lit = true, roll = EIGHTH_TURN))
        // Six diameters offset in depth form each solid dodecagon without coincident faces.
        fun disc(key: String, material: Material, apothem: Float, z: Float, depth: Float) {
            for (i in 0..5) {
                add(LoomDisplayPart("clock-6-$key$i", material, 0f, AXLE, z + i * .0035f,
                    apothem * .5358984f, 2 * apothem, depth, roll = i * TURN / 12))
            }
        }
        disc("drum", NETHERITE_BLOCK, 1.058f, -.065f, .779f)
        disc("bezel", GOLD_BLOCK, 1.008f, .341f, .127f)
        disc("sky", SCULK, .947f, .41f, .104f)
        for (i in 0..11) {
            val a = i * TURN / 12
            val cardinal = i % 3 == 0
            add(LoomDisplayPart("clock-6-index$i", GOLD_BLOCK, .832f * sin(a), AXLE + .832f * cos(a),
                .492f, if (cardinal) .081f else .047f, if (cardinal) .174f else .113f, .069f, lit = true, roll = -a))
        }
        add(LoomDisplayPart("clock-6-wheel", OXIDIZED_CHISELED_COPPER, 0f, AXLE, -.443f, 1.17f, 1.17f, .048f, roll = EIGHTH_TURN))
        add(LoomDisplayPart("clock-6-plate", DARK_PRISMARINE, 0f, AXLE, -.4485f, 1.147f, 1.147f, .077f))
        add(LoomDisplayPart("clock-6-meridian", GOLD_BLOCK, 0f, AXLE, -.478f, .041f, 1.506f, .036f))
        add(LoomDisplayPart("clock-6-equator", GOLD_BLOCK, 0f, AXLE, -.477f, 1.506f, .041f, .031f))
        add(LoomDisplayPart("clock-6-winder", GOLD_BLOCK, 0f, AXLE, -.489f, .379f, .379f, .033f, roll = EIGHTH_TURN))
        add(LoomDisplayPart("clock-6-lock", EMERALD_BLOCK, 0f, AXLE, -.51f, .212f, .212f, .031f, roll = EIGHTH_TURN))

        // The sun and crescent sit on separate caps. The crown marks twelve.
        for (s in listOf(-1, 1)) {
            add(LoomDisplayPart("clock-7-pedestal$s", GOLD_BLOCK, s * 1.188f, 3.203f, .113f, .147f, .127f, .184f))
        }
        add(LoomDisplayPart("clock-7-rays", GOLD_BLOCK, -1.188f, 3.437f, .133f, .376f, .376f, .142f, roll = EIGHTH_TURN))
        add(LoomDisplayPart("clock-7-sun", GOLD_BLOCK, -1.188f, 3.437f, .137f, .376f, .376f, .167f))
        add(LoomDisplayPart("clock-7-sun-disc", ORANGE_CONCRETE, -1.188f, 3.437f, .219f, .213f, .213f, .047f, lit = true, roll = EIGHTH_TURN))
        add(LoomDisplayPart("clock-7-sun-core", YELLOW_CONCRETE, -1.188f, 3.437f, .247f, .139f, .139f, .04f, lit = true))
        for (i in -3..3) {
            val a = i * .548f - .166f
            val thickness = .122f - abs(i) * .029f
            add(LoomDisplayPart("clock-7-moon$i", SEA_LANTERN, 1.254f - .204f * cos(a), 3.44f + .204f * sin(a),
                .129f + .005f * i, thickness, .137f, .132f, lit = true, roll = -a))
        }
        add(LoomDisplayPart("clock-7-crown", GOLD_BLOCK, 0f, 3.748f, .194f, .307f, .307f, .27f, roll = EIGHTH_TURN))
        add(LoomDisplayPart("clock-7-crown-stone", DIAMOND_BLOCK, 0f, 3.748f, .338f, .191f, .191f, .055f, lit = true, roll = EIGHTH_TURN))
        fun star(key: String, x: Float, y: Float, scale: Float) {
            add(LoomDisplayPart("clock-7-star-$key", SEA_LANTERN, x, y, .478f, .022f * scale, .132f * scale, .041f, lit = true))
            add(LoomDisplayPart("clock-7-glint-$key", SEA_LANTERN, x, y, .483f, .096f * scale, .024f * scale, .044f, lit = true))
        }
        star("north", .197f, 3.172f, .84f)
        star("west", -.514f, 2.502f, .713f)
        star("south", .288f, 2.23f, 1f)
        add(LoomDisplayPart("clock-7-axle", GOLD_BLOCK, 0f, AXLE, .528f, .172f, .172f, .18f, roll = EIGHTH_TURN))
        add(LoomDisplayPart("clock-7-stone", EMERALD_BLOCK, 0f, AXLE, .616f, .111f, .111f, .043f, lit = true, roll = EIGHTH_TURN))
    }
}
