package ru.arc.garden

import org.bukkit.Color
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.PotionMeta

/** One continuous stone worktop. The real container stays inside the opaque case, including on an island. */
internal fun BrewSceneBuilder.cabinet() {
    val left = linked(BlockFace.WEST)
    val right = linked(BlockFace.EAST)
    val front = linked(BlockFace.SOUTH)
    val back = linked(BlockFace.NORTH)
    // At a joint both pieces end exactly on the grid plane. Only exposed ends get an overhang.
    fun course(id: String, material: Material, low: Float, high: Float, overhang: Float) {
        val x0 = if (left) -.5f else -.5f - overhang
        val x1 = if (right) .5f else .5f + overhang
        val z0 = if (back) -.5f else -.5f - overhang
        val z1 = if (front) .5f else .5f + overhang
        block("cab-$id", material, (x0 + x1) / 2, (low + high) / 2, (z0 + z1) / 2,
            x1 - x0, high - low, z1 - z0)
    }
    val case = when (station) {
        BrewStation.KETTLE -> Material.BRICKS
        BrewStation.HOB -> Material.SMOOTH_SANDSTONE
        BrewStation.STILL, BrewStation.GRILL -> Material.POLISHED_BLACKSTONE_BRICKS
        else -> Material.SPRUCE_PLANKS
    }
    course("toe", Material.POLISHED_BLACKSTONE, -.004f, .103f, .014f)
    course("case", case, .103f, .885f, .008f)
    course("rail", Material.DARK_OAK_PLANKS, .885f, .955f, .022f)
    course("stone", Material.SMOOTH_SANDSTONE, .955f, 1.08f, .036f)
    // An inside corner has a closed return. Do not put hardware or a lit fire through another cabinet.
    if (front) return
    when (station) {
        BrewStation.KETTLE -> hearth()
        BrewStation.VAT -> cupboard()
        BrewStation.STILL -> burner()
        BrewStation.CASK -> bottleRack()
        BrewStation.HOB -> oven()
        BrewStation.GRILL -> grillVent()
        BrewStation.PREP -> drawers()
        BrewStation.COUNTER -> crockery()
    }
}

/** Front-to-back ranges keep recessed panels and hardware clear of the concealed block face. */
private fun BrewSceneBuilder.panel(
    id: String, material: Material, x: Float, y: Float, width: Float, height: Float,
    inner: Float = .504f, outer: Float = .551f,
) = block("cab-$id", material, x, y, (inner + outer) / 2, width, height, outer - inner)

private fun BrewSceneBuilder.hearth() {
    panel("arch", Material.POLISHED_BLACKSTONE, 0f, .505f, .76f, .557f)
    panel("firebox", Material.BLACK_CONCRETE, 0f, .5f, .647f, .467f, .539f, .558f)
    block("cab-hearth", Material.CAMPFIRE, 0f, .465f, .579f, .58f, .376f, .076f,
        style = if (running) HOT else LIT)
    panel("sill", Material.POLISHED_BLACKSTONE, 0f, .207f, .79f, .089f, .505f, .614f)
    panel("lintel", Material.COPPER_BLOCK, 0f, .792f, .807f, .056f, .504f, .578f)
}

private fun BrewSceneBuilder.cupboard() {
    for (side in listOf(-1, 1)) {
        panel("door-$side", Material.WARPED_PLANKS, side * .221f, .492f, .426f, .674f)
        panel("inset-$side", Material.STRIPPED_WARPED_STEM, side * .221f, .492f, .315f, .56f, .548f, .57f)
        panel("knob-$side", Material.GOLD_BLOCK, side * .103f, .548f, .05f, .135f, .564f, .607f)
    }
}

