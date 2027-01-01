package ru.arc.commands.arc

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.entity.Player
import ru.arc.commands.arc.subcommands.FurnitureSubCommand
import ru.arc.commands.arc.subcommands.ItemsCatalogSubCommand
import ru.arc.itemcatalog.ItemsCatalogModule
import ru.arc.weaving.Cabinet
import ru.arc.weaving.LoomType
import ru.arc.weaving.WorkshopProduct

internal object FurnitureRoot : OperatorActions {
    private val guards = listOf(Cabinet.NIGHT_WATCH, Cabinet.SPEAR_GUARD, Cabinet.FOREST_ARCHER,
        Cabinet.DESERT_GUARD, Cabinet.COPPER_WARDEN).map { it.id }

    override fun allowed(player: Player) = player.hasPermission(FurnitureSubCommand.ADMIN_PERMISSION) ||
        player.hasPermission("arc.items.catalog.give") || player.hasPermission("arc.admin")

    fun canGive(player: Player) = ItemsCatalogModule.furnitureController?.canIssue(player) == true &&
        player.checkPermission(ItemsCatalogSubCommand.permission)

    private fun actions(sender: CommandSender) = buildList {
        if (sender.isLocalConsole() && !ItemsCatalogModule.currentSnapshot()?.furnitureRecipes.isNullOrEmpty() ||
            sender is Player && canGive(sender)) add("give")
        if (sender is Player) {
            if (sender.checkPermission(ItemsCatalogSubCommand.permission)) add("catalog")
            if (FurnitureSubCommand.canShowWorkbench(sender)) add("bench")
            if (ItemsCatalogModule.furnitureRecipesEnabled()) add("recipes")
        }
    }

    override fun admin(sender: CommandSender) {
        val snapshot = ItemsCatalogModule.currentSnapshot()
        if (snapshot?.furnitureRecipes.isNullOrEmpty() || ItemsCatalogModule.furnitureController == null) {
            return sender.operatorHeader("Мебель · каталог пока недоступен")
        }
        val ids = ItemsCatalogModule.furnitureController?.furnitureIds(sender as? Player).orEmpty()
        sender.operatorHeader("Мебель · авторских комплектов ${Cabinet.entries.count { it.id in ids }}")
        val actions = actions(sender)
        if ("catalog" in actions) sender.operatorHint("/arcfurniture catalog", "открыть каталог мебели")
        if ("give" in actions) {
            val who = if (sender.isLocalConsole()) " <ник>" else ""
            if (ids.containsAll(guards)) sender.operatorHint("/arcfurniture give guards$who", "получить всех пятерых часовых")
            sender.operatorHint("/arcfurniture give <предмет>$who", "выбрать предмет через Tab")
        }
        if ("bench" in actions) sender.operatorHint("/arcfurniture bench", "открыть книгу верстака")
        else if ("recipes" in actions) sender.operatorHint("/arcfurniture recipes", "посмотреть рецепты")
    }

    override fun debug(sender: ConsoleCommandSender) {
        val snapshot = ItemsCatalogModule.currentSnapshot()
        val ids = ItemsCatalogModule.furnitureController?.furnitureIds(null).orEmpty()
        val missing = guards.filterNot(ids::contains)
        sender.sendMessage(Component.text("furniture controller=${ItemsCatalogModule.furnitureController != null} " +
            "index=${snapshot != null} recipes=${ItemsCatalogModule.furnitureRecipesEnabled()} " +
            "plans=${snapshot?.furnitureRecipes?.size ?: 0} issues=${snapshot?.issues?.size ?: 0} " +
            "kits=${Cabinet.entries.count { it.id in ids }}/${Cabinet.entries.size} " +
            "guardsMissing=${missing.joinToString(",").ifEmpty { "none" }}"))
    }

    private val shortIds = buildMap {
        Cabinet.entries.forEach { put(it.id, it.id.removePrefix("arc:").removeSuffix("_cabinet")) }
        LoomType.entries.forEach { put(it.id, it.id.substringAfter(':')) }
        WorkshopProduct.entries.forEach { put(it.id, it.id.substringAfter(':')) }
    }

    private fun select(input: String, ids: Set<String>): List<String>? = when {
        input == "guards" -> guards.takeIf(ids::containsAll)
        input in ids -> listOf(input)
        else -> shortIds.entries.firstOrNull { it.value == input && it.key in ids }?.key?.let(::listOf)
    }

    override fun execute(sender: CommandSender, args: Array<String>) {
        val action = args.first().lowercase()
        if (action !in setOf("give", "bench", "recipes", "catalog")) return admin(sender)
        if (action == "give" && ItemsCatalogModule.currentSnapshot()?.furnitureRecipes.isNullOrEmpty()) {
            return sender.operatorHeader("Каталог мебели пока недоступен")
        }
        if (action !in actions(sender)) return sender.sendMessage(CommandConfig.noPermission())
        val controller = ItemsCatalogModule.furnitureController
            ?: return sender.operatorHeader("Каталог мебели пока недоступен")
        if (action != "give") {
            if (sender !is Player || args.size != 1) return admin(sender)
            when (action) {
                "bench" -> ItemsCatalogModule.openFurnitureWorkbench(sender)
                "recipes" -> ItemsCatalogModule.openFurnitureRecipes(sender)
                "catalog" -> controller.openFurniture(sender)
            }
            return
        }
        val console = sender.isLocalConsole()
        if (args.size != (if (console) 3 else 2)) {
            return sender.sendMessage(CommandConfig.usage("/arcfurniture give <предмет>" + if (console) " <ник>" else ""))
        }
        val target = if (console) sender.server.getPlayerExact(args[2]) else sender as? Player
        if (target == null || !target.isOnline || target.isDead) return sender.operatorHeader("Игрок недоступен на этом сервере.")
        val ids = select(args[1].lowercase(), controller.furnitureIds(sender as? Player))
            ?: return sender.operatorHeader("Предмет недоступен. Выбери его через Tab.")
        if (!controller.issueFurniture(target, ids, console)) {
            sender.sendMessage(Component.text("Мебель не выдана. Проверь наличие предметов и место в инвентаре.", NamedTextColor.RED))
        } else if (console) sender.operatorHeader("Выдано ${target.name} · ${ids.size} шт.")
    }

    override fun complete(sender: CommandSender, args: Array<String>): List<String> {
        val actions = actions(sender)
        if (args.size == 1) return actions
        if (!args[0].equals("give", true) || "give" !in actions || args.size > 3) return emptyList()
        val ids = ItemsCatalogModule.furnitureController?.furnitureIds(sender as? Player) ?: return emptyList()
        if (args.size == 3) return if (sender.isLocalConsole() && select(args[1].lowercase(), ids) != null)
            onlinePlayerNames() else emptyList()
        val prefix = args[1].lowercase()
        return buildList {
            if (ids.containsAll(guards)) add("guards")
            if (':' !in prefix) shortIds.forEach { (id, short) -> if (id in ids && short.startsWith(prefix)) add(short) }
            for (id in ids) {
                if (size >= 100) break
                if ((':' in prefix || id !in shortIds) && id.startsWith(prefix)) add(id)
            }
        }
    }
}
