package ru.arc.helpcenter

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import ru.arc.ARC
import ru.arc.backpacks.BackpacksModule
import ru.arc.board.BoardManager
import ru.arc.board.boardPublicationPermissions
import ru.arc.board.agreements.AgreementActions
import ru.arc.commands.arc.FurnitureRoot
import ru.arc.commands.arc.ItemsRoot
import ru.arc.commands.arc.NpcRoot
import ru.arc.commands.arc.subcommands.BackpackSubCommand
import ru.arc.commands.arc.subcommands.AdminSubCommand
import ru.arc.commands.arc.subcommands.FurnitureSubCommand
import ru.arc.commands.arc.subcommands.MeteorSubCommand
import ru.arc.graves.GRAVES_ADMIN_PERMISSION
import ru.arc.graves.GravesModule
import ru.arc.hooks.luckperms.LuckPermsHook
import ru.arc.pillory.PilloryCommand
import ru.arc.pillory.PilloryModule
import ru.arc.commands.arc.WeaponsRoot
import ru.arc.commands.arc.subcommands.BladeTestSubCommand
import ru.arc.commands.arc.subcommands.StaffTestSubCommand
import ru.arc.travelanchors.TravelAnchorSubCommand
import ru.arc.commands.arc.hasSubcommandAccess

/** Authored examples are text only. One permission check feeds both the page and its search terms. */
internal data class StaffLine(val permission: String, val example: String, val hint: String)

internal data class StaffSection(
    val title: String,
    val lines: List<StaffLine>,
    val server: String? = null,
    val world: String? = null,
    val note: String? = null,
)