private fun BrewSceneBuilder.burner() {
    panel("surround", Material.CUT_COPPER, 0f, .5f, .752f, .613f)
    panel("stove", Material.POLISHED_BLACKSTONE, 0f, .5f, .619f, .503f, .54f, .566f)
    block("cab-embers", if (running) Material.ORANGE_CONCRETE else Material.NETHER_BRICKS,
        0f, .499f, .565f, .492f, .393f, .012f, style = if (running) HOT else FIXED)
    panel("grate", Material.COPPER_GRATE, 0f, .5f, .516f, .419f, .574f, .6f)
    panel("latch", Material.GOLD_BLOCK, .32f, .5f, .049f, .145f, .548f, .604f)
}

private fun BrewSceneBuilder.bottleRack() {
    panel("oak", Material.DARK_OAK_PLANKS, 0f, .497f, .89f, .691f, .504f, .53f)
    panel("niche", Material.BROWN_TERRACOTTA, 0f, .62f, .789f, .352f, .526f, .539f)
    panel("ledge", Material.SPRUCE_PLANKS, 0f, .438f, .869f, .06f, .52f, .615f)
    panel("drawer", Material.STRIPPED_OAK_LOG, 0f, .284f, .789f, .195f, .525f, .563f)
    panel("pull", Material.GOLD_BLOCK, 0f, .284f, .207f, .042f, .558f, .604f)
    for ((slot, rgb) in listOf(0xB62D55, 0xE08E21, 0x567D46).withIndex()) {
        val bottle = ItemStack(Material.POTION)
        bottle.editMeta(PotionMeta::class.java) { it.color = Color.fromRGB(rgb) }
        item("cab-vintage-$slot", bottle, (slot - 1) * .241f, .625f, .58f, .305f, .337f, .24f)
    }
}

private fun BrewSceneBuilder.oven() {
    panel("cast", Material.POLISHED_BLACKSTONE, 0f, .398f, .815f, .43f)
    panel("oven", Material.BLACK_CONCRETE, 0f, .4f, .696f, .245f, .545f, .568f)
    panel("handle", Material.COPPER_BLOCK, 0f, .606f, .786f, .058f, .54f, .613f)
    for (knob in 0..3) panel("dial-$knob", Material.POLISHED_BLACKSTONE,
        (knob - 1.5f) * .18f, .734f, .083f, .083f)
}

private fun BrewSceneBuilder.grillVent() {
    panel("ashpit", Material.POLISHED_BLACKSTONE, 0f, .503f, .851f, .593f)
    panel("shadow", Material.BLACK_CONCRETE, 0f, .466f, .713f, .377f, .546f, .565f)
    for (slit in -1..1) block("cab-vent-$slit", if (running) Material.ORANGE_CONCRETE else Material.NETHER_BRICKS,
        0f, .468f + slit * .093f, .568f, .611f, .042f, .022f, style = if (running) HOT else FIXED)
    panel("bar", Material.IRON_BLOCK, 0f, .717f, .615f, .046f, .54f, .613f)
}

private fun BrewSceneBuilder.drawers() {
    for (row in -1..1) {
        val y = .494f + .233f * row
        panel("drawer-$row", Material.STRIPPED_OAK_LOG, 0f, y, .866f, .207f)
        panel("pull-$row", Material.GOLD_BLOCK, 0f, y, .207f, .043f, .545f, .602f)
    }
}

private fun BrewSceneBuilder.crockery() {
    panel("dresser", Material.DARK_OAK_PLANKS, 0f, .497f, .89f, .689f, .5f, .533f)
    panel("cupboard", Material.WARPED_PLANKS, 0f, .326f, .808f, .281f, .531f, .565f)
    panel("handle", Material.GOLD_BLOCK, 0f, .336f, .207f, .043f, .56f, .603f)
    panel("shelf", Material.SPRUCE_PLANKS, 0f, .506f, .857f, .061f, .53f, .617f)
    for (plate in 0..2) panel("plate-$plate", Material.SMOOTH_QUARTZ,
        -.157f, .563f + .055f * plate, .31f, .043f, .528f, .604f)
    panel("mug", Material.OXIDIZED_COPPER, .198f, .624f, .15f, .172f, .521f, .611f)
    panel("ear", Material.WEATHERED_COPPER, .291f, .631f, .049f, .082f, .545f, .586f)
}
