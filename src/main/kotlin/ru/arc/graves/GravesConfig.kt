package ru.arc.graves

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import ru.arc.config.Config
import ru.arc.config.ConfigManager
import java.nio.file.Path

private const val DEFAULT_RETENTION_SECONDS = 86_400L

internal data class GravesSettings(
    val defaultFee: Double,
    val freePermission: String,
    val nearbyGlowRadius: Int,
    val hudRefreshTicks: Int,
    val trackingEnabledByDefault: Boolean,
    private val texts: Map<String, String>,
    val retentionSeconds: Long = DEFAULT_RETENTION_SECONDS,
    val maxGraves: Int = 18,
    val experienceFraction: Double = .8,
    val claimDistance: Double = 6.0,
    val appearance: GraveAppearanceSettings = GraveAppearanceSettings(),
    val creationMessageEnabled: Boolean = true,
    val creationEnabled: Boolean = true,
) {
    private val miniMessage = MiniMessage.miniMessage()

    fun text(key: String, vararg placeholders: Pair<String, String>): Component = miniMessage.deserialize(
        texts.getValue(key),
        TagResolver.resolver(placeholders.map { (name, value) -> Placeholder.unparsed(name, value) }),
    )
}

internal class GravesConfig(private val source: Config) {
    fun snapshot(): GravesSettings {
        val defaultFee = source.double("teleport.default-fee", DEFAULT_FEE)
        require(defaultFee.isFinite() && defaultFee > 0.0) { "Graves teleport.default-fee must be finite and positive" }
        val freePermission = required("teleport.free-permission", FREE_PERMISSION)
        val nearbyGlowRadius = source.int("glow.nearby-radius", DEFAULT_GLOW_RADIUS)
        require(nearbyGlowRadius in 1..128) { "Graves glow.nearby-radius must be in 1..128" }
        val hudRefreshTicks = source.int("hud.refresh-ticks", DEFAULT_HUD_REFRESH_TICKS)
        require(hudRefreshTicks in 1..20) { "Graves hud.refresh-ticks must be in 1..20" }

        return GravesSettings(
            defaultFee = defaultFee,
            freePermission = freePermission,
            nearbyGlowRadius = nearbyGlowRadius,
            hudRefreshTicks = hudRefreshTicks,
            trackingEnabledByDefault = source.bool("tracking.enabled-by-default", true),
            texts = DEFAULT_TEXT.mapValues { (key, fallback) -> required("text.$key", fallback) },
            retentionSeconds = source.long("storage.retention-seconds", DEFAULT_RETENTION_SECONDS).also { require(it in 60..2_592_000) },
            maxGraves = source.int("storage.maximum-per-player", 18).also { require(it in 1..256) },
            experienceFraction = source.double("storage.experience-fraction", .8).also { require(it.isFinite() && it in 0.0..1.0) },
            claimDistance = source.double("interaction.claim-distance", 6.0).also { require(it.isFinite() && it in 1.0..6.0) },
            appearance = appearance(),
            creationMessageEnabled = source.bool("notifications.creation-message", true),
            creationEnabled = source.bool("creation.enabled", true),
        )
    }

    /** Cosmetic mistakes fall back locally and never disable item recovery. */
    private fun appearance(): GraveAppearanceSettings {
        val weights = GraveAppearanceSettings.DEFAULT_WEIGHTS.mapValues { (id, fallback) ->
            source.double("appearance.weights.$id", fallback).takeIf { it.isFinite() && it >= 0.0 } ?: fallback
        }
        val epitaphs = source.stringList("appearance.epitaphs", GraveAppearanceSettings.DEFAULT_EPITAPHS)
            .take(128).map(String::trim).filter { line ->
                line.isNotBlank() && line.length <= 96 && line.none { it.isISOControl() || it in "§<>" }
            }
        val engravedChance = source.double("appearance.engraved-chance", GraveAppearanceSettings.DEFAULT_ENGRAVED_CHANCE)
            .takeIf { it.isFinite() && it in 0.0..1.0 } ?: GraveAppearanceSettings.DEFAULT_ENGRAVED_CHANCE
        return GraveAppearanceSettings(weights, epitaphs, engravedChance)
    }

    private fun required(path: String, fallback: String): String = source.string(path, fallback).also {
        require(it.isNotBlank()) { "Graves value '$path' cannot be blank" }
        require(it.length <= 2_000) { "Graves value '$path' is too long" }
    }

