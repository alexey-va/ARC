package ru.arc.garden

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.Sound
import org.bukkit.entity.Player
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen

private const val GREEN = 0x9BD48D
private const val GOLD = 0xF4D87A
private const val WARM = 0xE8DFD2
private const val RED = 0xFF8275
private fun label(text: String, rgb: Int = WARM) = Component.text(text, TextColor.color(rgb))

private fun priceLabel(text: String) = label(text, GOLD).append(Component.text("💰", NamedTextColor.WHITE))

private fun info(vararg lines: String) = DialogTables.filledBody(
    lines.map { listOf(label(it)) }, null, 300, listOf(1), DialogTables.PanelSkin.EVERGREEN,
)

private fun button(id: String, text: String, hint: String, color: Int = GREEN, close: Boolean = false, action: () -> Unit) =
    PaperDialogButton(PaperDialogActionId.of(id), label(text, color), label(hint), 149,
        closeDialogBeforeAction = close) { action() }

internal fun gardenerBook(
    player: Player, dialogs: PaperDialogRuntime, worker: GardenerService, notice: String? = null,
) {
    val hired = GardenPayments.hired(player)
    val demo = !hired && player.gameMode == GameMode.CREATIVE
    val current = worker.status(player)
    val state = when {
        demo -> label("Проба в творческом режиме · Без полива", GREEN)
        hired -> label(if (current == null) "Садовник нанят · Выберите место" else "Садовник на участке", GREEN)
        !canBuyGardenService(player) -> label("Найм доступен в режиме выживания в мирах огорода.", GOLD)
        else -> priceLabel("Один садовник навсегда · $GARDENER_PRICE")
    }
    val screen = PaperDialogScreen(
        id = "garden.gardener", title = label("Садовник", GREEN), columns = 2,
        body = listOfNotNull(
            notice?.let { PaperDialogBody(label(it, GOLD), 300) },
            PaperDialogBody(state, 300),
            current?.let { PaperDialogBody(label(it), 300) },
            info(
                "Встаньте среди грядок. В радиусе 5 блоков",
                "садовник польёт самую сухую посадку.",
                "Сначала он поливает раз в 30 секунд,",
                "через полчаса — раз в 90 секунд.",
                "Нажмите на него, чтобы подбодрить.",
            ),
            PaperDialogBody(label("Работает, пока вы в этом мире и участок загружен. Перенос бесплатный."), 300),
        ),
        buttons = buildList {
            if (hired || demo) {
                add(button("place", if (current == null) "Поставить здесь" else "Позвать сюда",
                    "Центр участка будет у ваших ног", close = true) {
                    if (worker.place(player)) player.sendActionBar(label("Садовник на месте · Радиус 5 блоков", GREEN))
                })
                if (current != null) add(button("dismiss", "Отпустить", "Остановить полив до нового вызова", GOLD) {
                    worker.dismiss(player)
                    gardenerBook(player, dialogs, worker, "Садовник отдыхает.")
                })
            } else if (canBuyGardenService(player)) add(button("hire", "Нанять ›", "Посмотреть условия найма", GOLD) {
                purchase(player, dialogs, null)
            })
        },
    )
    dialogs.openInFlow(player, screen, { gardenerBook(player, dialogs, worker) }, {}, closeOnEscape(player))
}

internal fun buyStation(player: Player, dialogs: PaperDialogRuntime, station: GardenFixture) =
    purchase(player, dialogs, station)

private fun purchase(
    player: Player, dialogs: PaperDialogRuntime, station: GardenFixture?, error: String? = null,
) {
    val price = station?.price ?: GARDENER_PRICE
    val title = station?.title ?: "Найм садовника"
    val intro = when (station) {
        null -> info("Один садовник для вашей фермы.", "Платите один раз. Перенос бесплатный.")
        is BrewStation -> info(
            "В инвентаре появится один модуль.",
            if (station == BrewStation.COUNTER) "В углу столешница повернётся сама."
            else "Ставьте тумбы бок к боку на одном уровне.",
            if (station == BrewStation.COUNTER) "Мойка и полки — бесплатно."
            else "Навесную мебель можно выбрать бесплатно.",
        )
        is KitchenStation -> info("Один предмет мебели появится в инвентаре.", "Поставьте его там, где можете строить.")
    }
    var confirmed = false
    val screen = PaperDialogScreen(
        id = if (station == null) "garden.hire" else "garden.purchase", title = label(title, GOLD),
        body = listOfNotNull(error?.let { PaperDialogBody(label(it, RED), 300) }, intro,
            if (station is BrewStation && error == null) {
                val use = fittingsGesture.append(Component.newline()).append(label("Внизу — оформление, на столешнице — осмотр."))
                PaperDialogBody(if (station == BrewStation.COUNTER) use.append(Component.newline())
                    .append(GardenWaterCan.RMB).append(label(" Пустой рукой по мойке — включить воду.")) else use, 300)
            } else null,
            PaperDialogBody(priceLabel("К оплате · $price"), 300)),
        columns = 2, buttons = listOf(
            PaperDialogButton(PaperDialogActionId.of("pay"),
                KitchenIcon.ACCEPT.label(label("Оплатить", GREEN), suffix = priceLabel(price.toString())),
                label("Списать $price монет один раз"), 149) {
                if (confirmed) return@PaperDialogButton
                confirmed = true
                val failure = if (station == null) GardenPayments.hire(player) else GardenPayments.buy(player, station)
                when {
                    failure != null -> purchase(player, dialogs, station, failure)
                    else -> {
                        player.playSound(player.location, Sound.ENTITY_ITEM_PICKUP, .65f, 1.1f)
                        val receipt = if (station == null) "Садовник нанят" else "$title в инвентаре"
                        player.sendMessage(label(receipt, GREEN).append(priceLabel(" · −$price")))
                        dialogs.back(player)
                    }
                }
            },
            PaperDialogButton(PaperDialogActionId.of("cancel"), KitchenIcon.CANCEL.label(label("Отмена", 0xFFFFFF)),
                label("Вернуться без оплаты"), 149) { dialogs.back(player) },
        ),
    )
    dialogs.openInFlow(player, screen, null, {}, closeOnEscape(player))
}

internal fun confirmTrophy(
    player: Player, dialogs: PaperDialogRuntime, ingredient: KitchenIngredient, accept: () -> Unit,
) {
    val mm = checkNotNull(ingredient.trophyMm)
    val length = if (mm % 10 == 0) "${mm / 10}" else "${mm / 10},${mm % 10}"
    dialogs.beginFlow(player)
    val screen = PaperDialogScreen(
        id = "garden.trophy", title = label("Трофейный улов", GOLD), columns = 2,
        body = listOf(
            PaperDialogBody(label("${kitchenLabel(ingredient.id)} · $length см", GOLD), 300),
            info("Когда начнётся готовка, трофей исчезнет.", "До этого рыба останется у вас."),
        ),
        buttons = listOf(
            button("keep", "Сохранить рыбу", "Оставить трофей в инвентаре", close = true) {},
            button("use", "В блюдо", "Выбрать именно эту рыбу", GOLD, close = true, action = accept),
        ),
    )
    dialogs.openInFlow(player, screen, null, {}, closeOnEscape(player))
}
