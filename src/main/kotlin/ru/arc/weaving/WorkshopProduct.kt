package ru.arc.weaving

import org.bukkit.DyeColor
import org.bukkit.Material

/** Names refer to the same vanilla items used for counting and withdrawal. */
internal enum class WorkshopSupply(val material: Material, val label: String) {
    THREAD(Material.STRING, "Нить"),
    RED(Material.RED_DYE, "Красный краситель"),
    YELLOW(Material.YELLOW_DYE, "Жёлтый краситель"),
    GREEN(Material.GREEN_DYE, "Зелёный краситель"),
    CYAN(Material.CYAN_DYE, "Бирюзовый краситель"),
    BLUE(Material.BLUE_DYE, "Синий краситель"),
    GRAY(Material.GRAY_DYE, "Серый краситель"),
    BLACK(Material.BLACK_DYE, "Чёрный краситель"),
    SHARD(Material.AMETHYST_SHARD, "Осколок аметиста"),
    OAK(Material.OAK_PLANKS, "Дубовые доски"),
    STICK(Material.STICK, "Палка"),
    IRON(Material.IRON_INGOT, "Железный слиток"),
    COPPER(Material.COPPER_INGOT, "Медный слиток"),
}

/** Pin the advertised item and two inputs together. Costs and yield come from the live recipe book. */
internal enum class WorkshopProduct(
    path: String, val label: String, val tint: Int, val second: WorkshopSupply, val color: DyeColor?,
    val first: WorkshopSupply = WorkshopSupply.THREAD, val machine: String = LOOM_ID,
) {
    RED("redfabric", "Красная ткань", 0xff807b, WorkshopSupply.RED, DyeColor.RED),
    YELLOW("yellowfabric", "Жёлтая ткань", 0xffd669, WorkshopSupply.YELLOW, DyeColor.YELLOW),
    GREEN("greenfabric", "Зелёная ткань", 0xafe378, WorkshopSupply.GREEN, DyeColor.GREEN),
    CYAN("cyansummerfabric", "Бирюзовая ткань", 0x60e4da, WorkshopSupply.CYAN, DyeColor.CYAN),
    BLUE("bluefabric", "Синяя ткань", 0x8db8ff, WorkshopSupply.BLUE, DyeColor.BLUE),
    GRAY("acaciagray", "Серая ткань", 0xc3cdd5, WorkshopSupply.GRAY, DyeColor.GRAY),
    BLACK("blackfabric", "Чёрная ткань", 0xb0a9c5, WorkshopSupply.BLACK, DyeColor.BLACK),
    AMETHYST("amethystfabric", "Аметистовая ткань", 0xd7a5ff, WorkshopSupply.SHARD, DyeColor.PURPLE),
    PANEL("furniture_panel", "Мебельный щит", 0xf2bd80, WorkshopSupply.STICK, null,
        WorkshopSupply.OAK, LoomType.CARPENTER.id),
    HINGE("furniture_hinge", "Мебельная петля", 0xf4b999, WorkshopSupply.COPPER, null,
        WorkshopSupply.IRON, LoomType.PRESS.id);

    val id = "furnituresplus:$path"
    val inputs = listOf(first, second)
    val slots = inputs.map { it.material.name }
}
