package ru.arc.blokbank.ui

import ru.arc.blokbank.BankEvent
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
            "Бабушка подарила" to "Она уже звонила. Просила напомнить про шапку.",
            "Кот принёс" to "Наш сотрудник! У него премия рыбой.",
        )),
    CALL("Входящий звонок", "Незнакомый голос",
        "Служба безопасности БлокБанка. Вы заказывали вагон картошки?",
        listOf(
            "Нет. А что случилось?" to "",
            "Да. Где мой вагон?" to "«Так… А этого в сценарии нет». В трубке зашуршали листы. Гудки.",
            "Положить трубку" to "Кассир кивает. «Правильно. У нас даже телефона нет».",
        )),
    CALLER("Входящий звонок", "Незнакомый голос",
        "Тогда срочно спрячьте вклад в безопасный сундук. Я посторожу!",
        listOf(
            "Сундук уже у дракона" to "«Тогда пусть дракон перезвонит». Собеседник первым кладёт трубку.",
            "Позвать кассира" to "Кассир берёт трубку. «Гриша, у тебя опять смена на картошке?» Гудки.",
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
    ;

    fun next(index: Int): BankStory? = if (this == CALL && index == 0) CALLER else null

    companion object {
        fun from(event: BankEvent) = when (event) {
            BankEvent.CALL -> CALL
            BankEvent.CARD -> CARD
            BankEvent.MISTAKE -> MISTAKE
        }
    }
}

internal fun BankLayout.story(
    scene: BankStory, hint: String?, answer: (Int) -> Unit,
): PaperDialogScreen = screen(
    if (scene == BankStory.CHECK) "close" else "story", scene.title,
    buildList {
        add(panel(text(scene.speaker, GOLD), text("— " + scene.line)))
        if (hint != null) add(prose(text(hint, TIME)))
    },
    scene.replies.mapIndexed { index, (caption, _) ->
        button("answer_$index", text(caption, WHITE), 0x10A006, 218) { answer(index) }
    }
)

internal fun BankLayout.demo(result: String?, choose: (BankStory) -> Unit): PaperDialogScreen = screen(
    "demo", "Сценки БлокБанка",
    listOfNotNull(result?.let { panel(text(it)) }, prose(text("Репетиция. Монеты и вклад не изменятся.", TIME))),
    (listOf(BankStory.CHECK) + BankEvent.entries.map(BankStory::from)).map { scene ->
        button("scene_${scene.name.lowercase()}", text(scene.title + " ›", WHITE), 0xF9073, 224) { choose(scene) }
    }
)
