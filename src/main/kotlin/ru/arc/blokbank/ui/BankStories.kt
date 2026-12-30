package ru.arc.blokbank.ui

import net.kyori.adventure.text.Component
import ru.arc.blokbank.BankCommand
import ru.arc.blokbank.BankDepositView
import ru.arc.blokbank.BankView
import ru.arc.paper.menu.PaperDialogScreen

/** Only a reply index leaves a scene. A prank can never construct a payment. */
internal enum class BankStory(
    val title: String, val speaker: String, val line: String, val replies: List<Pair<String, String>>,
) {
    CHECK("Проверка по 115-ФЗ", "Кассир",
        "Откуда у вас столько монет? Для отчёта хватит пары слов.",
        listOf(
            "Продал урожай" to "Записала «овощи». Какой всё-таки доходный кабачок.",
            "Накопал в шахте" to "Вижу. У вас даже мелочь в угольной пыли.",
            "Бабушка подарила" to "Велела напомнить вам про шапку. Напоминаю.",
            "Кот принёс" to "Наш сотрудник! У него премия рыбой.",
        )),
    CARD("Банкомат зажевал карту", "Банкомат",
        "Хрум. Простите, я с утра на одной бумаге.",
        listOf(
            "Предложить печенье" to "Карта выехала целой. На чеке напечатано «Спасибо за завтрак».",
            "Позвать механика" to "Механик достал карту и полбатона. «Опять кто-то кормит автомат».",
            "Попросить вежливо" to "«Волшебное слово принято». Банкомат вернул карту и покраснел.",
        )),
    MISTAKE("Ошибочный перевод", "Сообщение от незнакомца",
        "Ой, я вам случайно всё перевёл. Верните, пожалуйста!",
        listOf(
            "Сверить выписку" to "Такого перевода нет. Незнакомец уже пишет соседнему фонарю.",
            "Передать кассиру" to "«Третий раз за смену. А вчера он путал нас с почтой».",
            "Что именно перевели?" to "«Меню таверны. С гномьего». Кажется, вы оба ошиблись адресом.",
        )),
}

internal fun BankLayout.inspection(
    view: BankView, term: BankDepositView, submit: (BankCommand.Explain) -> Unit,
): PaperDialogScreen {
    val selected = text("Вклад №${view.numberOf(term)}  ", TIME).append(text(term.plan.title, WHITE))
        .append(text("   ")).append(coins(term.payoutMinor))
    return story(BankStory.CHECK, selected.appendNewline().append(text(waitUntil(term.checkUntil), TIME))) { index ->
        submit(BankCommand.Explain(view.revision, term.id, index))
    }
}

internal fun BankLayout.story(
    scene: BankStory, hint: Component? = null, answer: (Int) -> Unit,
): PaperDialogScreen = screen(
    if (scene == BankStory.CHECK) "close" else "story", scene.title,
    buildList {
        add(panel(text(scene.speaker, GOLD), text("— " + scene.line)))
        if (hint != null) add(prose(hint))
    },
    scene.replies.mapIndexed { index, (caption, _) ->
        button("answer_$index", text(caption, WHITE), 0x10A006, 218) { answer(index) }
    }
)

internal fun BankLayout.demo(result: String?, call: () -> Unit, choose: (BankStory) -> Unit): PaperDialogScreen = screen(
    "demo", "Сценки БлокБанка",
    listOfNotNull(result?.let { panel(text(it)) }, prose(text("Репетиция. Монеты и вклады не изменятся.", TIME))),
    BankStory.entries.map { scene ->
        button("scene_${scene.name.lowercase()}", text(scene.title + " ›", WHITE), 0xF9073, 224) { choose(scene) }
    } + button("scene_call", text("Звонок из банка ›", WHITE), 0x10A006, 224) { call() }
)
