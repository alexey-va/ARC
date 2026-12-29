package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.Recipe
import org.bukkit.inventory.ShapedRecipe
import org.bukkit.inventory.ShapelessRecipe
import ru.arc.backpacks.BackpackCharm
import ru.arc.backpacks.BackpackModuleType
import ru.arc.gui.ArcMenus
import ru.arc.helpcenter.PylonArt.text
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogScreen

/** Read the registered workbench recipe on each visit, including recipes owned by ArcDrawers. */
internal class CraftGuide(
    private val player: Player,
    illustrated: Boolean,
    private val show: (PaperDialogScreen, () -> Unit) -> Unit,
) {
    private val ui = PylonPage(illustrated)

    fun open(section: String, back: () -> Unit, fromInventory: Boolean = false) {
        val reopen = { open(section, back, fromInventory) }
        val group = groups[section]
        val entry = items[section]
        val screen = when {
            group != null -> catalog(group, reopen)
            entry != null -> recipe(entry, reopen)
            else -> null
        } ?: PaperDialogScreen(
            id = "help.craft.unavailable", title = text(entry?.title ?: "Рецепты"),
            body = listOf(caption("Рецепт здесь недоступен", "Откройте справку на Выживании.")),
            buttons = emptyList(),
        )
        // The native history footer can only revisit dialogs. A chest needs its own real action.
        val decorated = if (fromInventory) {
            val resume = ui.action("return_slots", "К установке", PylonArt.WOOD, "book",
                text("Вернуться к установке в рюкзаке."), half = screen.columns == 2) { back() }
            ui.decorate(screen.copy(buttons = screen.buttons + resume.copy(closeDialogBeforeAction = true)), null)
        } else ui.decorate(screen, back)
        show(decorated, reopen)
    }

    private fun caption(first: String, second: String) = if (ui.illustrated) PylonArt.caption(first, second)
        else PaperDialogBody(text("$first\n$second"), 266)

    private fun catalog(group: Group, back: () -> Unit): PaperDialogScreen {
        val buttons = group.items.map { item ->
            val tip = entryTip(item)
            if (group.paired) ui.entry(item.key.key, item.icon, item.short, tip) { open(item.id, back) }
            else ui.row(item.key.key, item.icon, item.title, item.stat, tip) { open(item.id, back) }
        }
        return PaperDialogScreen(id = "help.craft.${group.id}", title = text(group.title),
            body = listOf(caption(group.intro, group.detail)), buttons = buttons, columns = if (group.paired) 2 else 1)
    }

    private fun entryTip(item: Entry): Component {
        val recipe = resolve(item)
        return Component.join(JoinConfiguration.newlines(), buildList {
            add(text(item.title, PylonArt.CREAM))
            add(text(item.purpose, PylonArt.MINT))
            if (recipe != null) {
                add(Component.empty())
                recipe.ingredients.forEach { add(text(it.label)) }
            } else add(text("На этом сервере рецепт недоступен.", PylonArt.CORAL))
        })
    }

    private fun resolve(item: Entry): PylonRecipe? {
        val registered = player.server.getRecipe(item.key) ?: return null
        return describe(item, registered)
    }

    private fun recipe(item: Entry, back: () -> Unit): PaperDialogScreen? {
        val recipe = resolve(item) ?: return null
        val description = if (item in charms) "${item.purpose}\n«Чармы» · средний ряд" else item.purpose
        val body = if (ui.illustrated) PylonArt.recipe(recipe, description)
            else PaperDialogBody(PylonArt.recipeText(recipe, showExample = recipe.ingredients.size < 6, purpose = description), 284)
        val buttons = buildList {
            recipe.ingredients.forEachIndexed { index, part ->
                val previous = part.recipeKey?.let(items::get)
                if (previous != null) {
                    add(ui.entry("part_$index", previous.icon, previous.short, entryTip(previous)) { open(previous.id, back) })
                } else {
                    val source = PylonRecipeBook.bundled.material(part.id) ?: return@forEachIndexed
                    val tip = text("Нужно · ${part.label}\n", PylonArt.AMBER)
                        .append(text(source.station + "\n", PylonArt.CYAN))
                        .append(text(PylonArt.wrap(source.steps, 220).joinToString("\n")))
                    add(ui.entry("part_$index", part.id, part.name, tip) {
                        material(part, source, tip, back)
                    })
                }
            }
            if (item == backpack) {
                add(ui.entry("extras", "book", "Чармы и модули",
                    text("Выберите бонус или улучшение, чтобы открыть рецепт.")) {
                    open("backpack-extras", back)
                })
            }
        }
        return PaperDialogScreen(id = "help.craft.recipe.${item.key.key}", title = text(item.title),
            body = listOf(body),
            columns = 2, buttons = buttons)
    }

    private fun material(part: PylonIngredient, source: PylonMaterial, tip: Component, back: () -> Unit) {
        val body = if (ui.illustrated) PylonArt.material(part, source) else PaperDialogBody(tip, 268)
        show(ui.decorate(PaperDialogScreen(id = "help.craft.material", title = text(part.name),
            body = listOf(body), buttons = emptyList()), back)) { material(part, source, tip, back) }
    }

    data class Link(val section: String, val label: String, val hint: String)
    data class Entry(
        val key: NamespacedKey, val title: String, val material: Material, val purpose: String,
        val short: String = title, val stat: String = "",
    ) {
        val icon get() = material.key.toString()
        val id get() = key.key
    }

    private class Group(val id: String, val title: String, val intro: String, val detail: String,
                        val items: List<Entry>, val paired: Boolean = false)

    companion object {
        fun open(player: Player, section: String, back: () -> Unit) = openNative(player, section, back, false)
        fun openFromInventory(player: Player, section: String, back: () -> Unit) = openNative(player, section, back, true)

        private fun openNative(player: Player, section: String, back: () -> Unit, inventory: Boolean) {
            if (inventory) ArcMenus.beginDialogFlow(player)
            CraftGuide(player, player.pylonArtwork(true)) { screen, reopen ->
                ArcMenus.openDialog(player, screen, reopen = reopen)
            }.open(section, back, inventory)
        }

        fun links(id: String): List<Link> = when (id) {
            "backpack" -> listOf(Link("backpack", "Рецепт рюкзака", "Первый рюкзак, чармы и улучшения."))
            "backpack-modules" -> listOf(Link("backpack-charms", "Чармы", "Эффекты, установка и рецепты."),
                Link("backpack-modules", "Улучшения", "Как собрать и установить каждый модуль."))
            "drawers", "drawer-recipes" -> listOf(Link("drawers", "Рецепты", "Бочки, ключи, контроллер, диски и улучшения."))
            "drawer-network", "drawer-controller" -> listOf(Link("controller", "Рецепт контроллера", "Как собрать общий склад."))
            "drawer-disks" -> listOf(Link("drawer-disks", "Рецепты", "Дисковая стойка и диск хранения."))
            "drawer-upgrades" -> listOf(Link("drawer-upgrades", "Рецепты", "Расширение бочек и утилизация излишков."))
            else -> emptyList()
        }

        private val backpack = Entry(NamespacedKey("arc", "wearable_backpack"), "Рюкзак I", Material.BUNDLE, "9 ячеек · до 108")
        private val charms = BackpackCharm.entries.map {
            Entry(it.key, it.label, it.model, it.effect, stat = when (it) {
                BackpackCharm.STEP -> "+0,45 блока"
                BackpackCharm.FALL -> "+3 блока"
                BackpackCharm.WATER -> "+0,25"
                BackpackCharm.SNEAK -> "+0,15"
            })
        }
        private val modules = BackpackModuleType.entries.map { Entry(it.key, it.label, it.ingredient, it.effect) }
        private fun drawer(key: String, material: Material, title: String, purpose: String, short: String = title) =
            Entry(NamespacedKey("arcdrawers", key), title, material, purpose, short)

        private val storage = listOf(
            drawer("drawer_1", Material.BARREL, "Бочка на 1 отделение", "1 вид · 32 стопки", "1 отделение"),
            drawer("drawer_2", Material.BARREL, "Бочка на 2 отделения", "2 вида · по 16 стопок", "2 отделения"),
            drawer("drawer_4", Material.BARREL, "Бочка на 4 отделения", "4 вида · по 8 стопок", "4 отделения"),
            drawer("controller", Material.BLAST_FURNACE, "Контроллер ящиков", "Объединяет соседние бочки и дисковые стойки.", "Контроллер"),
            drawer("lock_key", Material.TRIPWIRE_HOOK, "Ключ фиксации", "Закрепляет образцы в бочке."),
            drawer("count_key", Material.TRIPWIRE_HOOK, "Ключ индикации", "Показывает и скрывает количество вещей."),
        )
        private val disks = listOf(
            drawer("disk_rack", Material.DROPPER, "Дисковая стойка", "Вмещает 9 дисков."),
            drawer("storage_disk", Material.MUSIC_DISC_OTHERSIDE, "Диск хранения", "16 ячеек по 64 стопки."),
        )
        private val upgrades = listOf(
            drawer("capacity_2", Material.IRON_INGOT, "Улучшение вместимости ×2", "Удваивает вместимость каждого отделения.", "Вместимость ×2"),
            drawer("capacity_4", Material.GOLD_INGOT, "Улучшение вместимости ×4", "Вмещает в 4 раза больше обычной бочки.", "Вместимость ×4"),
            drawer("capacity_8", Material.DIAMOND, "Улучшение вместимости ×8", "Вмещает в 8 раз больше обычной бочки.", "Вместимость ×8"),
            drawer("void_upgrade", Material.BLAZE_POWDER, "Улучшение утилизации", "Уничтожает излишки при переполнении.", "Утилизация"),
        )

        private val groups = listOf(
            Group("backpack-extras", "Чармы и модули", "Сверху — чармы, ниже — модули.",
                "Выберите предмет, чтобы открыть рецепт.", charms + modules, true),
            Group("backpack-charms", "Чармы", "Ставьте до трёх чармов в средний ряд.", "Бонусы действуют в надетом рюкзаке.", charms),
            Group("backpack-modules", "Улучшения", "По одному модулю каждого вида.", "Ставьте модули в средний ряд.", modules),
            Group("drawers", "Шкафы · рецепты", "Храните вещи в бочках по видам.", "Контроллер объединит бочки в склад.", storage + disks + upgrades, true),
            Group("drawer-disks", "Хранение на дисках", "В стойке девять гнёзд для дисков.", "При переносе вещи остаются на диске.", disks),
            Group("drawer-upgrades", "Улучшения шкафов", "Выберите размер или утилизацию.", "Примените улучшение к бочке.", upgrades),
        ).associateBy { it.id }

        private val items = (listOf(backpack) + charms + modules + storage + disks + upgrades)
            .associateBy { if (it == backpack) "backpack" else it.id }

        private val vanilla = mapOf(
            Material.LEATHER to "Кожа", Material.IRON_INGOT to "Железный слиток", Material.GOLD_INGOT to "Золотой слиток",
            Material.CHEST to "Сундук", Material.IRON_BLOCK to "Железный блок", Material.STRING to "Нить",
            Material.GOLD_NUGGET to "Кусочек золота", Material.CARROT to "Морковь", Material.FEATHER to "Перо",
            Material.KELP to "Ламинария", Material.REDSTONE to "Редстоуновая пыль", Material.HOPPER to "Воронка",
            Material.PISTON to "Поршень", Material.BRICK to "Кирпич", Material.BARREL to "Бочка",
            Material.COPPER_INGOT to "Медный слиток", Material.COPPER_BLOCK to "Медный блок", Material.BLAST_FURNACE to "Плавильная печь",
            Material.COMPARATOR to "Компаратор", Material.DIAMOND to "Алмаз", Material.DROPPER to "Выбрасыватель",
            Material.AMETHYST_SHARD to "Осколок аметиста", Material.QUARTZ to "Незер-кварц",
            Material.TRIPWIRE_HOOK to "Крюк", Material.LAVA_BUCKET to "Ведро лавы",
            Material.OBSIDIAN to "Обсидиан", Material.BLAZE_POWDER to "Огненный порошок",
        )

        fun describe(item: Entry, recipe: Recipe): PylonRecipe? {
            val inputs = mutableListOf<ItemStack>()
            fun cell(stack: ItemStack?): Char {
                if (stack == null || stack.type.isAir) return ' '
                val existing = inputs.indexOfFirst { it.isSimilar(stack) }
                if (existing >= 0) {
                    inputs[existing].amount++
                    return '1' + existing
                }
                inputs.add(stack.asOne())
                return '0' + inputs.size
            }
            val shape = when (recipe) {
                is ShapedRecipe -> {
                    val map = recipe.ingredientMap
                    recipe.shape.map { row -> row.map { cell(map[it]) }.joinToString("").padEnd(3) }
                        .let { it + List(3 - it.size) { "   " } }
                }
                is ShapelessRecipe -> {
                    recipe.ingredientList.forEach { cell(it) }
                    emptyList()
                }
                else -> return null
            }
            val parts = inputs.map { stack ->
                val previous = stack.persistentDataContainer.get(NamespacedKey("arcdrawers", "item"),
                    org.bukkit.persistence.PersistentDataType.STRING)
                val name = if (previous != null) upgrades.firstOrNull { it.id == previous }?.short
                    else vanilla[stack.type]
                PylonIngredient(stack.type.key.toString(), name ?: return null, stack.amount.toString(), previous)
            }
            return PylonRecipe(item.key.toString(), if (shape.isEmpty()) "minecraft:crafting_shapeless" else "minecraft:crafting_shaped",
                "Верстак", item.icon, item.title, recipe.result.amount, parts, shape, emptyList(), null, null)
        }
    }
}
