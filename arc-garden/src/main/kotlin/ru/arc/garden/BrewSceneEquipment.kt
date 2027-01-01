package ru.arc.garden

import org.bukkit.Material
import org.joml.Quaternionf
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun BrewSceneBuilder.equipment() {
    when (station) {
        BrewStation.KETTLE -> kettle()
        BrewStation.VAT -> vat()
        BrewStation.STILL -> still()
        BrewStation.CASK -> cask()
        else -> error("Expected brewing equipment")
    }
}

internal fun BrewSceneBuilder.process() {
    if (recipe == null) return
    val phase = if (running) ((tick % 80) * PI / 40).toFloat() else 0f
    when (station) {
        BrewStation.KETTLE -> boil(phase)
        BrewStation.VAT -> ferment(phase)
        BrewStation.STILL -> collect(phase)
        BrewStation.CASK -> drawSample()
        else -> error("Expected brewing equipment")
    }
}

private fun BrewSceneBuilder.kettle() {
    block("bowl", Material.CAULDRON, 0f, 1.355f, -.035f, .774f, .55f, .756f)
    for (side in listOf(-1, 1)) {
        block("lug-$side", Material.COPPER_BLOCK, side * .386f, 1.545f, -.035f, .09f, .092f, .124f)
        block("bail-$side", Material.POLISHED_BLACKSTONE, side * .271f, 1.725f, -.035f,
            .044f, .464f, .05f, Quaternionf().rotateZ(side * .582f))
    }
    block("grip", Material.DARK_OAK_PLANKS, 0f, 1.91f, -.035f, .33f, .065f, .081f)
}

private fun BrewSceneBuilder.boil(phase: Float) {
    val level = 1.50f + .085f * fraction + .007f * sin(phase * 3)
    block("liquid", liquid(), 0f, level, -.035f, .576f, .028f, .564f, style = LIT)
    if (running) {
        val turn = phase + .6f * impulse
        block("ladle", Material.SPRUCE_PLANKS, .154f * cos(turn), 1.677f + .02f * impulse,
            .106f - .1f * sin(turn), .051f, .41f, .054f, Quaternionf().rotateY(turn).rotateZ(-.39f))
    }
}

/** The open timber tub keeps a visible lip even when the head has risen above it. */
private fun BrewSceneBuilder.vat() {
    block("vat", Material.COMPOSTER, 0f, 1.352f, -.05f, .791f, .544f, .755f)
    for (band in 0..1) {
        val y = 1.171f + band * .245f
        block("hoop-$band", Material.POLISHED_BLACKSTONE, 0f, y, -.05f, .807f, .047f, .77f)
        block("clasp-$band", Material.CUT_COPPER, -.209f, y, .338f, .073f, .071f, .032f)
    }
    for (side in listOf(-1, 1)) {
        block("grip-$side", Material.SPRUCE_PLANKS, side * .418f, 1.505f, -.05f, .102f, .083f, .27f)
    }
    if (!running && !ready) {
        block("mash", Material.HAY_BLOCK, 0f, 1.467f, -.05f, .587f, .073f, .558f)
    }
}

private fun BrewSceneBuilder.ferment(phase: Float) {
    val h = .078f + .094f * fraction + .007f * sin(phase * 2)
    val level = 1.438f + h
    block("brew", liquid(), 0f, 1.438f + h / 2, -.05f, .586f, h, .558f, style = LIT)
    block("head", Material.SMOOTH_SANDSTONE, -.063f, level + .018f, -.073f, .457f, .049f, .499f, style = LIT)
    // The head gathers on one side, leaving a crescent of the actual recipe colour visible.
    fun froth(i: Int, x: Float, z: Float, w: Float, d: Float, size: Float) {
        val wave = .5f + .5f * sin(phase * 3 + i * 1.75f)
        val height = size * (.58f + .42f * wave - .37f * impulse)
        block("froth-$i", Material.WHITE_CONCRETE_POWDER, x, level + .032f + height / 2, z,
            w, height, d, style = LIT)
    }
    froth(0, -.087f, -.082f, .39f, .341f, .081f)
    froth(1, -.153f, -.192f, .238f, .223f, .156f)
    froth(2, -.155f, .119f, .215f, .146f, .113f)
    froth(3, .128f, -.168f, .166f, .158f, .11f)
    froth(4, .105f, .125f, .092f, .098f, .069f)
}

