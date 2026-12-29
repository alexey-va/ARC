package ru.arc.weaving

import kotlin.math.PI

/** PAPER models in the shared customcrops pack. No plant, pollen or seed is registered on Spawn. */
internal enum class GardenModel(val cmd: Int) {
    BLUE_FLOWER(16248), BLUE_BERRY(16249),
    STRAWBERRY_SHOOT(16242), STRAWBERRY_FLOWER(16243), STRAWBERRY_FRUIT(16244),
    BRUSH(16256), SHEARS(16257), SEED(16245),
}

/** The tool tip points up and right at rest. Turn it down towards the flower at each contact. */
internal enum class GardenTool(val model: GardenModel, val x: Double, val height: Double, val roll: Float = 0f) {
    REST(GardenModel.BRUSH, 0.0, .48),
    TAKE(GardenModel.BRUSH, .74, .93, PI.toFloat()),
    CARRY(GardenModel.BRUSH, .0, 1.0, 2.36f),
    DAB(GardenModel.BRUSH, -.68, .75, 1.57f),
    READY(GardenModel.SHEARS, 0.0, .48),
    SNIP(GardenModel.SHEARS, -.68, .68, 1.57f),
    CUTTING(GardenModel.SEED, -.82, .56),
    SAMPLE(GardenModel.SEED, 0.0, .61),
}

/** A click advances one stop. Timed poses in between keep the next action locked until contact. */
internal enum class GardenBeat(
    val title: String, val tool: GardenTool, val targetX: Int? = null, val ticks: Int = 0,
    val blueberry: GardenModel = GardenModel.BLUE_BERRY,
    val strawberry: GardenModel = GardenModel.STRAWBERRY_FLOWER,
) {
    GROW("Вырастите клубнику", GardenTool.REST, targetX = -14,
        blueberry = GardenModel.BLUE_FLOWER, strawberry = GardenModel.STRAWBERRY_SHOOT),
    FLOWER("Клубника зацвела", GardenTool.REST, ticks = 8),
    COLLECT("Возьмите пыльцу\nс голубики", GardenTool.REST, targetX = -12),
    LOAD("Кисть собирает пыльцу", GardenTool.TAKE, ticks = 9),
    POLLINATE("Опылите клубнику", GardenTool.TAKE, targetX = -14),
    CARRY("Переносим пыльцу", GardenTool.CARRY, ticks = 5),
    TOUCH("Переносим пыльцу", GardenTool.DAB, ticks = 6),
    RIPEN("Клубника созрела", GardenTool.REST, ticks = 7, strawberry = GardenModel.STRAWBERRY_FRUIT),
    HARVEST("Срежьте семена", GardenTool.READY, targetX = -14, strawberry = GardenModel.STRAWBERRY_FRUIT),
    SNIP("Срезаем семена", GardenTool.SNIP, ticks = 8, strawberry = GardenModel.STRAWBERRY_FRUIT),
    REGROW("Семена клубники", GardenTool.CUTTING, ticks = 3, strawberry = GardenModel.STRAWBERRY_SHOOT),
    LIFT("Семена клубники", GardenTool.SAMPLE, ticks = 8, strawberry = GardenModel.STRAWBERRY_SHOOT),
    RESULT("Лазурная искра", GardenTool.SAMPLE, ticks = 50, strawberry = GardenModel.STRAWBERRY_SHOOT),
}

/** One independent, disposable demonstration per visitor. ArcGarden regrows a cut bush from stage two. */
internal class MuseumGardenCycle {
    var beat = GardenBeat.GROW
        private set
    private var since = 0

    fun click(x: Int, now: Int) = beat.targetX == x && advance(now)

    fun tick(now: Int) = beat.ticks > 0 && now - since >= beat.ticks && advance(now)

    private fun advance(now: Int): Boolean {
        beat = GardenBeat.entries[(beat.ordinal + 1) % GardenBeat.entries.size]
        since = now
        return true
    }
}
