# Команды ARC Plugin

Полный справочник команд `/arc` и `/x`. Все команды и сообщения настраиваются в `config/commands.yml`.

---

## 📋 Оглавление

- [Быстрый старт](#быстрый-старт)
- [Справка](#arc-help)
- [Покупка из магазина](#arc-buy--buy)
- [Доска контрактов](#arc-contracts--arc-заказы)
- [Ревизорская проба](#arc-investigation)
- [Охота на сокровища](#arc-hunt)
- [Пулы наград](#arc-treasures)
- [Пулы локаций](#arc-locationpool)
- [Elite Loot](#arc-eliteloot)
- [Администрирование](#администрирование)
- [GUI команды](#gui-команды)
- [Другие команды](#другие-команды)
- [Радио](#arc-radio)
- [Кросс-серверные команды](#команда-x)
- [Конфигурация](#конфигурация)
- [Права доступа](#права-доступа)

---

## Быстрый старт

С правом `arc.test` команда `/arc bladetest` выдаёт себе пять пробных клинков 20-го уровня.
Освободите пять ячеек основного инвентаря. Если места мало, выдача отменится целиком.

- `/arc bladetest dragon` выдаёт один клинок «Нефритовый дракон».
- `/arc bladetest wolf 60 Ник` выдаёт «Грозового волка» 60-го уровня игроку на этом сервере.
- Вместо стиля можно выбрать `all`. Доступные стили — `rift`, `phoenix`, `lotus`, `wolf`, `dragon`.
- Уровень от 20 до максимума EliteMobs. Если уровень пропущен, можно сразу указать ник.
  Для числового ника сначала укажите уровень. Из консоли обязательно укажите получателя.
- Меч привязан к получателю. Для уровня выше 20 требуется соответствующий навык мечей.
  Команда не повышает навыки. Q запускает приём, три заряженных попадания по элите
  усиливают следующий Q. Нажмите F перед ударом и ответьте ЛКМ по тому же врагу.


Для пробы всех 16 посохов: `/arc stafftest [all|chain|mark|frost|lance|ember|nova|icicle|fault|lunar|gale|tide|requiem|prism|necromancer|gravity|ossuary] [игрок]`.
Без аргументов команда выдаёт весь набор, как и `/arc stafftest all`.
Выдача требует существующее право `arc.test` и 16 свободных слотов для полного набора; при нехватке места предметы не выдаются частично.
Подробности и ограничения:
[`docs/staff-spells.md`](../../../../../../../docs/staff-spells.md).

```bash
# Показать справку по всем командам
/arc help

# Справка по конкретной команде
/arc help hunt

# Посмотреть рецепты мебели и тканей
/arc furniture recipes

# Открыть книгу сборочного верстака с правом `arc.furniture.admin`
/arc furniture bench

# Посмотреть статус охоты
/arc hunt

# Принудительно запустить ambient-цикл NPC для проверки
/arc npccycle forge-yar

# Запустить пресет охоты
/arc hunt start preset=spawn chests=12

# Добавить предмет в пул наград
/arc treasures common add

# Редактировать пул локаций
/arc locationpool my_pool

# Посмотреть ресурсные заказы Economy V2
/arc contracts
```

---

## Совместимость Survival после Denizen

| Команда | Действие | Право |
|---|---|---|
| `/arc interact <drink\|fountain\|well\|milk\|tea\|fish\|harvest\|rest> <player> [type]` | Декор, результаты и прежние кулдауны LuckPerms | `arc.system.interactions` |
| `/arc server <main\|etd> [player]` | Переход на Spawn или ETD; чужой игрок только с отдельным правом | Нет; `arc.switch-other` для чужого игрока |
| `/arc charges <player>` | Восстановить заряды CMI; при полных вернуть 50 000 монет за покупку | `arc.reset-charges` |
| `/arc claimblock give <player> [amount]` | Выдать многоразовый блок привата ARC | `arc.give-claim-block` |
| `/arc unbind` | Снять привязку EliteMobs с предмета в руке | `denizencommand.remove-soulbind` |

Для `drink` тип — `beer` или `wine`, для `harvest` — `corn` или `rice`.
Модули `decor-interactions` и `survival-gameplay` по умолчанию выключены;
включены только на Survival. `lands-ui.command-shortcuts.enabled` направляет
`/wand`, `//wand`, `/rg`, `/&fswand` в существующее меню приватов, кроме игроков
с `arc.wand-bypass`; `/home set` вызывает `/sethome` HuskHomes.
Старые внешние вызовы мебели и магазина сохраняются через алиасы в серверном
`commands.yml`: `arcsystem`, `main`, `etd`, `reset-charges`, `give-claim-block`,
`remove-soulbind`. Новых отдельных команд в `plugin.yml` нет.

## Перенос игрока

В локальной серверной консоли выполните `arc playertransfer preview <старый-uuid> <новый-uuid>`.
Команда сравнивает права LuckPerms, последние сохранённые снимки HuskSync, дома
HuskHomes, земли Lands и кеш счетов Vault и tokens на этом сервере. Для полного
списка земель запустите её на сервере Lands.

Возьмите оба UUID из проверенного источника идентификации. Перед изменениями
проверьте подключение аккаунтов ко всей сети и сделайте резервные снимки.
Сводка только читает данные. При недоступности одного плагина проверяйте его
отдельно, а незавершённое сохранение сверяйте с владельцем хранилища.

## /arc help

Показывает список всех доступных команд с описаниями.

| Параметр  | Значение            |
|-----------|---------------------|
| **Право** | Нет (доступно всем) |

### Использование

```bash
/arc help              # список всех команд
/arc help rtp          # открыть нативный выбор мира для обычного RTP
/arc help travel       # дома, миры, варпы и возврат
/arc help homes        # свои дома, создание и управление доступом
/arc help phomes       # поиск публичных домов и посещение
/arc help hunt         # подробная справка по hunt
/arc help treasures    # подробная справка по treasures
```

### Особенности

- Кликабельные команды для вставки в чат
- Показывает только команды, на которые у вас есть права
- Для каждой команды показывает: описание, синтаксис, права, алиасы

---

## /arc buy / /buy

Покупает через EconomyShopGUI ровно указанное количество товара. Операция атомарная: если не хватает денег,
места, остатка или нарушен лимит товара, частичной покупки и списания не будет.

| Параметр         | Значение                  |
|------------------|---------------------------|
| **Право**        | Нет (доступно всем)       |
| **Только игрок** | Да                        |
| **Максимум**     | 2304 за одну команду      |

```bash
/buy Blocks TNT 64
/buy Blocks 12 64
/arc buy Redstone pages.page1.items.1 128
```

Раздел и товар дополняются клавишей Tab. Для обычных товаров предлагается понятное имя материала, а для
повторяющихся или кастомных товаров — короткий уникальный ID. Полный внутренний путь также поддерживается.
В результате покупки игрок видит русское название материала из `plugins/ARC/lang.json`, а не внутренний путь магазина.
Команда использует нативные проверки EconomyShopGUI:
права на раздел и товар, требования, минимумы/максимумы, склад, баланс и свободное место в инвентаре.

---

## /arc contracts / /arc заказы

Без аргументов игрок сначала выбирает источник: «Банк», «Кузница»,
«Гильдия», «Ресторан» или общий список. В каталоге остаются только заказы,
которые уже принимают ресурсы; будущие, закрытые и исчерпанные позиции скрыты.
Недельный приём заканчивается после воскресенья: новое окно начинается ровно
в понедельник в 00:00 по часовому поясу `Europe/Moscow`.
Просмотр условий доступен без ресурсов и вне спавна; NPC открывают сразу
свой каталог через `open <группа>`. `status` сохраняет
публичную текстовую сводку, а консоль без аргументов получает именно её.
Сдача по-прежнему требует клика по настроенному NPC и нахождения рядом с ним:
просмотр другой вкладки не выдаёт разрешение и не сбрасывает разрешение своей.

Команда `/arc contracts hand` показывает открытые заказы на предмет
в основной руке. Предмет остаётся у игрока. На спавне ПКМ по Матео открывает
приём продуктов, а Shift + ПКМ позволяет выйти на смену официанта.

В карточке есть выбор минимальной партии, стака (с учётом размера стака
предмета и доступных границ) и максимума. Итоговая сумма рассчитывается за
партию, вне приёмщика это предварительный расчёт. Успешная сдача показывает
реальный результат, личный вклад, остаток и следующую подходящую позицию.
Один заказ можно отслеживать как цель сбора; это не резерв и не обещание цены.
Обновление книги не гарантирует повтор того же ресурса.

Обычные заказы принимают ванильные предметы без дополнительных данных.
У Матео «Урожай с грядок» принимает плоды CustomCrops, а «Улов со спавна»
принимает подлинный улов со спавна, в том числе выданный раньше.
Трофеи с Выживания и декоративные копии для сдачи не подходят.
Перед удалением предметов, выплатой и возвратом intent долговечно
фиксируется в journal, quantity/budget резервируются вместе, а RedisEconomy
balance сверяется в точных minor units. Неоднозначный результат не повторяется
автоматически и уходит в ручную сверку.

```bash
/arc contracts
/arc contracts hand
/arc contracts status
/arc contracts open forge_orders
```

## /arc auctionpedestal

`/arc auctionpedestal add` ставит витрину аукциона на верхнюю поверхность
твёрдого блока под прицелом (до 6 блоков, в постоянно загруженной области
спавна Origin). Право `arc.origin.auction.admin` по умолчанию доступно OP.
ПКМ администратора по витрине открывает native dialog с текущим лотом и
удалением через подтверждение. Удаляется только витрина, сам лот сохраняется.
Обычный игрок открывает лот напрямую; предмет дела расследования в руке
имеет приоритет над нажатием по витрине.

Полный список, в том числе пустой, хранится в runtime-файле
`plugins/ARC/data/auction-showcase-pedestals.json`. Его отсутствие означает
стартовый список из `origin-spawn.yml`; этот data-файл не разворачивают из Git.

## /arc investigation

Внутренняя команда шести NPC бюро расследований в Origin. Фома открывает
оплачиваемое расследование, а Ставр, Прохор, Гордей, Агата и Тихон добавляют
в него свои показания. ARC проверяет точный мир и расстояние до NPC;
деньги, таймер, перерыв и сгенерированное дело сохраняются в durable journal.

```bash
/arc investigation open
/arc investigation clue stavr
/arc investigation clue prokhor
/arc investigation clue gordey
/arc investigation clue agata
/arc investigation clue tikhon
/arc investigation verdict amount
/arc investigation verdict seal
/arc investigation verdict cargo
/arc investigation verdict duplicate
/arc investigation verdict clean
```

---

## /arc hunt

Управление охотой на сокровища. Охота создаёт сундуки в случайных локациях из пула, игроки находят и открывают их для
получения наград. Аргументы запуска задаются только как `key=value` и могут идти в любом порядке. Позиционные значения
`daily`, `custom`, а также отдельные `generate` и `here` не поддерживаются; генерация задаётся как `generate=true center=here`
или через именованные координаты. Старые ключи `pool=` и `loot=` заменены на `locations=` и `rewards=`.

| Параметр         | Значение            |
|------------------|---------------------|
| **Право**        | `arc.treasure.hunt.admin` |
| **Только игрок** | Нет                 |

### Базовые команды

| Команда            | Описание                                        |
|--------------------|-------------------------------------------------|
| `/arc hunt`        | Показать статус: активные охоты, доступные типы |
| `/arc hunt status` | То же самое                                     |
| `/arc hunt types`  | Список доступных пресетов, пулов и видов сундуков |

### Запуск охоты

```bash
# Пресет; число сундуков указывается всегда
/arc hunt start preset=spawn chests=12
/arc hunt start preset=easter chests=18

# Своя охота по сохранённому пулу локаций
/arc hunt start locations=forest_pool chests=12 chest=vanilla rewards=spawn_hunt

# Генерация около игрока (только игрок может использовать center=here)
/arc hunt start generate=true center=here radius=80 chests=12 chest=easter rewards=spawn_hunt

# Генерация вокруг явных координат
/arc hunt start generate=true world=rc_origin_spawn x=0 y=71 z=0 radius=80 chests=12 chest=easter rewards=spawn_hunt

# Генерация для пресета сохраняет его объявления, эффекты и TTL
/arc hunt start preset=easter generate=true center=here radius=80 chests=12

# Переопределить у пресета пул точек, вид сундука и пул наград
/arc hunt start preset=easter locations=forest_pool chests=18 chest=halloween rewards=spawn_hunt
```

`chests=` обязательно указывается для каждого запуска и задаёт количество для выбранного пресета. Для `preset=`
можно также указать `locations=`, `chest=` и `rewards=`; с `generate=true` укажите центр и радиус, не добавляя `locations=`.
Сгенерированная охота сохраняет настройки пресета, включая эффекты, объявления, босс-бар и срок жизни. Без пресета нужен либо полный набор
`locations=`, `chests=`, `chest=`, `rewards=`, либо `generate=true` с `center=here` или с `world=`, `x=`, `y=`, `z=`,
а также `radius=`, `chests=`, `chest=` и `rewards=`.

`locations=` — пул точек из `/arc locationpool`; `rewards=` — пул наград из `/arc treasures`; `chest=` — настроенный
alias внешнего вида сундука либо `vanilla`; `chests=` — положительное количество сундуков. `replace=true|false`
управляет заменой охоты в том же пуле локаций. Tab подсказывает реальные пресеты, сохранённые пулы, пулы наград и
настроенные aliases. Для известного пула подсказки количества не превышают его размер; вручную введённое значение
не получает нового лимита.

### Остановка охоты

```bash
/arc hunt stop locations=forest_pool
/arc hunt stopall       # остановить ВСЕ активные охоты
```

`stop` принимает только `locations=<active_location_pool>` из активной охоты. `status`, `types` и `stopall` не принимают
дополнительных аргументов. При ошибке команда указывает на `/arc hunt types`.

### Типы охот

Типы настраиваются в `treasure-hunt.yml`:

```yaml
treasure-hunt-types:
  daily:
    location-pool-id: "forest_spawns"
    chest-types:
      common:
        type: VANILLA  # или IA для ItemsAdder
        treasure-pool-id: "common_loot"
        weight: 10
      rare:
        type: IA
        ia-namespace-id: "golden_chest"
        treasure-pool-id: "rare_loot"
        weight: 1
```

---

## /arc treasures

Управление пулами наград. Пулы содержат предметы с весами для случайной выдачи.

| Параметр         | Значение                     |
|------------------|------------------------------|
| **Право**        | `arc.treasure.pool.admin`        |
| **Только игрок** | Нет (GUI только для игроков) |

### Базовые команды

| Команда                      | Описание                                               |
|------------------------------|--------------------------------------------------------|
| `/arc treasures`             | Открыть GUI со всеми пулами (игрок) / список (консоль) |
| `/arc treasures list`        | Список пулов с количеством предметов                   |
| `/arc treasures reload`      | Перезагрузить все пулы из файлов                       |
| `/arc treasures <pool>`      | Открыть GUI пула / показать info                       |
| `/arc treasures <pool> info` | Информация о пуле                                      |

### Добавление предметов

```bash
# Из руки (самый простой способ)
/arc treasures common add
/arc treasures common add -weight:5        # установить вес
/arc treasures common add -weight:5 -quantity:3  # вес и количество

# Добавить как addhand (полная форма)
/arc treasures common addhand -weight:5

# Из сундука (смотрите на сундук)
/arc treasures common addchest              # все предметы из сундука
/arc treasures common addchest -weight:2    # с весом 2

# Вложенный пул (sub-pool)
/arc treasures epic addsubpool legendary
/arc treasures epic addsubpool legendary -weight:1
```

### Флаги

| Флаг          | Описание                           | Пример        |
|---------------|------------------------------------|---------------|
| `-weight:N`   | Вес предмета (по умолчанию 1)      | `-weight:5`   |
| `-quantity:N` | Количество (по умолчанию из стака) | `-quantity:3` |

### Выдача награды

```bash
/arc treasures common give        # выдать себе
/arc treasures common give Steve  # выдать игроку Steve
```

---

## /arc pouch

Выдаёт большой YAML-мешочек. Один мешочек может гарантированно прокрутить
несколько treasure-пулов несколько раз и дополнительно проверить шанс-бонусы.

| Параметр         | Значение      |
|------------------|---------------|
| **Право**        | `arc.pouch.give`   |
| **Только игрок** | Нет           |

```bash
/arc pouch list
/arc pouch Steve supplies
/arc pouch Steve royal 3
```

Каталог находится в `plugins/ARC/modules/pouches.yml`. Дизайн предмета использует
ItemSpec (`material`, `display`, `lore`, `customModelData`, `glowing`, enchants и
скалярный `customData`). `arc:pouch_id` ARC добавляет автоматически.

```yaml
pouches:
  supplies:
    item:
      material: BUNDLE
      display: '<gold><bold>Мешочек припасов'
      glowing: true
    rewards:
      - { pool: vanilla_food, rolls: 3-5 }
      - { pool: vanilla_exploration, rolls: 1 }
      - { pool: smallmoney, rolls: 1, chance: 35% }
```

У каждого мешочка должен быть хотя бы один гарантированный источник (`chance`
не задан или равен `100%`). Общий максимум — 64 прокрутки за одно открытие.

---

## /arc locationpool

Управление пулами локаций. Пулы хранят точки спауна для охот, мобов и других систем.

| Параметр         | Значение            |
|------------------|---------------------|
| **Право**        | `arc.location.pool.admin` |
| **Только игрок** | Да                  |

### Базовые команды

| Команда                           | Описание                                         |
|-----------------------------------|--------------------------------------------------|
| `/arc locationpool`               | Показать статус: редактируемый пул, список пулов |
| `/arc locationpool list`          | Список всех пулов с размерами                    |
| `/arc locationpool <pool>`        | Начать/остановить редактирование пула            |
| `/arc locationpool delete <pool>` | Удалить пул                                      |

### Редактирование пула

```bash
# 1. Начать редактирование (получите блоки)
/arc locationpool my_pool

# 2. Редактирование:
#    - ЛКМ Золотым блоком → добавить локацию
#    - ЛКМ Красным блоком → удалить ближайшую локацию

# 3. Остановить редактирование
/arc locationpool my_pool  # повторная команда останавливает

# Переключиться на другой пул
/arc locationpool other_pool  # автоматически остановит текущий и начнёт новый
```

---

## /arc eliteloot

Управление Elite Loot (декоративные предметы).

| Параметр         | Значение        |
|------------------|-----------------|
| **Право**        | `arc.elite.loot.admin` |
| **Только игрок** | Да              |

### Использование

```bash
/arc eliteloot list     # список всех декоративных предметов
/arc eliteloot add      # добавить предмет из руки в пул
```

---

## Администрирование

`/arc admin` показывает готовность сервера, число игроков и доступные команды.
Сводка предназначена для локальной консоли и игроков с правом `arc.admin`.
Подсказки учитывают отдельные права на просмотр инвентаря, расписание и перезагрузку.

`/arc debug` доступна только в локальной консоли. Без аргументов показывает
состояние сервера и зависимостей. Раздел `modules` показывает время запуска,
перезагрузки и число ошибок каждого модуля. В `storage` видны подключения
SQL, Redis и состояние могил. Раздел `items` показывает обработку слотов
инвентаря, оформление чар и состояние автоматических лотов. На Спавне
`auctionRotation` показывает этап, `nextCheckMs` — время ближайшей проверки
в миллисекундах Unix, `lastListing` — номер последнего подтверждённого лота
с момента загрузки, `failure` — этап и тип последней ошибки.
В `world` видны состояние приватов, фильтры
игнорирования, команды миров и размещение структур. Для голограмм NPC
`createdLayers` считает созданные слои, `invalidatedLayers` — потерянные
после создания, `rejectedSpawns` — невалидные сразу при создании.
Перечень зависит от активного профиля сервера.

В `/arc debug world` счётчик `occupiedChunks` учитывает точки, принятые
обработчиком размещения. Вставка построек завершается позже. Для
BetterStructures 2.7.17 строка `BetterStructuresQueues` показывает очередь
вставки `pasteQueue`, текущую операцию `activePasteOperation`, режим
`isDistributedPasting` и наличие задачи `activePasteTask`. При 256 и более
заявках выводится `pasteQueue>=256`. Поля `terrainScanJobs`,
`synchronousRequests` и `deferredNewChunks` показывают задания проверки
местности, синхронные запросы и отложенные чанки. При несовместимой версии
выводится `unavailable`. Пустая очередь в одном снимке не подтверждает
завершение всех этапов генерации.


### /arc furniture bench

Открывает игроку с правом `arc.furniture.admin` книгу сборочного верстака.
Чтобы начать сборку, подойдите к самому верстаку. В творческом режиме
с отдельным правом `arc.items.catalog.give` можно получить предмет по ПКМ
на чертеже. Команда `/arc furniture recipes` по-прежнему открывает
рецепты только для просмотра, в том числе администраторам.

### /arc commandhide

Быстро выдаёт или снимает у точного онлайн-игрока постоянный прямой
`arc.command.hide.bypass`. Изменение сохраняется через LuckPerms по UUID и
сразу обновляет список и tab-complete команд игрока.

| Параметр  | Значение                 |
|-----------|--------------------------|
| **Право** | `arc.command.hide.admin` |

```bash
/arc commandhide allow Steve     # открыть все команды
/arc commandhide restrict Steve  # вернуть настроенные ограничения
/arc commandhide status Steve    # показать источник полного доступа
```

`restrict` удаляет только прямую выдачу этой команды. Если bypass остаётся от
группы, OP или другого контекстного/временного права, ARC не удаляет его молча,
а сообщает администратору, что полный доступ всё ещё действует.
Собственная выдача ARC помечается meta-маркером в LuckPerms. Чужие прямые
выдачи и запреты команда не перезаписывает: `status` показывает внешний
источник, а `allow`/`restrict` возвращают безопасный конфликт.

### /arc reload

Перезагрузка всей конфигурации плагина.

| Параметр  | Значение    |
|-----------|-------------|
| **Право** | `arc.admin` |

```bash
/arc reload   # показывает время выполнения
```

### /arc repo

Управление Redis репозиториями.

| Параметр  | Значение    |
|-----------|-------------|
| **Право** | `arc.admin` |

```bash
/arc repo          # статус и размеры
/arc repo status   # подробный статус
/arc repo save     # принудительно сохранить все
/arc repo size     # размеры репозиториев в байтах
```

### /arc logger

Управление уровнем логирования в рантайме.

| Параметр  | Значение    |
|-----------|-------------|
| **Право** | `arc.admin` |

```bash
/arc logger         # показать текущий уровень
/arc logger DEBUG   # все сообщения (для отладки)
/arc logger INFO    # стандартный уровень
/arc logger WARN    # только предупреждения и ошибки
/arc logger ERROR   # только ошибки
```

### /arc audit

Просмотр экономического аудита игроков.

| Параметр  | Значение    |
|-----------|-------------|
| **Право** | `arc.audit` |

```bash
/arc audit Steve          # аудит игрока (страница 1)
/arc audit Steve 2        # страница 2
/arc audit Steve 1 income # только доходы
/arc audit Steve clear    # очистить аудит игрока
/arc audit clearall       # очистить ВЕСЬ аудит (осторожно!)
```

**Доступные фильтры:**

- `all` - все записи
- `income` - только доходы
- `expense` - только расходы
- `shop` - магазины
- `job` - работы
- `pay` - переводы

### /arc emshop

Управление магазином EliteMobs.

| Параметр  | Значение    |
|-----------|-------------|
| **Право** | `arc.admin` |

```bash
/arc emshop reset           # сбросить магазин
/arc emshop Steve           # открыть gear магазин для игрока
/arc emshop Steve gear      # то же самое
/arc emshop Steve trinket   # открыть trinket магазин
```

### /arc jobsboosts

Управление бустами работ (Jobs Reborn).

| Параметр          | Значение         |
|-------------------|------------------|
| **Право**         | `arc.jobs.boost.use` |
| **Reset требует** | `arc.admin`      |

```bash
/arc jobsboosts             # открыть GUI для себя
/arc jobsboosts Steve       # открыть для игрока
/arc jobsboosts reset Steve # сбросить бусты игрока (требует arc.admin)
```

### /arc giveboost

Выдать буст Jobs Reborn игроку.

| Параметр  | Значение                  |
|-----------|---------------------------|
| **Право** | `arc.jobs.boost.give` |

```bash
/arc giveboost <player> <job|all> <multiplier> <type> <duration>

# Примеры:
/arc giveboost Steve Miner 1.5 EXP 1h      # 1.5x exp на 1 час для Miner
/arc giveboost Steve all 2.0 MONEY 1d      # 2x деньги на 1 день для всех работ
```

**Типы бустов:** `EXP`, `MONEY`, `POINTS`

**Длительности:** `1h`, `6h`, `12h`, `1d`, `3d`, `7d`, `30d`

### /arc respawnonrtp

Пометить следующий RTP игрока: после успешной случайной телепортации ARC
установит точку возрождения в месте приземления. Запись автоматически истекает
через 1 минуту.

| Параметр  | Значение          |
|-----------|-------------------|
| **Право** | `arc.rtp.respawn` |

```bash
/arc respawnonrtp Steve
```

### /arc firstrtp

Административный вход в нативный first-RTP flow. Публичной `/rtp` владеет
ProxyARC: после перехода игрока на survival он передаёт типизированный
`ruscrafting:rtp` plugin message в ARC. ARC хранит в
`data/rtp-players.json` UUID игроков, уже прошедших RTP, и отдельные списки по
мирам. При первом посещении мира выбирает BetterRTP или LeafRTP по `modules/misc.yml`;
при повторном возвращает на последнюю позицию MyWorlds или на спавн мира, если позиции нет.

```bash
/arc firstrtp Steve survival
```

Для повторного теста можно удалить UUID из всего реестра или только из
пер-мирового списка. Reset дополнительно требует `arc.admin` и принимает
закэшированное имя игрока либо UUID:

```bash
/arc firstrtp reset Steve
/arc firstrtp reset Steve survival
```

Полный reset удаляет глобальную отметку и все отметки миров. Reset конкретного
мира сохраняет глобальную отметку, поэтому повторяется RTP этого мира, но не
логика самого первого RTP аккаунта.

### /arc onboarding

Сбрасывает сохранённый продуктовый onboarding одного закэшированного игрока,
не меняя first-RTP, дома, инвентарь, права или другие данные игрока.

```text
/arc onboarding reset Steve
/arc onboarding reset 00000000-0000-0000-0000-000000000000
```

### /arc rtp

ARC отправляет запрос в ProxyARC для перехода на сервер Survival.
Доступные миры задают `rtp-respawn.allowed-worlds` и список ProxyARC.
Без аргументов `/arc rtp` выбирает `survival`, если он открыт, затем
`vanilla` или единственный оставшийся мир. При закрытом Iris доступны
`vanilla` и `mining`. Публичная команда `/rtp` на Survival сохраняет
текущий мир, если он разрешён. Первый обычный запрос в каждом мире проходит
через tracked first-RTP flow; после успешного completion все следующие обычные
запросы снова всегда запускают RTP. Флаг `--only-if-first` сохраняет поведение
порталов: RTP запускается только при первом посещении мира, а повторный вход
возвращает в этот мир без RTP. Пока first completion ожидается, новый first
запрос отклоняется; disconnect снимает pending marker для безопасного retry.
После межсерверного перехода ARC повторно накладывает портальную слепоту уже на
целевом backend.

```bash
/arc rtp
/arc rtp mining
/arc rtp vanilla
/arc rtp mining --only-if-first
```

---

## GUI команды

| Команда               | Право                  | Описание                       |
|-----------------------|------------------------|--------------------------------|
| `/blokbank`, `/arc blokbank` | `arc.board` | БлокБанк на Спавне. Вклад и выписка. Параметр `demo` открывает сценки без кошелька. |
| `/board`, `/arc board` | `arc.board` | Объявления, заказы и договоры. Оба варианта принимают все подкоманды ниже. |
| `/board new` | `arc.board` и любое из `arc.board.publish`, `arc.admin`, `group.admin` | Выбор шаблона и публикация с подтверждением цены |
| `/arc board mine`     | `arc.board`            | Свои объявления |
| `/arc board deals`    | `arc.board`            | Договоры, подписи, расчёты и история |
| `/arc board offer [ник]` | `arc.board`         | Предложить договор |
| `/arc board disputes` | `arc.board` и `arc.admin` | Решение чужих споров |
| `/arc board reports`  | `arc.board` и `arc.board.admin` | Разбор жалоб на объявления |
| `/arc baltop`         | `arc.balance.top`           | Таблица лидеров по балансу     |
| `/arc joinmessage`    | `arc.join.message.gui` | Настроить сообщение при входе  |
| `/arc quitmessage`    | `arc.join.message.gui` | Настроить сообщение при выходе |
| `/arc store [player]` | `arc.store`            | Открыть магазин игрока         |

`/arc store` не регистрируется как отдельная команда `/arcstore` и недоступна
на сервере parkour.

### Рюкзак

- `/backpack` — открыть слот снаряжения, выбор дизайна и улучшения.
- `/backpack open` — открыть сундук надетого рюкзака.
- `/backpack give` — выдать себе один пустой рюкзак I на 9 ячеек. Требуется право `arc.backpack.give` (по умолчанию у операторов). Если инвентарь полон, освободите ячейку и повторите команду.
- `/arc help hotkeys` — выбрать сочетания клавиш и назначить действия.

На серверах с включёнными рюкзаками игроки также могут использовать `/arc backpack`
и `/arc рюкзак` с теми же действиями и правами.

---

## Другие команды

### /arc test

Тестовые команды для разработки.

| Параметр  | Значение    |
|-----------|-------------|
| **Право** | `arc.admin` |

```bash
/arc test nbt           # показать NBT предмета в руке
/arc test leaf          # тест системы распада листвы
/arc test ploot         # тест персонального лута
/arc test blockdata     # показать данные блока
```

### /arc soundfollow

Воспроизвести звук для игрока.

| Параметр  | Значение           |
|-----------|--------------------|
| **Право** | `arc.sound.follow` |

```bash
/arc soundfollow Steve block.note_block.harp
/arc soundfollow Steve minecraft:entity.player.levelup
```

### /arc radio

Для прослушивания нужен клиентский мод Simple Voice Chat. Громкость музыки меняется отдельно от голосов в категории «Радио». `/arc radio status` показывает, что в эфире. Игрок может выключить радио для себя командой `/arc radio mute` и снова включить его через `/arc radio unmute`. Этот выбор действует до выхода с сервера.

На ферме ArcFarms музыка играет по кругу. Сначала звучит `valley_comes_alive.wav`, затем записи с префиксом `farm_` из каталога радио в порядке имён файлов. Чтобы задать порядок, назовите их `farm_01.wav`, `farm_02.wav` и так далее. Если запись одна, она повторяется.

Фон слышат только участники фермы с подключённым голосовым чатом. Во время налёта он выключается. Эфир ведущего имеет приоритет у его слушателей. Команда `/arc radio mute` отключает и фон фермы.

Ведущему требуется право `arc.radio.control`. У игрока с этим правом `/arc radio` открывает пульт. По умолчанию эфир услышит текущий сервер. В пульте можно выбрать другой сервер, конкретный мир, всю сеть или радиус вокруг себя. Для радиуса есть ползунок в блоках.

- Для прямого эфира выберите слушателей, вставьте прямую HTTPS-ссылку на MP3-поток и нажмите «Включить стрим». Нужен адрес самого потока на стандартном порту 443. Страницы сайтов, плейлисты M3U и HLS не поддерживаются. Звук передаётся по мере поступления, без записи в каталог.
- Чтобы добавить станцию в общее избранное, нажмите «Сохранить станцию», введите название и ссылку. Их увидят все ведущие. В разделе «Избранные станции» выберите станцию, проверьте охват и нажмите «Включить стрим». Сохранение и выбор сами по себе эфир не запускают. Удаление станции после подтверждения действует для всех ведущих.
- Чтобы сохранить файл MP3 или WAV и сразу запустить его, вставьте прямую HTTPS-ссылку на файл и нажмите «Включить файл». До завершения загрузки запуск можно отменить кнопкой или выходом из пульта. Для повторного эфира нажмите «Выбрать трек», выберите запись и нажмите «Включить трек».

При обрыве работающего стрима ARC сохраняет выбранный охват и повторяет подключение с паузой от 1 до 30 секунд. Кнопка «Обновить статус» показывает состояние эфира. Если станция с самого начала недоступна или вернула неподдерживаемый формат, проверьте ссылку и запустите её заново. На исходном сервере «Остановить эфир» отменяет и воспроизведение, и попытки подключения.

`/arc radio list` показывает каталог треков. В команде `/arc radio play` после трека укажите, кто его услышит.

| Пример | Кто услышит трек |
|---|---|
| `/arc radio play intro network` | Слушатели на всех серверах сети с включённым радио |
| `/arc radio play intro server survival` | Слушатели на `survival`. Без ID играет на текущем сервере |
| `/arc radio play intro world world_nether` | Слушатели в загруженном мире `world_nether` на текущем сервере. Игрок может опустить имя мира и выбрать свой мир |
| `/arc radio play intro radius 32` | Слушатели в пределах 32 блоков от ведущего. Команду выполняет игрок, радиус следует за ним |

Чтобы остановить эфир, выполните `/arc radio stop` на сервере, с которого запустили эфир. Из консоли доступны `status`, `list`, `stop` и запуск на `network`, `server` или `world` с явным именем мира.

На Spawn, Survival и Parkour каталог `plugins/ARC/radio-tracks` ссылается на общую папку `McFine/shared/arc-radio` через `../../../shared/arc-radio`. В ней хранятся треки и список избранного `stations.tsv`. Локальная папка без ссылки тоже поддерживается. Внутри каталога нужны обычные файлы. Используйте WAV PCM, моно, 48 кГц, 16 бит. Для трека `intro` файл должен называться `intro.wav`. В имени перед `.wav` допустимы от 1 до 64 латинских букв, цифр, дефисов и знаков подчёркивания. Регистр имеет значение. Каталог обновляется каждые 60 тиков (обычно 3 секунды). После добавления файла проверьте `/arc radio list` или заново откройте список треков.

В `plugins/ARC/modules/radio.yml` параметры `max-radius` и `volume-percent` задают предельный радиус эфира и исходную громкость музыки. Игрок может дополнительно отрегулировать громкость у себя в Simple Voice Chat.

---

## Команда /x

Кросс-серверное выполнение команд через Redis.

| Параметр  | Значение |
|-----------|----------|
| **Право** | `arc.x`  |

### Использование

```bash
/x [-параметры] <команда>
```

### Параметры

| Параметр    | Описание               | Пример                                       |
|-------------|------------------------|----------------------------------------------|
| `-servers:` | Серверы для выполнения | `-servers:lobby,survival` или `-servers:all` |
| `-player:`  | Имя целевого игрока    | `-player:Steve`                              |
| `-uuid:`    | UUID целевого игрока   | `-uuid:123e4567-...`                         |
| `-sender:`  | Кто выполняет команду  | `-sender:player` или `-sender:console`       |
| `-timeout:` | Таймаут в тиках        | `-timeout:200`                               |
| `-delay:`   | Задержка в тиках       | `-delay:40`                                  |

### Примеры

```bash
# Выполнить на всех серверах
/x -servers:all say Hello World!

# Выполнить для конкретного игрока (ждёт его появления)
/x -player:Steve -servers:all give %player_name% diamond 1

# Выполнить с задержкой
/x -delay:100 -player:Steve gamemode creative

# Выполнить от имени игрока
/x -sender:player -player:Steve spawn
```

---

## Конфигурация

Файл: `plugins/ARC/config/commands.yml`

### Структура команды

```yaml
commands:
  hunt:
    name: "hunt"                              # название команды
    permission: "arc.treasure.hunt.admin"           # право (пусто = для всех)
    description: "Управление охотой"          # описание для /arc help
    usage: "/arc hunt [status|types|start preset=<id> chests=<count> [locations=<pool>] [chest=<appearance>] [rewards=<pool>] [replace=true|false]|start preset=<id> generate=true center=here radius=<blocks> chests=<count> [chest=<appearance>] [rewards=<pool>]|start locations=<pool> chests=<count> chest=<appearance> rewards=<pool> [replace=true|false]|start generate=true center=here radius=<blocks> chests=<count> chest=<appearance> rewards=<pool> [replace=true|false]|stop locations=<active-pool>|stopall]"
    player-only: false                        # требуется ли игрок
    aliases: ["th", "охота"]                  # альтернативные названия
```

### Структура сообщений

```yaml
messages:
  common:
    no-permission: "<red>У вас нет прав!"
    player-only: "<red>Только для игроков!"
    player-not-found: "<red>Игрок %player% не найден!"
    
  hunt:
    started: "<green>Охота запущена!"
    stopped: "<gray>Охота остановлена"
    status-header: "<gold>═══ Охота на сокровища ═══"
```

### Примеры кастомизации

**Добавить алиасы:**

```yaml
commands:
  treasures:
    aliases: ["tr", "награды", "loot"]
```

**Кастомные цвета и градиенты:**

```yaml
messages:
  hunt:
    status-header: "<gradient:gold:yellow>⚔ Охота на сокровища ⚔</gradient>"
    started: "<green>✔ <white>Охота <gold>%type%</gold> запущена!"
```

**Отключить право (доступно всем):**

```yaml
commands:
  baltop:
    permission: ""
```

**Сделать команду только для игроков:**

```yaml
commands:
  mycommand:
    player-only: true
```

---

## Алиасы по умолчанию

| Команда       | Алиасы           |
|---------------|------------------|
| `reload`      | `rl`             |
| `logger`      | `log`            |
| `treasures`   | `tr`             |
| `jobsboosts`  | `jb`             |
| `joinmessage` | `jmsg`           |
| `quitmessage` | `qmsg`           |
| `help`        | `?`, `h`         |

---

## Права доступа

### 🎮 Для обычных игроков

Рекомендуемые права для обычных игроков:

| Право                  | Описание                      |
|------------------------|-------------------------------|
| `arc.board`            | Доска объявлений и договоры  |
| `arc.balance.top`           | Таблица лидеров               |
| `arc.join.message.gui` | Настройка join/quit сообщений |
| `arc.store`            | Открытие магазина             |

**LuckPerms команда:**

```bash
lp group default permission set arc.board true
lp group default permission set arc.balance.top true
lp group default permission set arc.join.message.gui true
lp group default permission set arc.store true
```

---

### 👑 Для VIP игроков

Дополнительные права для VIP:

| Право            | Описание                     |
|------------------|------------------------------|
| `arc.jobs.boost.use` | Просмотр своих бустов работ  |

**LuckPerms команда:**

```bash
lp group vip parent add default
lp group vip permission set arc.jobs.boost.use true
```

---

### 🔧 Для модераторов

Права для модерации:

| Право               | Описание                       |
|---------------------|--------------------------------|
| `arc.audit`         | Просмотр экономического аудита |
| `arc.treasure.hunt.admin` | Управление охотами             |
| `arc.sound.follow`  | Воспроизведение звуков         |
| `arc.rtp.respawn`   | RTP при респауне               |

**LuckPerms команда:**

```bash
lp group moderator parent add vip
lp group moderator permission set arc.audit true
lp group moderator permission set arc.treasure.hunt.admin true
lp group moderator permission set arc.sound.follow true
lp group moderator permission set arc.rtp.respawn true
```

---

### ⚙️ Для администраторов

Полный доступ ко всем командам:

| Право                     | Описание                           |
|---------------------------|------------------------------------|
| `arc.admin`               | Reload, repo, logger, emshop, test |
| `arc.command.hide.admin`  | Управление полным доступом к командам |
| `arc.furniture.admin`     | Книга сборочного верстака и очистка мебели |
| `arc.jobs.boost.give` | Выдача бустов                      |
| `arc.treasure.pool.admin`     | Управление наградами               |
| `arc.location.pool.admin`       | Управление пулами локаций          |
| `arc.elite.loot.admin`           | Управление Elite Loot              |
| `arc.x`                   | Кросс-серверные команды            |

**LuckPerms команда:**

```bash
lp group admin parent add moderator
lp group admin permission set arc.admin true
lp group admin permission set arc.command.hide.admin true
lp group admin permission set arc.jobs.boost.give true
lp group admin permission set arc.treasure.pool.admin true
lp group admin permission set arc.location.pool.admin true
lp group admin permission set arc.elite.loot.admin true
lp group admin permission set arc.x true
```

---

### 📋 Полный список прав

| Право                     | Команда                                                               | Уровень   |
|---------------------------|-----------------------------------------------------------------------|-----------|
| -                         | `/arc help`                                                           | Все       |
| `arc.board`               | `/board`, `/arc board`                                                          | Игрок     |
| `arc.balance.top`              | `/arc baltop`                                                         | Игрок     |
| `arc.join.message.gui`    | `/arc joinmessage`, `/arc quitmessage`                                | Игрок     |
| `arc.store`               | `/arc store`                                                          | Игрок     |
| `arc.jobs.boost.use`          | `/arc jobsboosts`                                                     | VIP       |
| `arc.audit`               | `/arc audit`                                                          | Модератор |
| `arc.treasure.hunt.admin`       | `/arc hunt`                                                           | Модератор |
| `arc.sound.follow`        | `/arc soundfollow`                                                    | Модератор |
| `arc.rtp.respawn`         | `/arc respawnonrtp`                                                   | Модератор |
| `arc.admin`               | `/arc reload`, `/arc repo`, `/arc logger`, `/arc emshop`, `/arc test` | Админ     |
| `arc.command.hide.admin`  | `/arc commandhide`                                                 | Админ     |
| `arc.furniture.admin`     | `/arc furniture bench`, `/arc furniture cleanup`                         | Админ     |
| `arc.jobs.boost.give` | `/arc giveboost`                                                      | Админ     |
| `arc.treasure.pool.admin`     | `/arc treasures`                                                      | Админ     |
| `arc.pouch.give`               | `/arc pouch`                                                          | Админ     |
| `arc.location.pool.admin`       | `/arc locationpool`                                                    | Админ     |
| `arc.elite.loot.admin`           | `/arc eliteloot`                                                      | Админ     |
| `arc.x`                   | `/x`                                                                  | Админ     |

---

## Поддержка

При возникновении проблем:

1. Проверьте права с помощью `/lp user <имя> permission check <право>`
2. Включите debug логирование: `/arc logger DEBUG`
3. Проверьте конфигурацию в `config/commands.yml`
4. Перезагрузите плагин: `/arc reload`


## /arc audit reset-period

Начинает новый общий период продуктовой телеметрии и экономических сводок.
Вызывается на основном ARC-сервере; нужны `arc.audit` и `arc.audit.reset` (OP по умолчанию).

1. `/arc audit reset-period` показывает текущую границу и команду подтверждения.
2. `/arc audit reset-period confirm <generation>` начинает период, только если поколение ещё актуально.
3. `/arc audit reset-period status` читает общую границу из Redis.

Старые продуктовые файлы остаются рядом как архивы. Новые записи идут в
`product-interest-period-<timestamp>.json`; рестарт продолжает этот файл.
Экономические сводки используют максимум запрошенной даты и общей границы.
SQL-аудит остаётся доступен через просмотр игрока и обычные правила retention;
балансы, награды, лимиты и журналы защиты от повторных выплат не изменяются.
Это не `/arc audit clearall`, и Prometheus-история счётчиков не стирается.

Узлы применяют границу при старте и опрашивают её каждые 5 секунд. Продуктовая
доставка best effort: события между общей границей и локальным применением
могут остаться только в предыдущем архиве. Поле `measurementReset` отчёта
показывает локальное применение, начальный промежуток и доступность control.
Новый период начинает новые наблюдения и когорты; старый first-join не переносится.
Пересекающие границу агрегированные денежные записи исключаются из точной сводки
и отражаются её `windowBoundary`; сутки границы защищены от последующей дневной компактизации.
После ошибки подтверждения сначала проверяйте status: запись общей границы могла
завершиться, даже если локальное применение ещё не удалось.


## /arc grave — декоративные могилы

Право `arc.graves.admin` (по умолчанию OP). Команда доступна только игроку.

| Команда | Действие |
|---|---|
| `/arc grave create` | Посмотрите на твёрдый блок не дальше 6 метров: меню выбора модели, надписи и необязательной подписи |
| `/arc grave create random` | Сразу создать могилу со случайной моделью и фразой |
| `/arc grave edit` | Изменить созданную вами декоративную могилу под прицелом |
| `/arc grave remove` | Удалить созданную вами декоративную могилу под прицелом после подтверждения |

Все 10 моделей и случайный выбор доступны в одном каталоге. Надпись — до 80
поддерживаемых знаков, подпись — до 17; форматирование и переносы строк запрещены.
Цель фиксируется при открытии, а при сохранении проверяются права и расстояние.
Декорации сохраняются локально после перезапуска, не содержат вещей или опыта
и не добавляются в `/graves`. Подробности — [модуль могил](../../../../../../../docs/graves.md).