private fun BrewSceneBuilder.still() {
    // A broad copper belly tapers into the swan neck. The receiver sits directly below the cooled coil.
    val x = -.164f
    fun tier(key: String, bottom: Float, top: Float, width: Float, material: Material = Material.COPPER_BLOCK) {
        block(key, material, x, (top + bottom) * .5f, -.048f, width, top - bottom, width)
    }
    tier("foot", 1.08f, 1.141f, .432f, Material.POLISHED_BLACKSTONE)
    tier("skirt", 1.141f, 1.214f, .463f, Material.CUT_COPPER)
    tier("belly", 1.214f, 1.426f, .551f)
    tier("dome", 1.426f, 1.519f, .475f)
    tier("shoulder", 1.519f, 1.591f, .362f)
    tier("crown", 1.591f, 1.669f, .235f)
    tier("neck", 1.669f, 1.876f, .116f)
    tier("collar", 1.765f, 1.813f, .166f, Material.CUT_COPPER)
    block("arm", Material.COPPER_BLOCK, .061f, 1.845f, -.048f, .527f, .069f, .079f,
        Quaternionf().rotateZ(-.198f))
    block("condenser", Material.WEATHERED_COPPER, .282f, 1.58f, -.048f, .132f, .463f, .139f)
    for (turn in -1..1) {
        block("coil-$turn", Material.COPPER_BLOCK, .282f, 1.592f + turn * .114f, -.048f,
            .272f, .048f, .267f, Quaternionf().rotateZ(-.208f))
    }
    block("receiver", Material.GLASS, .282f, 1.208f, -.048f, .259f, .256f, .257f)
    block("valve", Material.POLISHED_BLACKSTONE, x, 1.335f, .248f, .164f, .164f, .064f)
    if (recipe == null) valve(0f)
}

private fun BrewSceneBuilder.valve(angle: Float) {
    block("lever", Material.GOLD_BLOCK, -.164f, 1.335f, .303f, .193f, .046f, .049f,
        Quaternionf().rotateZ(angle), if (running) LIT else FIXED)
}

private fun BrewSceneBuilder.collect(phase: Float) {
    val height = .029f + fraction * .191f
    block("distillate", liquid(), .282f, 1.093f + height / 2, -.048f, .226f, height, .226f, style = LIT)
    valve(.37f * sin(phase) + 1.13f * impulse)
}

private fun BrewSceneBuilder.cask() {
    for (side in listOf(-1, 1)) {
        block("cradle-$side", Material.DARK_OAK_PLANKS, side * .238f, 1.179f, -.079f, .15f, .198f, .712f)
    }
    // Four intersecting planks at 45° form a regular octagon. Offset their end faces to avoid z-fighting.
    for (i in 0..3) {
        val turn = Quaternionf().rotateZ((PI * i / 4).toFloat())
        block("stave-$i", Material.SPRUCE_PLANKS, 0f, 1.53f, -.079f, .801f, .332f,
            .687f + (if (i == 0) 4 else i) * .002f, turn)
        for (side in listOf(-1, 1)) {
            block("band-$side-$i", Material.POLISHED_BLACKSTONE, 0f, 1.53f, -.079f + side * .25f,
                .843f, .349f, .077f + i * .001f, turn)
        }
    }
    for (i in 0..2) {
        block("oak-$i", Material.STRIPPED_OAK_WOOD, 0f, 1.53f, .279f, .706f - .141f * i,
            .312f + .16f * i, .029f - i * .002f)
    }
    block("tap", Material.COPPER_BLOCK, 0f, 1.43f, .339f, .081f, .082f, .198f)
    block("spout", Material.CUT_COPPER, 0f, 1.376f, .402f, .056f, .092f, .057f)
    // A clear tankard keeps the rising sample visible with any installed item model set.
    block("measure", Material.GLASS, 0f, 1.187f, .402f, .177f, .214f, .173f)
    block("mug-base", Material.CUT_COPPER, 0f, 1.096f, .402f, .189f, .032f, .183f)
    for (side in listOf(-1, 1)) {
        block("ear-$side", Material.GOLD_BLOCK, -.118f, 1.195f + side * .054f, .402f, .072f, .026f, .037f)
    }
    block("handle", Material.GOLD_BLOCK, -.154f, 1.195f, .402f, .026f, .134f, .037f)
    if (recipe == null) bung()
}

private fun BrewSceneBuilder.bung() {
    block("bung", Material.DARK_OAK_PLANKS, 0f, 1.546f, .324f - .035f * impulse, .055f, .149f, .06f)
}

private fun BrewSceneBuilder.drawSample() {
    bung()
    val height = .015f + .143f * fraction
    block("sample", liquid(), 0f, 1.122f + height / 2, .402f, .125f, height, .125f, style = LIT)
}

private fun BrewSceneBuilder.liquid() = checkNotNull(colorMaterial)