    companion object {
        private const val DEFAULT_FEE = 100.0
        private const val DEFAULT_GLOW_RADIUS = 32
        private const val DEFAULT_HUD_REFRESH_TICKS = 2
        private const val FREE_PERMISSION = "arc.graves.teleport.free"
        private const val RESOURCE = "modules/graves.yml"

        fun load(dataPath: Path): GravesConfig {
            val source = ConfigManager.of(dataPath, RESOURCE)
            source.mergeMissingFromBundled(RESOURCE)
            return GravesConfig(source)
        }

        private val DEFAULT_TEXT = linkedMapOf(
            "decor-title" to "<italic:false><#c4a7e7>Декоративная могила",
            "decor-edit-title" to "<italic:false><#c4a7e7>Изменить декоративную могилу",
            "decor-summary" to "<italic:false><#e8dfd2><world> · <x>, <y>, <z><newline>Модель: <#ffffff><model>",
            "decor-text-label" to "<italic:false><#ffffff>Надпись · до 80 знаков",
            "decor-signature-label" to "<italic:false><#ffffff>Подпись · необязательно, до 17 знаков",
            "decor-create" to "<italic:false><#9bd48d>Создать могилу",
            "decor-save" to "<italic:false><#9bd48d>Сохранить изменения",
            "decor-models" to "<italic:false><#c4a7e7>Выбрать модель ›",
            "decor-reroll" to "<italic:false><#c4a7e7>Другая случайная фраза",
            "decor-models-title" to "<italic:false><#c4a7e7>Модель могилы",
            "decor-models-body" to "<italic:false><#e8dfd2>Выберите компактную модель или высокий памятник с изображением.<newline>Без изображений или под низким потолком появится компактная модель.",
            "decor-selected" to "<italic:false><#9bd48d>✔ <label>",
            "decor-choice" to "<italic:false><#ffffff>○ <label>",
            "decor-back" to "<italic:false><#ffffff>‹ Назад",
            "decor-close" to "<italic:false><#ffffff>Закрыть",
            "decor-remove-title" to "<italic:false><#ff6b61>Удалить декоративную могилу",
            "decor-remove-body" to "<italic:false><#e8dfd2><world> · <x>, <y>, <z><newline><#ffffff>«<epitaph>»<newline><newline><#e8dfd2>Эта декоративная могила будет удалена.",
            "decor-remove" to "<italic:false><#ff6b61>Удалить могилу",
            "decor-saving" to "<italic:false><#e8dfd2>Сохраняем изменения…",
            "decor-created" to "<italic:false><#9bd48d>Могила создана.",
            "decor-saved" to "<italic:false><#9bd48d>Могила изменена.",
            "decor-removed" to "<italic:false><#9bd48d>Могила удалена.",
            "decor-denied" to "<italic:false><#ff6b61>Нет доступа к управлению декоративными могилами.",
            "decor-unavailable" to "<italic:false><#f4bd6a>Декоративные могилы сейчас недоступны. Попробуйте позже.",
            "decor-target" to "<italic:false><#f4bd6a>Посмотрите на твёрдый блок не дальше 6 метров. Над ним должно быть свободное место.",
            "decor-target-changed" to "<italic:false><#f4bd6a>Место изменилось или вы отошли дальше 6 метров. Откройте меню заново.",
            "decor-occupied" to "<italic:false><#f4bd6a>На этом месте уже есть могила. Выберите другой блок.",
            "decor-not-found" to "<italic:false><#f4bd6a>Посмотрите на созданную вами декоративную могилу не дальше 6 метров.",
            "decor-changed" to "<italic:false><#f4bd6a>Могила уже изменена или удалена. Откройте меню заново.",
            "decor-busy" to "<italic:false><#f4bd6a>Предыдущее изменение ещё сохраняется. Попробуйте через секунду.",
            "decor-full" to "<italic:false><#f4bd6a>Достигнут предел декоративных могил. Удалите ненужную могилу.",
            "decor-invalid-text" to "<italic:false><#ff6b61>Введите непустую надпись до 80 знаков. Подпись — до 17. Без переносов строк, форматирования и неподдерживаемых символов.",
            "decor-save-failed" to "<italic:false><#ff6b61>Сохранение не подтверждено. Управление декорациями приостановлено до перезагрузки модуля.",
            "decor-usage" to "<italic:false><#e8dfd2>/arc grave create [random] — создать<newline>/arc grave edit — изменить свою могилу под прицелом<newline>/arc grave remove — удалить с подтверждением",
            "decor-style-random" to "<italic:false>Случайная модель",
            "decor-style-random-description" to "<italic:false><#e8dfd2>Модель выбирается заново для каждой могилы. Варианты с изображением участвуют, когда они доступны.",
            "decor-style-slate" to "<italic:false>Сланцевая плита",
            "decor-style-slate-description" to "<italic:false><#e8dfd2>Тёмная ступенчатая плита, мох и красный цветок.",
            "decor-style-obelisk" to "<italic:false>Кварцевый обелиск",
            "decor-style-obelisk-description" to "<italic:false><#e8dfd2>Светлый кварц, узкая вершина и золотистая полоса у основания.",
            "decor-style-cairn" to "<italic:false>Каменное надгробие",
            "decor-style-cairn-description" to "<italic:false><#e8dfd2>Низкое каменное надгробие со мхом. Надпись расположена на верхней плите.",
            "decor-style-timber" to "<italic:false>Деревянный крест",
            "decor-style-timber-description" to "<italic:false><#e8dfd2>Еловый крест, небольшие камни и сухой куст у основания.",
            "decor-style-broken" to "<italic:false>Расколотая плита",
            "decor-style-broken-description" to "<italic:false><#e8dfd2>Чёрный камень с неровным верхом и окисленной медной отделкой.",
            "decor-style-engraved_slate" to "<italic:false>Сланец с изображением",
            "decor-style-engraved_slate-description" to "<italic:false><#e8dfd2>Высокий памятник с изображением в тёмной сланцевой раме.<newline>Без изображений — компактная сланцевая плита.",
            "decor-style-engraved_obelisk" to "<italic:false>Кварц с изображением",
            "decor-style-engraved_obelisk-description" to "<italic:false><#e8dfd2>Высокий памятник со светлой кварцевой рамой и золотистой отделкой.<newline>Без изображений — компактный кварцевый обелиск.",
            "decor-style-engraved_cairn" to "<italic:false>Камень с изображением",
            "decor-style-engraved_cairn-description" to "<italic:false><#e8dfd2>Высокий памятник в каменной раме со мхом.<newline>Без изображений — низкое каменное надгробие.",
            "decor-style-engraved_timber" to "<italic:false>Песчаник с изображением",
            "decor-style-engraved_timber-description" to "<italic:false><#e8dfd2>Высокий памятник в тёплой раме из песчаника.<newline>Без изображений — компактный деревянный крест.",
            "decor-style-engraved_broken" to "<italic:false>Чёрный камень с изображением",
            "decor-style-engraved_broken-description" to "<italic:false><#e8dfd2>Высокий памятник в чёрной каменной раме с медной отделкой.<newline>Без изображений — компактная расколотая плита.",
            "entry-location-label" to "<italic:false><#c4a7e7><world> · <x>, <y>, <z> ›",
            "contents-title" to "<italic:false><dark_gray>Вещи в могиле",
            "contents-label" to "<italic:false><#c4a7e7>Посмотреть вещи ›",
            "contents-tooltip" to "<italic:false><#e8dfd2>Открыть содержимое могилы в сундуке.",
            "contents-unavailable" to "<italic:false><#f4bd6a>Не удалось открыть содержимое могилы. Попробуйте ещё раз.",
            "back-label" to "<italic:false><#92bed8>‹ Назад",
            "back-tooltip" to "<italic:false><#e8dfd2>Вернуться к предыдущему экрану.",
            "admin-title" to "<italic:false><#c4a7e7>Все активные могилы",
            "admin-contents-title" to "<italic:false><dark_gray>Просмотр: <owner>",
            "admin-list-body" to "<italic:false><#e8dfd2>Всего <#ffffff><count><#e8dfd2> · Страница <#ffffff><page>/<pages>",
            "admin-empty" to "<italic:false><#e8dfd2>Активных могил по этому запросу нет.",
            "admin-loading" to "<italic:false><#e8dfd2>Загружаем активные могилы…",
            "admin-entry-label" to "<italic:false><#c4a7e7><owner> · <world> ›",
            "admin-list-tooltip" to "<italic:false><#e8dfd2><x>, <y>, <z> · <expiry>",
            "admin-detail-title" to "<italic:false><#c4a7e7>Могила игрока <#ffffff><owner>",
            "admin-contents-label" to "<italic:false><#ffffff>Содержимое ›",
            "admin-contents-tooltip" to "<italic:false><#e8dfd2>Вещи можно только посмотреть.",
            "admin-teleport-label" to "<italic:false><#92bed8>Телепортироваться",
            "admin-teleport-tooltip" to "<italic:false><#e8dfd2>Перейти к выбранной могиле без оплаты.",
            "admin-teleport-failed" to "<italic:false><#ff9a9a>Не удалось переместиться к могиле.",
            "admin-back-label" to "<italic:false><#ffffff>‹ Назад",
            "admin-denied" to "<italic:false><#f4bd6a>У вас нет доступа к просмотру чужих могил.",
            "list-title" to "<italic:false><#c4a7e7>Ваши могилы",
            "list-body" to "<italic:false><#e8dfd2>Активные могилы: <#ffffff><count><newline><#e8dfd2>Страница <#ffffff><page>/<pages>",
            "list-empty" to "<italic:false><#e8dfd2>Активных могил сейчас нет.",
            "list-unavailable" to "<italic:false><#f4bd6a>Не удалось загрузить могилы. Попробуйте открыть список позже.",
            "list-stale" to "<italic:false><#f4bd6a>Эта могила больше недоступна. Список обновлён.",
            "entry-label" to "<italic:false><#c4a7e7><server> · <world> · <x>, <y>, <z> ›",
            "entry-tooltip" to "<italic:false><#e8dfd2>Открыть могилу. <#f4bd6a><expiry>",
            "detail-title" to "<italic:false><#c4a7e7>Карточка могилы",
            "detail-body" to "<italic:false><#e8dfd2>Место и содержимое выбранной могилы.",
            "detail-tracked" to "<italic:false><#9bd48d>Эта могила выбрана для компаса.",
            "detail-items-title" to "<italic:false><#f4bd6a>Содержимое могилы",
            "claim-label" to "<italic:false><#9bd48d>Забрать вещи",
            "claim-tooltip" to "<italic:false><#e8dfd2>Перенести вещи и опыт из этой могилы в ваш инвентарь.",
            "claim-unavailable" to "<italic:false><#f4bd6a>Подойдите к могиле, чтобы забрать вещи.",
            "items-empty" to "<italic:false><#e8dfd2>В этой могиле нет предметов.",
            "items-page" to "<italic:false><#e8dfd2>Предметы: страница <#ffffff><page>/<pages>",
            "item-name-unavailable" to "<italic:false><#e8dfd2>Название предмета недоступно",
            "row-server" to "<italic:false><#e8dfd2>Сервер",
            "row-world" to "<italic:false><#e8dfd2>Мир",
            "row-coordinates" to "<italic:false><#e8dfd2>Координаты",
            "row-expiry" to "<italic:false><#e8dfd2>Срок хранения",
            "row-experience" to "<italic:false><#e8dfd2>Опыт",
            "row-label-heading" to "<italic:false><#e8dfd2>Параметр",
            "row-value-heading" to "<italic:false><#e8dfd2>Значение",
            "row-index" to "<italic:false><#e8dfd2>№",
            "row-item" to "<italic:false><#e8dfd2>Предмет",
            "row-price" to "<italic:false><#e8dfd2>Стоимость перехода",
            "expiry-eternal" to "<italic:false><#9bd48d>Бессрочно",
            "expiry-time" to "<italic:false><#f4bd6a>Осталось <time>",
            "expiry-under-minute" to "<italic:false><#f4bd6a>меньше минуты",
            "previous-label" to "<italic:false><#92bed8>‹ Предыдущая страница",
            "previous-tooltip" to "<italic:false><#e8dfd2>Показать предыдущую страницу.",
            "next-label" to "<italic:false><#92bed8>Следующая страница ›",
            "next-tooltip" to "<italic:false><#e8dfd2>Показать следующую страницу.",
            "tracking-enabled-label" to "<italic:false><#9bd48d>✔ Компас",
            "tracking-enabled-tooltip" to "<italic:false><#e8dfd2>Нажмите, чтобы отключить направление к выбранной могиле.",
            "tracking-disabled-label" to "<italic:false><#ffffff>○ Компас",
            "tracking-disabled-tooltip" to "<italic:false><#e8dfd2>Нажмите, чтобы включить направление к выбранной могиле.",
            "track-label" to "<italic:false><#c4a7e7>Выбрать для компаса ›",
            "track-tooltip" to "<italic:false><#e8dfd2>Указывать направление к этой могиле.",
            "teleport-label" to "<italic:false><#91c4ff>Перейти к могиле ›",
            "teleport-tooltip" to "<italic:false><#e8dfd2>Сначала проверьте место и стоимость перехода.",
            "teleport-unavailable" to "<italic:false><#f4bd6a>Стоимость перехода сейчас недоступна.",
            "confirm-title" to "<italic:false><#f4bd6a>Переход к могиле",
            "confirm-body" to "<italic:false><#e8dfd2>Подтвердите переход к выбранной могиле. Показанная стоимость зафиксирована для этого подтверждения.",
            "confirm-label" to "<italic:false><#9bd48d>Подтвердить переход",
            "confirm-tooltip" to "<italic:false><#e8dfd2>Перейти к выбранной могиле по указанной стоимости.",
            "price-value" to "<italic:false><#f4bd6a><price><white>💰</white>",
            "free-price" to "<italic:false><#9bd48d>Бесплатно по праву",
            "hud-notice" to "<italic:false><#e8dfd2>Могилы: <#ffffff><count> · /graves — открыть меню",
            "hud-target" to "<italic:false><#c4a7e7>Могила · <#ffffff><distance> м<vertical> · /graves — меню",
            "hud-remote" to "<italic:false><#c4a7e7>Могила: <#ffffff><server> · <world> · /graves",
            "hud-world" to "<italic:false><#c4a7e7>Могила в мире <#ffffff><world> · /graves",
            "marker-label" to "<italic:false><#f4bd6a>Ваша могила<newline><#e8dfd2>Присядьте — забрать",
            "created" to "<italic:false><#f4bd6a>Могила создана у места смерти. <#ffffff><click:run_command:/graves>Открыть /graves ›</click>",
            "not-owner" to "<italic:false><#f4bd6a>Это чужая могила. Забрать вещи может только её владелец.",
            "interaction-unavailable" to "<italic:false><#f4bd6a>Могила сейчас недоступна. <#ffffff><click:run_command:/graves>Открыть мои могилы ›</click>",
            "inventory-full" to "<italic:false><#f4bd6a>В инвентаре не хватает места. Освободите место и попробуйте снова.",
            "creation-preserved" to "<italic:false><#f4bd6a>Не удалось сохранить могилу. Вещи и опыт остались у вас.",
            "storage-preserved" to "<italic:false><#f4bd6a>Хранилище могил сейчас недоступно. Вещи и опыт остались у вас.",
            "placement-preserved" to "<italic:false><#f4bd6a>Рядом с местом смерти нет безопасного места для могилы. Вещи и опыт остались у вас.",
            "pending-preserved" to "<italic:false><#f4bd6a>Предыдущая передача вещей ещё не завершилась. Эти вещи и опыт остались у вас.",
            "grave-limit-preserved" to "<italic:false><#f4bd6a>Достигнут предел активных могил. Вещи и опыт остались у вас.",
            "inventory-conflict" to "<italic:false><#f4bd6a>Состояние вещей изменилось. Передача приостановлена; обратитесь к администрации.",
            "items-pending" to "<italic:false><#e8dfd2>Подождите: сохраняем ваши вещи.",
            "claimed" to "<italic:false><#9bd48d>Вещи и опыт из могилы возвращены.",
            "claimed-partial" to "<italic:false><#f4bd6a>Часть вещей осталась в могиле. Освободите место в инвентаре и заберите остаток.",
            "changed" to "<italic:false><#f4bd6a>Могила или стоимость изменились. Откройте карточку заново.",
            "insufficient" to "<italic:false><#ff9a9a>Недостаточно монет для перехода к могиле.",
            "payment-pending" to "<italic:false><#92bed8>Переход к могиле уже выполняется.",
            "payment-unavailable" to "<italic:false><#f4bd6a>Платёж сейчас недоступен. Попробуйте позже; при повторении обратитесь к администрации.",
            "payment-failed" to "<italic:false><#ff9a9a>Оплата не прошла. Монеты не списаны.",
            "teleported" to "<italic:false><#9bd48d>Вы у могилы.",
            "teleport-failed" to "<italic:false><#ff9a9a>Не удалось перейти к могиле. Монеты не списаны.",
            "transfer" to "<italic:false><#92bed8>Переходим на сервер <#ffffff><server>…",
            "unavailable" to "<italic:false><#f4bd6a>Сервер могилы сейчас недоступен. Попробуйте позже.",
            "tracking-save-failed" to "<italic:false><#f4bd6a>Не удалось сохранить настройку компаса.",
        )
    }
}
