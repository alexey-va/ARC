package ru.arc.staffspells

internal data class StaffHotkeyDescription(
    val qName: String, val qDescription: String,
    val fName: String, val fDescription: String,
    val qCooldown: Int, val fCooldown: Int,
)

internal val staffHotkeyDescriptions = mapOf(
    StaffSpell.CHAIN to StaffHotkeyDescription("Шаровая молния", "Ведите шар взглядом. Ещё раз — взрыв", "Искровой скачок", "Телепорт вперёд до 10 блоков", 160, 80),
    StaffSpell.MARK to StaffHotkeyDescription("Гравитационная привязь", "Разрыв привязи ранит врага", "Шаг в разлом", "Телепорт вперёд до 12 блоков", 180, 100),
    StaffSpell.FROST to StaffHotkeyDescription("Ледяные оковы", "Сковать замедленных вами на 1 с", "Ледяное скольжение", "Скольжение вперёд по земле", 160, 80),
    StaffSpell.LANCE to StaffHotkeyDescription("Солнечный гвоздь", "Пригвоздить врага к стене", "Солнечный отскок", "Отскок назад с опорой на копьё", 160, 90),
    StaffSpell.EMBER to StaffHotkeyDescription("Пепельный след", "Оставьте след. Ещё раз — поджечь", "Реактивный взлёт", "Огненный отскок назад и вверх", 180, 100),
    StaffSpell.NOVA to StaffHotkeyDescription("Живое семя", "Ловушка оплетает врага корнями", "Терновая плеть", "Притянуться к видимой опоре", 180, 90),
    StaffSpell.ICICLE to StaffHotkeyDescription("Кристальный всплеск", "Сковать врагов вокруг на 1,2 с", "Ледяная ступень", "Прыжок по ледяным ступеням", 160, 90),
    StaffSpell.FAULT to StaffHotkeyDescription("Обсидиановая преграда", "Стена от магии. Ещё раз — расколоть", "Каменный таран", "Каменный рывок вперёд", 200, 100),
    StaffSpell.LUNAR to StaffHotkeyDescription("Возвратный серп", "Серп летит туда и обратно", "Лунная поступь", "Телепорт вперёд до 8 блоков", 160, 80),
    StaffSpell.GALE to StaffHotkeyDescription("Око урагана", "Ураган бьёт и поднимает врагов", "Попутный ветер", "Парение в направлении взгляда", 600, 100),
    StaffSpell.TIDE to StaffHotkeyDescription("Водяной плен", "Водяной плен до первого удара", "Прибой", "Рывок вперёд на волне", 200, 100),
    StaffSpell.REQUIEM to StaffHotkeyDescription("Час расплаты", "Переверните часы. Ещё раз — удар", "Шаг за грань", "Телепорт вперёд до 9 блоков", 180, 100),
    StaffSpell.PRISM to StaffHotkeyDescription("Режущие грани", "Грани ранят и замедляют на 2 с", "Преломление", "Управляемый рывок вперёд", 180, 80),
    StaffSpell.NECROMANCER to StaffHotkeyDescription("Погребальный приказ", "Залп по цели. Без цели — сбор отряда", "Призрачный переход", "Телепорт вперёд до 11 блоков", 400, 120),
    StaffSpell.GRAVITY to StaffHotkeyDescription("Подвешивание", "Поднять врага. Ещё раз — бросить", "Невесомый прыжок", "Высокий прыжок вперёд", 200, 110),
    StaffSpell.OSSUARY to StaffHotkeyDescription("Костяная челюсть", "Костяной капкан на пути врага", "Костяной прорыв", "Рывок на костяном гребне", 180, 100),
)
