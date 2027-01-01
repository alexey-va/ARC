package ru.arc.itemcatalog

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import ru.arc.ui.ControlIcons
import ru.arc.weaving.Cabinet
import ru.arc.weaving.FurnitureSkill

/** Menu cards describe the model. The issued kit keeps Cabinet.description and its world controls. */
internal object FurnitureCardLore {
    val gap = Component.empty().decoration(TextDecoration.ITALIC, false)

    fun line(text: String, rgb: Int = 0xE2E7EE) =
        Component.text(text, TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false)

    fun summary(id: String, creative: Boolean, locked: Boolean = false): List<Component> = buildList {
        add(gap)
        Cabinet.byId(id)?.let { add(line(it.purpose())) }
        val level = FurnitureSkill.requiredLevel(id)
        val label = if (creative) "В выживании" else "Мебельное дело"
        val requirement = if (locked) line("нужен ур. $level", 0xFFA397) else line("с ур. $level", 0xF4CB83)
        add(line(label, 0xB8B8B8).append(line(" · ", 0x8C8C8C)).append(requirement))
    }

    fun keyHint(key: String, label: String) = ControlIcons.render(line(key, 0x92BED8))
        .append(line(" — ", 0xB8B8B8)).append(line(label))

    fun catalog(cabinet: Cabinet, creative: Boolean, click: CatalogItemClick): List<Component> = buildList {
        addAll(summary(cabinet.id, creative))
        add(gap)
        add(when (click) {
            CatalogItemClick.Give -> keyHint("ЛКМ", "получить предмет")
            CatalogItemClick.Recipe -> keyHint("ЛКМ", "открыть чертёж")
            is CatalogItemClick.Action -> keyHint("ЛКМ", click.value.hint)
            CatalogItemClick.Unavailable -> line("Нет рецепта или действия", 0xB8B8B8)
        })
    }

    private fun Cabinet.purpose() = when (this) {
        Cabinet.TEA -> "Хранилище с чайным сервизом."
        Cabinet.HERBALIST -> "Полки для трав и флаконов."
        Cabinet.GRAMOPHONE -> "Играет пластинку из ящика."
        Cabinet.ARCHIVE -> "Архив с зелёным терминалом."
        Cabinet.RELIQUARY -> "Аметист под золотой аркой."
        Cabinet.THRONE -> "Скелет уступит тебе трон."
        Cabinet.LIBRARY -> "Для чтения книг с полки."
        Cabinet.CLOCK -> "Показывают время мира."
        Cabinet.ORGAN -> "Играет мелодию для гостей."
        Cabinet.DIORAMA -> "Макет с подъёмной крышей."
        Cabinet.RAILWAY -> "Поезд на сборных рельсах."
        Cabinet.OCEANARIUM -> "Рыбок за стеклом можно кормить."
        Cabinet.PLANETARIUM -> "Небо со своими созвездиями."
        Cabinet.TEMPEST -> "Кораблик качается на волнах."
        Cabinet.CONSERVATORY -> "Цветы раскрываются на рассвете."
        Cabinet.FOSSIL -> "Скелет собирается по частям."
        Cabinet.SKYWHALE -> "Фонари под плавниками кита."
        Cabinet.WARDROBE -> "Меняет весь комплект брони."
        Cabinet.SHULKER_RACK -> "Видно, какие шалкеры полны."
        Cabinet.SECRET_PASSAGE -> "Три книги открывают проход."
        Cabinet.SIDEBOARD -> "Гости могут брать угощение."
        Cabinet.POST_OWL -> "Принимает письма для хозяина."
        Cabinet.DUMBWAITER -> "В паре возит вещи между этажами."
        Cabinet.FISHING_PRIZE -> "Показывает улов и длину рыбы."
        Cabinet.FITTING_MIRROR -> "Примерка брони со стойки."
        Cabinet.BILLIARDS -> "Партия в бильярд на двоих."
        Cabinet.BEETLE_RACE -> "Гонка на двоих по кругу."
        Cabinet.PUPPET_STAGE -> "Сцена с записью спектаклей."
        Cabinet.BANQUET -> "Поворотный поднос с угощением."
        Cabinet.PHOTO_BOOTH -> "Печатает групповые снимки."
        Cabinet.DUET -> "Записывает игру в четыре руки."
        Cabinet.LABYRINTH -> "Шар катится по наклонному полю."
        Cabinet.BUILD_GAME -> "Один строит, другие угадывают."
        Cabinet.SUN_WINDOW -> "В полдень на полу видны крылья."
        Cabinet.STASIS -> "Поднимает трофей над ложем."
        Cabinet.STAR_COUNCIL -> "Карта для прокладки маршрутов."
        Cabinet.CHRONICLER -> "Свиток с посланием хозяина."
        Cabinet.BELFRY -> "Встречает гостей перезвоном."
        Cabinet.ORBITAL_DOCK -> "Корабль взлетает и возвращается."
        Cabinet.OATHS -> "Хранит клятвы с печатями."
        Cabinet.SENTINELS -> "Встречают хозяина у входа."
        Cabinet.POTTERY -> "Для лепки глиняных ваз."
        Cabinet.GLASSWORKS -> "Для выдувания фонарей."
        Cabinet.LATHE -> "Для столиков на точёных ножках."
        Cabinet.MARQUETRY -> "Узоры из дерева на столешнице."
        Cabinet.TAPESTRY -> "Здесь ткут гобелены с гербом."
        Cabinet.UPHOLSTERY -> "Кресла с обивкой на твой вкус."
        Cabinet.AUTOMATA -> "Для сборки заводных танцоров."
        Cabinet.DRAFTING -> "Для создания мебели по эскизу."
        Cabinet.SPEAR_GUARD -> "Рыцарь с копьём и алым щитом."
        Cabinet.FOREST_ARCHER -> "Лучник в зелёном капюшоне."
        Cabinet.NIGHT_WATCH -> "Дозорный с горящим фонарём."
        Cabinet.COPPER_WARDEN -> "Автоматон с бирюзовой оптикой."
        Cabinet.DESERT_GUARD -> "Часовой с изогнутой саблей."
    }
}