internal data class HelpCenterStaffGuide(
    val group: String,
    val label: String,
    val intro: String,
    val sections: List<StaffSection>,
) {
    val id = "role_$group"

    fun visibleSections(player: Player, permissions: LuckPermsHook): List<StaffSection> = sections.mapNotNull { section ->
        if (section == pillory) return@mapNotNull section.takeIf { canUsePillory(player) }
        if (section == items) return@mapNotNull section.takeIf { ItemsRoot.canGive(player) }
        if (section == meteor && !MeteorSubCommand.isAvailable()) return@mapNotNull null
        if (section == boardDisputes) return@mapNotNull section.takeIf {
            BoardManager.isAvailable() && AgreementActions.canArbitrate(player)
        }
        val lines = section.lines.filter { line ->
            fun allowed(node: String) = if (section.server == null) player.hasPermission(node)
                else permissions.hasPermissionAt(player, node, section.server, section.world)
            when (line.permission) {
                AdminSubCommand.permission -> when (line) {
                    in npcCycles -> NpcRoot.canCycle(player)
                    npcChat -> NpcRoot.canChat(player)
                    else -> allowed(line.permission)
                }
                FurnitureSubCommand.ADMIN_PERMISSION -> FurnitureSubCommand.canShowWorkbench(player)
                "arc.items.catalog.give" -> FurnitureRoot.canGive(player)
                "arc.travelanchors.admin" -> TravelAnchorSubCommand.isAvailable() && player.hasSubcommandAccess(TravelAnchorSubCommand)
                "arc.test" -> WeaponsRoot.canUse(player, if (line == staffSpells) StaffTestSubCommand else BladeTestSubCommand)
                GRAVES_ADMIN_PERMISSION -> allowed(line.permission) && GravesModule.isAvailable()
                BackpackSubCommand.GIVE_PERMISSION -> allowed(line.permission) && BackpacksModule.isAvailable() &&
                    (line !in backpackEquipment || allowed(AdminSubCommand.permission))
                "arc.board.publish" -> boardPublicationPermissions.any(::allowed) && canOpenBoard(player)
                "arc.board.rate.own" -> allowed(line.permission) && canOpenBoard(player)
                "arcdrawers.admin" -> allowed(line.permission) && Bukkit.getPluginCommand("arcdrawers")?.let { command ->
                    command.plugin.name == "ArcDrawers" && command.plugin.isEnabled &&
                        command.executor !== command.plugin && command.testPermissionSilent(player)
                } == true
                "huskhomes.command.homelist.other" -> canManageHomes(player)
                "arcbuild.crown" -> allowed("arcbuild.use") || allowed(line.permission)
                "arcgiveaways.start" -> allowed("arcgiveaways.use") && allowed(line.permission)
                else -> allowed(line.permission) && (line !in modes || allowed("cmi.command.gm"))
            }
        }
        if (lines.isEmpty()) null else section.copy(lines = lines)
    }.let { visible ->
        if (group == "foreman" && visible.size == 2 && visible[0].lines == visible[1].lines)
            listOf(visible.first().copy(title = "На спавне и на Выживании")) else visible
    }

    fun searchEntry() = HelpCenterSearchEntry(
        id = id, label = label, description = intro,
        keywords = "$group роль команды " + sections.joinToString(" ") { section ->
            section.title + " " + section.note.orEmpty() + " " + section.lines.joinToString(" ") { it.example + " " + it.hint }
        },
        action = HelpCenterSearchAction.OpenRole(group),
    )

    companion object {
        private fun canOpenBoard(player: Player) = player.hasPermission("arc.board") && BoardManager.isAvailable()

        private val boardDisputes = StaffSection("Споры по договорам", listOf(
            StaffLine(AdminSubCommand.permission, "/arc board disputes", "Открыть «Разбор споров». Свой спор решать нельзя."),
            StaffLine(AdminSubCommand.permission, "Деньги заморожены", "Сверь условия договора, срок сдачи и доводы сторон."),
            StaffLine(AdminSubCommand.permission, "Решение судьи", "Выбери «Всё исполнителю», «Всё заказчику» или «Разделить сумму»."),
            StaffLine(AdminSubCommand.permission, "Укажи причину", "Решение и обе суммы останутся в истории договора."),
        ))

        private val penalties = StaffSection("Если разговор не помог", listOf(
            StaffLine("litebans.warn", "/warn Ник причина", "Выдать предупреждение."),
            StaffLine("litebans.kick", "/kick Ник причина", "Отключить игрока. Он сможет зайти снова."),
            StaffLine("litebans.tempmute", "/tempmute Ник 10m флуд", "Десять минут игрок сможет только читать чат."),
            StaffLine("litebans.tempban", "/tempban Ник 2h причина", "Закрыть вход на два часа."),
            StaffLine("litebans.mute", "/mute Ник причина", "Запретить писать в чат."),
            StaffLine("litebans.ban", "/ban Ник причина", "Закрыть вход на сервер."),
            StaffLine("litebans.unwarn", "/unwarn Ник", "Снять последнее предупреждение."),
            StaffLine("litebans.unmute", "/unmute Ник", "Вернуть голос в чате."),
            StaffLine("litebans.unban", "/unban Ник", "Снова разрешить вход."),
        ))
        private fun canUsePillory(player: Player) =
            PilloryModule.supported(ARC.serverName) && Bukkit.getPluginCommand("pillory")?.let { command ->
                command.plugin.isEnabled && command.executor === PilloryCommand &&
                    command.permission == PilloryCommand.PERMISSION && command.testPermissionSilent(player)
            } == true

        private val pillory = StaffSection("Площадь позора на спавне", listOf(
            StaffLine(PilloryCommand.PERMISSION, "/pillory Ник", "Выбрать в меню причину, срок и тип наказания."),
            StaffLine(PilloryCommand.PERMISSION, "Команды на спавне, Выживании и Паркуре", "Срок — 1–60 минут, без числа — 5."),
            StaffLine(PilloryCommand.PERMISSION, "Игрок должен быть в сети.", "Команда перенесёт его на спавн."),
            StaffLine(PilloryCommand.PERMISSION, "Выбор ника по Tab", "Видны игроки со всех трёх серверов."),
            StaffLine(PilloryCommand.PERMISSION, "Пока идёт срок", "Сменить сервер нельзя. Выход ставит срок на паузу."),
            StaffLine(PilloryCommand.PERMISSION, "Причина обязательна, до 64 знаков.", "Она видна всем над головой игрока."),
            StaffLine(PilloryCommand.PERMISSION, "/pillory stocks Ник 5 Флуд", "Заковать в колодки."),
            StaffLine(PilloryCommand.PERMISSION, "/pillory cage Ник 5 Обман на торгах", "Посадить в позорную клетку."),
            StaffLine(PilloryCommand.PERMISSION, "/pillory hanging Ник 5 Флуд", "Посадить в подвесную клетку."),
            StaffLine(PilloryCommand.PERMISSION, "/pillory dunk Ник 5 Флуд", "Посадить на стул над чаном."),
            StaffLine(PilloryCommand.PERMISSION, "Помидор в мишень у чана", "Стул опрокинется, игрок плюхнется в воду."),
            StaffLine(PilloryCommand.PERMISSION, "После падения", "Игрок всплывёт и вернётся на стул."),
            StaffLine(PilloryCommand.PERMISSION, "/pillory spin Ник 5 Флуд", "Попадание в игрока раскручивает вертушку."),
            StaffLine(PilloryCommand.PERMISSION, "Анонс в чат", "По умолчанию выключен. Для анонса добавь --announce."),
            StaffLine(PilloryCommand.PERMISSION, "/pillory release Ник", "Освободить досрочно, даже если игрок вышел."),
            StaffLine(PilloryCommand.PERMISSION, "/pillory list", "Показать занятые места и остаток срока."),
            StaffLine(PilloryCommand.PERMISSION, "Подиум на три места", "У стены перед аукционом."),
            StaffLine(PilloryCommand.PERMISSION, "ЛКМ или ПКМ по кучке", "Взять один тухлый помидор или порцию навоза."),
            StaffLine(PilloryCommand.PERMISSION, "ЛКМ по наказанному", "Попадание снимает секунду и полсердца. Убить нельзя."),
            StaffLine(PilloryCommand.PERMISSION, "ПКМ по наказанному", "Админ может сменить тип наказания."),
            StaffLine(PilloryCommand.PERMISSION, "При выходе", "Место освобождается. Остаток срока ждёт возвращения."),
            StaffLine(PilloryCommand.PERMISSION, "При переводе", "Срок и пятна сохраняются."),
        ))
        private val history = StaffSection("Что произошло", listOf(
            StaffLine("litebans.history", "/history Ник", "Посмотреть историю наказаний игрока."),
            StaffLine("litebans.warnings", "/warnings Ник", "Проверить предупреждения."),
            StaffLine("litebans.checkban", "/checkban Ник", "Узнать, действует ли бан и когда он истечёт."),
            StaffLine("litebans.checkmute", "/checkmute Ник", "Проверить, может ли игрок писать в чат."),
            StaffLine("litebans.staffhistory", "/staffhistory Ник", "Какие наказания выдал этот сотрудник."),
            StaffLine("litebans.banlist", "/banlist", "Открыть список банов."),
            StaffLine("justteams.chatspy", "/team chatspy", "Включить или выключить просмотр чата кланов."),
        ))
        private val network = StaffSection("Когда задело весь сервер", listOf(
            StaffLine("litebans.clearchat", "/clearchat", "Очистить общий чат для всех."),
            StaffLine("litebans.mutechat", "/mutechat", "Приостановить или вернуть общий чат."),
            StaffLine("litebans.lockdown", "/lockdown причина", "Ограничить вход. Снять ограничение — /lockdown end."),
            StaffLine("litebans.ipban", "/ipban Ник причина", "Бан по IP затронет и других игроков с этого адреса."),
            StaffLine("litebans.ipmute", "/ipmute Ник причина", "Запретить чат для всего IP-адреса."),
            StaffLine("litebans.ipreport", "/ipreport", "Проверить совпадения адресов у игроков онлайн."),
        ))
        private val modes = listOf(
            StaffLine("cmi.command.gm.creative", "/cmi gm creative", "Включить творческий режим для себя."),
            StaffLine("cmi.command.gm.survival", "/cmi gm survival", "Вернуться в выживание."),
        )
        private val projects = StaffSection("От выделения до постройки", listOf(
            StaffLine("arcbuild.use", "/builder wand", "Отметь два угла. В выживании возьми в руку осколок эха."),
            StaffLine("arcbuild.use", "/builder fill stone", "Заполнить выделение камнем. Проверь границы перед /builder confirm."),
            StaffLine("arcbuild.use", "/builder copy", "Скопировать выделение. Для вставки набери /builder paste."),
            StaffLine("arcbuild.use", "/builder projects", "Найти свои стройки. Ещё команды — /builder help."),
            StaffLine("arcbuild.crown", "/builder crown wand", "Возьми кисть. ЛКМ покажет крону, ПКМ по той же грани добавит листву."),
        ))
        private val workshop = StaffSection("Стройки и декор на спавне", listOf(
            StaffLine("arcbuild.use", "/builder help", "Работает в мире world, галерее мебели и на лесопилке."),
            StaffLine("arcbuild.display", "/builder display", "Двигай и поворачивай свой декор. ПКМ применяет, ЛКМ отменяет."),
            StaffLine("arcbuild.display", "/builder display text Привет", "Создать надпись. Для блоков и предметов есть block и item."),
        ), "spawn")
        private val moderation = listOf(history, penalties, pillory, network)
        private val meteor = StaffSection("Метеор на Выживании", listOf(
            StaffLine(AdminSubCommand.permission, "/arcmeteors status", "Узнать время до попытки, место падения или число стражей."),
            StaffLine(AdminSubCommand.permission, "/arcmeteors types", "Посмотреть виды метеоров и состав добычи."),
            StaffLine(AdminSubCommand.permission, "/arcmeteors start [ember|frost|void]", "Начать бой с наградой рядом с собой. Без типа метеор случайный."),
            StaffLine(AdminSubCommand.permission, "/arcmeteors stop", "Убрать метеор и охрану без награды."),
        ), "survival")
        private val items = StaffSection("Предметы и награды", listOf(
            StaffLine("arc.items.catalog.give", "/arcitems catalog", "Открыть каталог предметов."),
            StaffLine("arc.items.catalog.give", "/arcitems rewards", "Открыть сокровищницу наград."),
            StaffLine("arc.items.catalog.give", "/arcitems give <ID>", "Получить предмет себе. Укажи полный ID из каталога."),
        ), note = "Список команд — /arcitems admin.")
        private val staffSpells = StaffLine("arc.test", "/arcweapons staff all [ник]", "Все пробные посохи.")
        private val npcCycles = listOf(
            StaffLine(AdminSubCommand.permission, "/arcnpc cycle list", "Посмотреть доступные сцены и циклы."),
            StaffLine(AdminSubCommand.permission, "/arcnpc cycle status", "Проверить состояние циклов."),
        )
        private val npcChat = StaffLine(AdminSubCommand.permission, "/arcnpc chat start <роль>",
            "Подойди к жителю в Origin и выбери его роль.")
        private val backpackEquipment = listOf(
            StaffLine(BackpackSubCommand.GIVE_PERMISSION, "/arcbackpack give mimic 6", "«Мимик» на 108 ячеек. Дизайн и уровень выбирай через Tab."),
            StaffLine(BackpackSubCommand.GIVE_PERMISSION, "/arcbackpack charm step", "Получить чарм «Высокий шаг»."),
            StaffLine(BackpackSubCommand.GIVE_PERMISSION, "/arcbackpack module collector", "Получить модуль «Автосбор»."),
        )

        val all = listOf(
            HelpCenterStaffGuide("admin", "Я Админ",
                "Ты хранитель большой красной кнопки. Прежде чем нажать, загляни в историю. Вдруг ещё всё чинится словами?",
                listOf(
                    meteor,
                    StaffSection("Пульт администратора", listOf(
                        StaffLine(AdminSubCommand.permission, "/arc admin", "Проверить готовность сервера и открыть список доступных команд."),
                        StaffLine(AdminSubCommand.permission, "/proxyarc admin", "Число игроков в сети и время до перезапуска прокси."),
                        StaffLine("arcdrawers.admin", "/arcdrawers admin", "Доступность хранилища и число открытых окон склада."),
                        StaffLine(GRAVES_ADMIN_PERMISSION, "/graves admin [сервер]",
                            "Выбери активную могилу. Можно посмотреть содержимое или телепортироваться к ней. Забрать вещи нельзя."),
                        StaffLine("tab.group.admin", "Меню → Настройки → Настройки администратора", "Невидимость, неуязвимость и наблюдение за чатом и командами."),
                        StaffLine("huskhomes.command.homelist.other", "Дома и телепорты → Дома игроков",
                            "Найди игрока по нику. В карточке дома можно телепортироваться, изменить доступ, перенести или удалить точку."),
                        StaffLine("justteams.admin", "/team admin", "Управление кланами, их домами и точками телепортации."),
                        StaffLine("arcbuild.admin.reload", "/builder reload", "Перечитать настройки строительных инструментов."),
                        StaffLine("cmi.keepinventory", "После смерти", "Вещи остаются в инвентаре."),
                        StaffLine("cmi.keepexp", "Опыт", "Тоже остаётся с тобой."),
                    )),
                    items,
                    StaffSection("Пробное оружие", listOf(
                        StaffLine("arc.test", "/arcweapons blade all", "Все пять мечей с приёмами. Освободи 5 ячеек."),
                        StaffLine("arc.test", "/arcweapons blade dragon 60 [ник]", "Меч 60-го уровня. Стили — rift, phoenix, lotus, wolf, dragon."),
                        staffSpells,
                    ), note = "Без ника — себе, с ником — игроку онлайн."),
                    StaffSection("Путевые якоря", listOf(
                        StaffLine("arc.travelanchors.admin", "/arcanchors give", "Личный якорь."),
                        StaffLine("arc.travelanchors.admin", "/arcanchors public Ник 2", "Два общих якоря игроку онлайн."),
                        StaffLine("arc.travelanchors.admin", "/arcanchors staff", "Жезл перехода."),
                    ), note = "Без ника получишь один предмет себе. После ника можно указать количество."),
                    StaffSection("Жители Origin", npcCycles + npcChat),
                    StaffSection("Мебель и часовые", listOf(
                        StaffLine(FurnitureSubCommand.ADMIN_PERMISSION, "/arcfurniture bench", "Открыть книгу верстака без запуска сборки."),
                        StaffLine("arc.items.catalog.give", "/arcfurniture catalog",
                            "Выбери комплект в разделе «Авторская мебель». В креативе работает и ПКМ по чертежу на верстаке."),
                        StaffLine("arc.items.catalog.give", "/arcfurniture give guards", "Получить всех пятерых часовых."),
                        StaffLine("arc.items.catalog.give", "/arcfurniture give night_watch", "Получить ночного дозорного. Другие варианты — Tab."),
                    ), note = "Список команд — /arcfurniture admin или /arcfurnite."),
                    StaffSection("Рюкзаки", listOf(
                        StaffLine(BackpackSubCommand.GIVE_PERMISSION, "/arcbackpack give", "Получить пустой рюкзак на 9 ячеек."),
                    ) + backpackEquipment, note = "Список команд — /arcbackpack admin."),
                    boardDisputes,
                    StaffSection("На Выживании", listOf(
                        StaffLine("elitemobs.*", "/em", "Открыть меню EliteMobs."),
                        StaffLine("rtp.info", "/rtp:rtp info", "Проверить работу случайного телепорта."),
                        StaffLine("rtp.reload", "/rtp:rtp reload", "Перечитать настройки телепорта."),
                    ), "survival"), workshop,
                ) + moderation),
            HelpCenterStaffGuide("moderator", "Я Модер",
                "В чате пожар, а у тебя ведро воды. Бывает, хватает и одного «ребят, давайте по очереди».",
                moderation),
            HelpCenterStaffGuide("helper", "Я Хелпер",
                "Когда в чате в пятый раз спрашивают «а как домой?», ты знаешь короткую дорогу.",
                listOf(StaffSection("Подскажи игроку", listOf(
                    StaffLine("arc.command.hide.bypass", "/menu → Поиск", "Меню → Дома и телепорты → Мои дома → выбери дом → Телепортироваться."),
                    StaffLine("arc.command.hide.bypass", "/справка", "Покажи, где искать подсказки. Если нужен мут или бан, позови модератора."),
                    StaffLine("arc.join-message.repeat", "Когда заходишь снова", "Игроки видят твоё приветствие и при повторном входе."),
                )))),
            HelpCenterStaffGuide("tester", "Я Тестер",
                "Если всё работает, попробуй ещё раз. А если сломалось, запомни, на что нажал перед этим.",
                listOf(
                    StaffSection("Испытательный полигон", listOf(
                        StaffLine("arcevents.qa", "/events qa status", "Посмотреть состояние событий. Для проверки арен — /events qa arenas."),
                        StaffLine("arcevents.start", "/events start", "Запустить событие. Это настоящий запуск для игроков."),
                        StaffLine("arc.board.publish", "/board new", "Создать объявление. Подтверждение публикации спишет монеты."),
                        StaffLine("arc.board.rate.own", "/board mine", "Можно проверить оценку на своём объявлении."),
                        StaffLine("arcgiveaways.start", "/giveaway start 1", "Сразу разыграешь один предмет из руки. Без числа уйдёт вся стопка."),
                        StaffLine("trails.roads.use", "/trails build list", "Посмотреть дороги. Ход работы — /trails build status."),
                        StaffLine("arc.product.path", "/arc path explorer", "Выбрать путь исследователя. Другие пути — engineer и settler."),
                    )), projects,
                )),
            HelpCenterStaffGuide("foreman", "Я Прораб",
                "Ты босс всех билдеров. Если замок стоит на два блока левее, чем надо, первым это заметишь ты.",
                listOf(
                    StaffSection("На спавне", modes, "spawn"),
                    StaffSection("На Выживании", modes, "survival"),
                )),
            HelpCenterStaffGuide("builder", "Я Билдер",
                "Там, где другие видят пустырь, ты уже споришь с прорабом, из чего делать крышу.",
                listOf(
                    StaffSection("На спавне", modes + listOf(
                        StaffLine("cmi.command.gm.creative", "Едешь на Выживание?", "При переходе творческий режим и полёт отключатся."),
                        StaffLine("myworlds.world.teleport.builder_flat", "/myworlds tp builder_flat", "Перейти в плоский мир для эскизов."),
                        StaffLine("arcfarms.bypass", "/arcfarms admin edit", "Включить правку зон. Сломанные грядки не восстановятся. Повтори команду для выхода."),
                        StaffLine("worldguard.region.toggle-bypass", "/rg bypass on", "Обойти защиту регионов. Вернуть её — /rg bypass off."),
                        StaffLine("lands.bypass.block_place", "В чужих приватах", "Можно строить. Сначала договорись с хозяином."),
                    ), "spawn"),
                    workshop, projects,
                    StaffSection("WorldEdit на спавне", listOf(
                        StaffLine("worldedit.wand", "//wand", "Выбери два угла топориком, ЛКМ и ПКМ."),
                        StaffLine("worldedit.region.set", "//set stone", "Заполнить выделение камнем."),
                        StaffLine("worldedit.region.replace", "//replace stone moss_block", "Заменить камень мхом."),
                        StaffLine("worldedit.clipboard.copy", "//copy", "Скопировать область относительно твоей позиции."),
                        StaffLine("worldedit.clipboard.paste", "//paste", "Вставить копию на новом месте."),
                        StaffLine("worldedit.history.undo.self", "//undo", "Отменить свою последнюю правку."),
                        StaffLine("worldedit.history.redo.self", "//redo", "Вернуть отменённую правку."),
                    ), "spawn", "rc_atelier_cedar_sawmill", note = "Открой /farms и выбери «Лесопилка»."),
                )),
        )
    }
}
