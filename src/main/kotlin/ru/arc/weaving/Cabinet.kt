package ru.arc.weaving

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.itemcatalog.FurnitureRecipe

/** A kit carries only its design. The person placing it owns the new, empty barrel. */
internal enum class Cabinet(
    val id: String, val title: String, val level: Int, private val icon: Material,
    private val accent: Int, vararg ingredients: String,
) {
    TEA("arc:tea_cabinet", "Чайный комод", 2, Material.FLOWER_POT, 0xFFCB83,
        PANEL, PANEL, HINGE, "BARREL", "COPPER_INGOT", "COPPER_INGOT", "FLOWER_POT", "furnituresplus:redfabric"),
    HERBALIST("arc:herbalist_cabinet", "Шкаф травника", 5, Material.BREWING_STAND, 0xA7E4B3,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "BREWING_STAND", "GLASS_BOTTLE", "GLASS_BOTTLE"),
    GRAMOPHONE("arc:gramophone_cabinet", "Тумба с патефоном", 8, Material.JUKEBOX, 0xFFBA89,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "JUKEBOX", "GOLD_INGOT", "GOLD_INGOT"),
    ARCHIVE("arc:archive_cabinet", "Архивариум", 6, Material.LECTERN, 0x7FE7C1,
        PANEL, PANEL, HINGE, HINGE, "BARREL", "REDSTONE_LAMP", "COMPARATOR", "BOOK", "COPPER_INGOT"),
    RELIQUARY("arc:reliquary_cabinet", "Шкаф-реликварий", 9, Material.AMETHYST_CLUSTER, 0xD6B0FF,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "furnituresplus:amethystfabric", "GOLD_BLOCK", "END_ROD"),
    THRONE("arc:throne_cabinet", "Трон регента", 10, Material.RED_BANNER, 0xF5C568,
        PANEL, PANEL, PANEL, HINGE, "BARREL", "furnituresplus:redfabric", "furnituresplus:redfabric",
        "GOLD_BLOCK", "NETHERITE_INGOT"),
    LIBRARY("arc:library_cabinet", "Книжный шкаф с витражом", 7, Material.BOOKSHELF, 0xF5CE8B,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "BOOKSHELF", "BOOKSHELF", "LIGHT_BLUE_STAINED_GLASS"),
    CLOCK("arc:clock_cabinet", "Астрономические часы", 8, Material.CLOCK, 0x93E9F1,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "CLOCK", "LAPIS_BLOCK", "GOLD_BLOCK"),
    ORGAN("arc:organ_cabinet", "Концертный орган", 9, Material.NOTE_BLOCK, 0xFFC17A,
        PANEL, PANEL, PANEL, HINGE, HINGE, "BARREL", "NOTE_BLOCK", "COPPER_BLOCK", "GOLD_BLOCK");

    val height get() = when (this) {
        THRONE, LIBRARY, CLOCK, ORGAN -> 4
        RELIQUARY -> 3
        else -> 2
    }
    val radius get() = when (this) {
        ORGAN, LIBRARY -> 2
        CLOCK, THRONE -> 1
        else -> 0
    }
    val space get() = "${radius * 2 + 1} × 1 · высота $height блока"
    val secondaryAction get() = when (this) {
        LIBRARY -> "Читать"
        CLOCK -> "Точное время"
        ORGAN -> "Играть или остановить"
        GRAMOPHONE -> "Музыка"
        else -> null
    }

    val recipe = FurnitureRecipe(List(9) { ingredients.getOrNull(it) }, 1, null, ASSEMBLY_ID)

    fun description(): List<Component> = buildList {
        add(line("Личное хранилище · 27 мест", 0x9DDCDF))
        when (this@Cabinet) {
            THRONE -> {
                add(line("Император-скелет уступит тебе место", 0xF5D99A))
                add(line("Сесть · ПКМ по императору пустой рукой", 0xF5D99A))
            }
            LIBRARY -> add(line("Открывает первую подписанную книгу в ящике", 0xF5D99A))
            CLOCK -> add(line("Стрелки показывают время мира", 0xF5D99A))
            ORGAN -> add(line("Играет короткую мелодию для гостей", 0xF5D99A))
            GRAMOPHONE -> add(line("Проигрывает первую пластинку из ящика", 0xF5D99A))
            else -> Unit
        }
        secondaryAction?.let { add(line("Shift + ПКМ пустой рукой · $it", 0xA6DC98)) }
    }

    fun item() = ItemStack(Material.BARREL).apply {
        editMeta { meta ->
            meta.itemName(line(title, accent))
            meta.itemModel = icon.key
            meta.persistentDataContainer.set(kitKey, PersistentDataType.STRING, id)
            meta.lore(buildList {
                add(Component.empty())
                addAll(description())
                add(Component.empty())
                add(line("На полу · $space", 0xB8B8B8))
                add(line("Перед переносом забери вещи", 0xB8B8B8))
                add(Component.empty())
                add(line("ПКМ по основанию · Открыть ящик", 0xA6DC98))
            })
        }
    }

    private fun line(text: String, rgb: Int) = Component.text(text, TextColor.color(rgb))
        .decoration(TextDecoration.ITALIC, false)

    companion object {
        private val kitKey = NamespacedKey("arc", "cabinet")
        private val designs = entries.associateBy { it.id }

        fun byId(id: String?) = designs[id]

        fun from(item: ItemStack?): Cabinet? {
            if (item?.type != Material.BARREL) return null
            return byId(item.persistentDataContainer.get(kitKey, PersistentDataType.STRING))
        }
    }
}

private const val PANEL = "furnituresplus:furniture_panel"
private const val HINGE = "furnituresplus:furniture_hinge"
