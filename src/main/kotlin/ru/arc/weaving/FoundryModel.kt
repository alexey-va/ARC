package ru.arc.weaving

import org.bukkit.Material.*
import org.bukkit.inventory.ItemStack
import kotlin.math.cos

internal enum class FoundryStage { IDLE, SMELT, TRANSFER, ALLOY, FEED, GRIND, DONE }

/** Pylon owns all three machines. Local +X is north along the line, +Z faces the east aisle. */
internal class FoundryModel {
    // Public vanilla appearances from PylonItems. Bronze and copper share the same ingot sprite.
    private val ore = ItemStack(RAW_COPPER)
    private val ingot = ItemStack(COPPER_INGOT)
    private val tin = ItemStack(IRON_INGOT)
    private val dust = ItemStack(GLOWSTONE_DUST)

    /** Progress comes from the current operation. Each of the two copper smelts has its own clock. */
    fun frame(stage: FoundryStage, progress: Double = 0.0, ingots: Int = 0): ExhibitFrame = ExhibitFrame().apply {
        val p = progress.coerceIn(0.0, 1.0)
        val count = ingots.coerceIn(0, 2)
        val status = when (stage) {
            FoundryStage.IDLE -> "Нажмите на печь"
            FoundryStage.SMELT -> "Плавка меди · ${(count + 1).coerceAtMost(2)} из 2"
            FoundryStage.TRANSFER -> "Медь и олово"
            FoundryStage.ALLOY -> "Выплавка бронзы"
            FoundryStage.FEED -> "Два слитка бронзы"
            FoundryStage.GRIND -> "Помол одного слитка"
            FoundryStage.DONE -> "Нажмите для повтора"
        }
        // Mount the sign on the rear supports, clear of the alloy furnace's chamber and chimney.
        for (x in listOf(-1, 1)) {
            box("post$x", POLISHED_DEEPSLATE, x, 1.81, -.78, .13, 1.62, .14)
            box("tray$x", POLISHED_DEEPSLATE, 2 * x, .95, .65, .98, .10, .31)
            box("lip$x", CUT_COPPER, 2 * x, 1.015, .79, .98, .05, .04)
            conveyor(x)
        }
        box("sign", CYAN_TERRACOTTA, 0, 2.90, -.78, 3.04, .69, .16)
        box("cap", CUT_COPPER, 0, 3.27, -.78, 3.10, .06, .20)
        text("title", "Завод · Pylon", 0, 2.96, -.68, .94, 0xFFE197)
        text("status", status, 0, 2.66, -.68, .79, 0xFFFFFF)
        text("input", "Медь", -2, .45, .515, .64, 0xFFE6AA)
        text("output", "Бронза", 2, .45, .515, .64, 0xFFE6AA)
        box("plate", CYAN_TERRACOTTA, 0, .54, .53, 2.54, .41, .07)
        text("guide", "/arc help завод", 0, .45, .58, .80, 0x9DECE1)
        if (p > 0 && (stage == FoundryStage.SMELT || stage == FoundryStage.ALLOY || stage == FoundryStage.GRIND)) {
            box("progress", SHROOMLIGHT, (p - 1) * 1.23, 2.60, -.69, 2.46 * p, .05, .024, lit = true, ticks = 10)
        }
        ingredients(stage, p, count)
        products(stage, p)
    }

    private fun ExhibitFrame.conveyor(x: Int) {
        // Leave the brick cheeks of the diesel machines exposed. Both belts end at the adjacent casings.
        val center = x * .975
        box("base$x", WAXED_CUT_COPPER, center, 1.105, .06, .66, .21, .53)
        box("belt$x", POLISHED_BLACKSTONE, center, 1.275, .07, .95, .13, .59)
        for (side in listOf(-1, 1)) {
            box("roller$x.$side", IRON_BLOCK, center + .36 * side, 1.26, .38, .11, .11, .046)
        }
    }

    private fun ExhibitFrame.ingredients(stage: FoundryStage, p: Double, count: Int) {
        val idle = stage == FoundryStage.IDLE
        val smelting = stage == FoundryStage.SMELT
        val moving = stage == FoundryStage.TRANSFER
        // Tin waits on the raised feeder until the second copper ingot enters the alloy furnace.
        box("feeder", CUT_COPPER, -.87, 1.84, -.49, .63, .09, .53)
        if (!idle && !smelting && !moving) return
        val load = if (moving) ((p - .38) / .62).coerceAtLeast(0.0) else 0.0
        item("tin", tin, -.87 + .87 * load, 2.05 - .06 * load, -.39 + .39 * load,
            .44, lit = true, ticks = 2)

        for (i in 0..1) {
            if (moving || smelting && i < count) {
                val slide = if (moving) ((p - .25 * i) / .75).coerceIn(0.0, 1.0) else 0.0
                val start = if (smelting && i == 0) -1.20 + .39 * (p * 4).coerceAtMost(1.0) else -.81 - .39 * i
                item("copper$i", ingot, start + (-.30 - start) * slide, 1.475, .18, .36,
                    lit = true, ticks = if (moving) 2 else 10)
            } else {
                val rise = if (smelting && i == count) (p * 5).coerceAtMost(1.0) else 0.0
                if (rise < 1) {
                    item("raw$i", ore, -2 + (2 * i - 1) * .22 * (1 - rise), 1.175 + .33 * rise,
                        .65 - .20 * rise * rise, .40, lit = true, ticks = 10)
                }
            }
        }
    }

    private fun ExhibitFrame.products(stage: FoundryStage, p: Double) {
        val display = stage == FoundryStage.DONE
        val feeding = stage == FoundryStage.FEED
        if (!feeding && stage != FoundryStage.GRIND && !display) return

        // Divert one finished ingot to the tray before its neighbour reaches the moving stone.
        val slide = if (feeding) (p * 1.25).coerceAtMost(1.0) else 1.0
        val turn = ((slide - .29) / .4).coerceIn(0.0, 1.0)
        val drop = ((slide - .70) / .30).coerceIn(0.0, 1.0)
        item("bronze", ingot, .29 + 1.48 * slide, 1.49 - .34 * drop, .18 + .47 * turn,
            .40, lit = true, ticks = 2)
        if (display) {
            item("dust", dust, 2.23, 1.195, .65, .52, lit = true)
        } else {
            val feed = if (feeding) ((p - .23) / .77).coerceAtLeast(0.0) else 1.0
            val grind = if (feeding) 0.0 else p
            val lift = ((feed - .15) / .41).coerceIn(0.0, 1.0)
            val tilt = grind * 1.32
            val size = .40 * (1 - .8 * grind)
            item("mill-stock", ingot, .28 + 1.72 * feed, 1.34 + .76 * lift + size * .375 * cos(tilt),
                .17, size, tilt = tilt, lit = true, ticks = if (feeding) 2 else 10)
        }
    }
}
