package ru.arc.cosmetics

import dev.lone.itemsadder.api.CustomStack
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackPosition
import ru.arc.board.ItemIcon

/** Collection copy is public. Neither a preview nor a saved composition grants a provider permission. */
internal object WardrobeCollection {
    val starterAccessories = setOf("red_parrot", "star_kite", "snow_fox_sleeping", "cowboy_hat", "witch_hat", "squirrel_tail")

    private data class Effect(val name: String, val material: String, val caption: String)
    private val cards = linkedMapOf(
        "arc_angler" to Effect("Всплеск", "FISHING_ROD", "Брызги летят вслед за поплавком."),
        "arc_wayfarer" to Effect("Сквозь Край", "ENDER_PEARL", "При телепортации на обоих концах пути вспыхивает портал."),
        "arc_frost" to Effect("Первый снег", "SNOWBALL", "Снежинки на каждом шаге."),
        "arc_meadow" to Effect("Светлячки", "GLOW_BERRIES", "Крошечные огоньки кружат рядом."),
        "arc_ember" to Effect("Тлеющие угли", "BLAZE_POWDER", "От шагов разлетаются искры."),
        "arc_petals" to Effect("Цветение", "CHERRY_SAPLING", "Вокруг кружатся розовые лепестки."),
        "arc_raincloud" to Effect("Дождевая тучка", "WATER_BUCKET", "Над головой собирается тучка и начинается дождь."),
        "arc_rainbow" to Effect("Радужный след", "MAGMA_CREAM", "Радужные огоньки кружатся вокруг вас и у ног."),
        "arc_angel" to Effect("Крылья света", "FEATHER", "Белые крылья и золотой нимб. Полёт не даётся."),
    )
    val effects = cards.mapValues { it.value.name }

    fun effectIcon(id: String): String = cards[id]?.material ?: "FIREWORK_STAR"

    fun hint(id: String): String = when (id) {
        "arc_dreadknight_wings" -> "Выберите крылья по печати Рыцаря Ужаса. Держите их в основном инвентаре."
        "arc_decease_wings" -> "Выберите крылья по печати Разложения. Держите их в основном инвентаре."
        "arc_galaxy_wings" -> "Положите Галактические крылья в основной инвентарь."
        "arc_raincloud", "arc_rainbow", "arc_angel" ->
            "Используйте сертификат из «Сокровищницы коллекций» или «Недельной реликвии». Подойдёт и доступ к эффекту по рангу."
        in starterAccessories -> "Стартовое украшение. Если оно недоступно, откройте гардероб заново."
        in effects -> "Стартовый эффект. Если он не появился, откройте гардероб заново."
        else -> "Способ получения пока не объявлен."
    }

    fun description(id: String): String = cards[id]?.caption ?: when (id) {
        "leather_backpack", "backpack" -> "Старое украшение можно только снять. Ваш рюкзак с вещами останется на месте."
        "arc_dreadknight_wings", "arc_decease_wings", "arc_galaxy_wings" ->
            "Возьмите крылья в руку и нажмите F. Если убрать предмет из инвентаря, крылья снимутся."
        "wings_enderdragon" -> "За спиной расправляются крылья дракона Края."
        "snow_fox_sleeping" -> "Свернувшийся клубком песец дремлет на голове."
        "red_parrot" -> "Красный попугай сидит на плече."
        "squirrel_tail" -> "Пушистый хвост за спиной."
        "bee_nest" -> "Маленькое пчелиное гнездо за спиной."
        "star_kite" -> "За вами летит воздушный змей в форме звезды."
        "locomotive" -> "Крошечный паровоз следует по воздуху."
        else -> if (id.startsWith("balloon_")) "Этот блок летит за вами на верёвочке." else ""
    }

    /** Preview copies are never inserted into a player's inventory. */
    fun icon(id: String?): ItemStack? {
        if (id.isNullOrBlank()) return null
        return runCatching {
            val model = id.substringAfter(':', "").toIntOrNull()
            if (':' in id && model == null && !id.startsWith("minecraft:")) {
                CustomStack.getInstance(id)?.itemStack?.clone()
            } else {
                val name = if (model == null) id else id.substringBefore(':')
                val material = Material.matchMaterial(name)?.takeIf { it.isItem && !it.isAir } ?: return null
                ItemIcon.of(material, model ?: 0).stack()
            }
        }.getOrNull()
    }

    /** Build the wearable variant for this player. Accessories are optional and never granted here. */
    fun themes(cosmetics: CosmeticsSnapshot, worn: Boolean): List<WardrobeLook> {
        val owned = cosmetics.entries.filter { it.owned }.mapTo(hashSetOf()) { it.entry.id }
        fun theme(name: String, effect: String, design: BackpackDesign, position: BackpackPosition, vararg extras: String) =
            WardrobeLook(name, extras.filterTo(linkedSetOf()) { it in owned }, effect,
                design.takeIf { worn }, position.takeIf { worn }, theme = true)
        return listOf(
            theme("Морской волк", "arc_angler", BackpackDesign.AQUARIUM, BackpackPosition.BACK, "red_parrot"),
            theme("Путешественник Края", "arc_wayfarer", BackpackDesign.PORTAL, BackpackPosition.TRAIL, "arc_galaxy_wings", "star_kite"),
            theme("Полярник", "arc_frost", BackpackDesign.HIKER, BackpackPosition.BACK, "snow_fox_sleeping"),
            theme("Пасечник", "arc_meadow", BackpackDesign.HIVE, BackpackPosition.BACK, "cowboy_hat"),
            theme("Ночь тыкв", "arc_ember", BackpackDesign.PUMPKIN, BackpackPosition.TRAIL, "witch_hat"),
            theme("Кот и сакура", "arc_petals", BackpackDesign.CARRIER, BackpackPosition.BACK, "squirrel_tail"),
        )
    }
}
