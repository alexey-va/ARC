package ru.arc.helpcenter

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.entity.Player
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackPosition
import ru.arc.backpacks.BackpackWardrobe
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.whenCompleteSync
import ru.arc.cosmetics.CosmeticCategory
import ru.arc.cosmetics.CosmeticChange
import ru.arc.cosmetics.CosmeticEntry
import ru.arc.cosmetics.CosmeticOption
import ru.arc.cosmetics.CosmeticsCoreGateway
import ru.arc.cosmetics.ParticlePresetChange
import ru.arc.cosmetics.ParticlePresetOption
import ru.arc.cosmetics.ParticlePresetsSnapshot
import ru.arc.cosmetics.PlayerParticlesGateway
import ru.arc.cosmetics.WardrobeCollection
import ru.arc.cosmetics.WardrobeLook
import ru.arc.cosmetics.WardrobeService
import ru.arc.cosmetics.WardrobeSnapshot
import ru.arc.cosmetics.collectionId
import ru.arc.helpcenter.WardrobeView.Companion.GOLD
import ru.arc.helpcenter.WardrobeView.Companion.GREEN
import ru.arc.helpcenter.WardrobeView.Companion.PINK
import ru.arc.helpcenter.WardrobeView.Companion.RED
import ru.arc.helpcenter.WardrobeView.Companion.VIOLET
import ru.arc.helpcenter.WardrobeView.Companion.WHITE
import ru.arc.helpcenter.WardrobeView.Companion.text
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen
import java.util.concurrent.CompletableFuture

/** One native flow. Each card captures its target, and each return reads the providers again. */
internal class HelpCenterCosmeticsController(
    private val settings: HelpCenterSettings,
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val cosmetics: CosmeticsCoreGateway,
    private val particles: PlayerParticlesGateway,
    private val wardrobe: WardrobeService = WardrobeService(cosmetics, particles),
) : AutoCloseable {
    private val view = WardrobeView(settings)
    private val miniMessage = MiniMessage.miniMessage()
    private val tasks = LifecycleTaskScope()
    private var active = true

    fun canOpen(player: Player): Boolean = cosmetics.canOpen(player) || particles.snapshot(player).available ||
        wardrobe.snapshot(player).backpack.available

    fun open(player: Player, returnTo: () -> Unit) = Visit(player, returnTo).root()

    private inner class Visit(private val player: Player, private val returnTo: () -> Unit) {
        fun root() {
            val current = wardrobe.snapshot(player)
            val index = WardrobeIndex(current)
            val clothes = current.cosmetics
            val body = buildList {
                if (clothes.available || current.backpack.available || current.particles.available) add(summary(current))
                if (index.total > 0) add(view.progress("Открыто украшений и эффектов", index.unlocked, index.total))
                if (!clothes.available) add(panel("unavailable"))
                else if (!clothes.worldAllowed) add(panel("world"))
            }
            fun destination(id: String, name: String, symbol: String, tip: String, color: Int = WHITE, action: () -> Unit) =
                button(id, "$name ›", tip, color, action).let { it.copy(label = view.marker(symbol, it.label)) }
            val buttons = buildList {
                if (clothes.available) for (category in CosmeticCategory.entries) {
                    val options = clothes.entries.filter { it.entry.category == category }
                    if (options.isEmpty()) continue
                    add(destination("category_${category.key}", category.caption, category.sprite,
                        "Открыто ${options.count { it.owned }} из ${options.size}") { catalog(category) })
                }
                if (current.particles.available) add(destination("effects", "Эффекты", "amethyst_shard", "Наборы частиц и их видимость.") { effects() })
                if (current.backpack.available) add(destination("backpacks", "Рюкзаки", "bundle", "Модель, положение и видимость рюкзака.") { backpacks() })
                if (current.canSave || current.slots.any { it != null } || current.themes.isNotEmpty())
                    add(destination("looks", "Образы", "armor_stand", "Сохраните свой образ или подберите готовый.", VIOLET) { looks() })
                if (index.total > 0) add(destination("collection", "Коллекция", "book", "Что уже открыто и как получить остальное.", VIOLET) { collection() })
                if (current.backpack.available && current.storageReady || current.particles.available)
                    add(destination("visibility", "Видимость", "ender_eye", "Выберите, что видеть в игре.") { visibility() })
                if (clothes.available && clothes.entries.any { it.equipped })
                    add(button("equipped", "Надетые украшения ›", "Выберите предмет, чтобы снять его.") { catalog(null) })
                if (!clothes.available) add(retry { root() })
            }
            display("", configured("title"), body, buttons) { root() }
        }

        private fun summary(current: WardrobeSnapshot): PaperDialogBody {
            val pack = current.backpack
            val worn = buildList {
                if (current.cosmetics.available) for (category in CosmeticCategory.entries) {
                    val name = when (category) {
                        CosmeticCategory.HAT -> "Голова"
                        CosmeticCategory.BODY -> "На спине"
                        CosmeticCategory.BALLOON -> "Спутники"
                    }
                    add(name to abbreviated(current.cosmetics.equipped(category).map { it.entry.name }))
                }
            }
            val extrasTitle = when {
                pack.available && current.particles.available -> "Рюкзак и эффекты"
                pack.available -> "Рюкзак"
                else -> "Эффекты"
            }
            val extras = buildList {
                if (pack.available) {
                    add("Модель" to (pack.design?.label ?: "Не надет"))
                    if (pack.design != null) add("Положение" to when {
                        current.preferences.hideOwnBackpack -> "Скрыт"
                        current.backpackObscured -> "Скрыт украшением"
                        else -> pack.position.label
                    })
                }
                if (current.particles.available) add("Частицы" to activeEffects(current.particles))
            }
            return view.summary(worn, extrasTitle, extras)
        }

        private fun activeEffects(snapshot: ParticlePresetsSnapshot): String {
            val names = snapshot.presets.filter { it.active }.map { it.name }
            return if (names.isEmpty() && snapshot.activeCount > 0) "Активно ${snapshot.activeCount}" else abbreviated(names)
        }

        private fun abbreviated(names: List<String>): String = when (names.size) {
            0 -> "Нет"
            1 -> names.first()
            else -> "${names.first()} +${names.size - 1}"
        }

        private fun catalog(category: CosmeticCategory?, requested: Int = 0, blocks: Boolean? = null) {
            val snapshot = wardrobe.snapshot(player).cosmetics
            val entries = snapshot.entries.filter {
                if (category == null) it.equipped else it.entry.category == category && (blocks == null || blocks == it.entry.isBlock)
            }.sortedWith(compareByDescending<CosmeticOption> { it.equipped }.thenByDescending { it.owned }.thenBy { it.entry.name })
            if (snapshot.available && category == CosmeticCategory.BALLOON && blocks == null &&
                entries.any { it.entry.isBlock } && entries.any { !it.entry.isBlock }) {
                val choices = listOf(false, true).map { group ->
                    val groupItems = entries.filter { it.entry.isBlock == group }
                    val name = if (group) "Летающие блоки" else "Шары и змеи"
                    button(if (group) "blocks" else "balloons", "$name  ·  ${groupItems.size} ›",
                        "Открыто ${groupItems.count { it.owned }} из ${groupItems.size}") { catalog(category, blocks = group) }
                }
                display("catalog.balloon", title(category.caption),
                    listOf(view.facts("Сейчас с вами" to abbreviated(entries.filter { it.equipped }.map { it.entry.name })),
                        view.progress("Открыто спутников", entries.count { it.owned }, entries.size)),
                    choices) { catalog(category) }
                return
            }
            val page = Page(requested, entries.size)
            val name = when (blocks) {
                true -> "Летающие блоки"
                false -> "Шары и змеи"
                null -> category?.caption ?: "Сейчас надето"
            }
            val body = buildList {
                when {
                    !snapshot.available -> add(panel("unavailable"))
                    entries.isEmpty() -> add(panel("empty-category"))
                    category != null -> {
                        val equipped = snapshot.equipped(category)
                        add(view.facts("Надето" to abbreviated(equipped.map { it.entry.name }),
                            "Занято мест" to "${equipped.size} из ${snapshot.limits.getValue(category)}"))
                        add(view.progress("Открыто", entries.count { it.owned }, entries.size))
                    }
                }
            }
            val actions = buildList {
                if (snapshot.available) page.slice(entries).forEachIndexed { index, option ->
                    val entry = option.entry
                    val locked = !option.owned && !option.equipped
                    val tip = when {
                        locked -> WardrobeCollection.hint(entry.id)
                        option.equipped -> "Уже надето. Можно снять."
                        else -> WardrobeCollection.description(entry.id)
                    }
                    add(choice("item_$index", entry.name, option.equipped, locked, tip) { item(entry) })
                }
                if (!snapshot.available) add(retry { catalog(category, page.number, blocks) })
            }
            val id = "catalog.${category?.key ?: "equipped"}" + when (blocks) { true -> ".blocks"; false -> ".balloons"; null -> "" }
            display(id, title(name), body, actions, page) { catalog(category, it, blocks) }
        }

        private fun item(entry: CosmeticEntry, notice: Component? = null) {
            val snapshot = wardrobe.snapshot(player).cosmetics
            val option = snapshot.entries.firstOrNull { it.entry == entry }
            val blocked = when {
                !snapshot.available -> "unavailable"
                option == null -> "changed"
                option.equipped -> null
                !option.owned -> "not-owned"
                !snapshot.worldAllowed -> "world"
                !snapshot.hasSlot(entry) -> "limit"
                else -> null
            }
            val body = buildList {
                if (snapshot.available && option != null) {
                    add(view.item(entry, entry.category.caption))
                    val state = when {
                        option.equipped -> "Надето"
                        option.owned -> "Открыто"
                        else -> "Ещё не открыто"
                    }
                    add(view.facts("Состояние" to state))
                    val description = WardrobeCollection.description(entry.id)
                    if (description.isNotBlank()) add(view.prose(description))
                }
                if (blocked == "not-owned") add(view.prose(WardrobeCollection.hint(entry.id)))
                else if (blocked != null) add(panel(blocked))
                else if (option?.equipped == false && snapshot.replacedWings(entry).isNotEmpty()) add(panel("wing-replace",
                    "names" to snapshot.replacedWings(entry).joinToString(", ") { it.entry.name }))
                if (notice != null) add(view.panel(notice))
            }
            val actions = buildList {
                if (option != null && blocked == null) {
                    val equip = !option.equipped
                    add(button("change", if (equip) "Надеть" else "Снять", color = if (equip) GREEN else VIOLET) {
                        val result = cosmetics.change(player, entry, equip)
                        val message = if (result == CosmeticChange.APPLIED) {
                            if (equip) "applied-equip" else "applied-remove"
                        } else result.name.lowercase().replace('_', '-')
                        item(entry, configured(message))
                    })
                }
                if (!snapshot.available) add(retry { item(entry) })
            }
            display("item", title(entry.name), body, actions) { item(entry) }
        }

        private fun collection(requested: Int = 0) {
            val current = wardrobe.snapshot(player)
            val index = WardrobeIndex(current)
            val missing = index.missingEffects.entries.toList()
            val page = Page(requested, missing.size + index.missingItems.size, 8)
            val body = buildList {
                if (index.total > 0) {
                    add(view.progress("Открыто украшений и эффектов", index.unlocked, index.total))
                    add(view.facts(*index.rows.map { it.caption to "${it.owned} / ${it.total}" }.toTypedArray()))
                }
                if (!current.cosmetics.available) add(panel("unavailable"))
                if (!current.particles.available) add(panel("effects-unavailable"))
                if (index.total > index.unlocked) add(line("Выберите предмет или эффект, чтобы узнать, как его открыть."))
                else if (index.total > 0 && current.cosmetics.available && current.particles.available)
                    add(line("Коллекция собрана", GREEN))
            }
            val actions = buildList {
                for (i in page.indices) {
                    if (i < missing.size) {
                        val (id, name) = missing[i]
                        add(button("effect_$i", "$name ›", WardrobeCollection.hint(id)) { lockedEffect(id, name) })
                    } else {
                        val entry = index.missingItems[i - missing.size].entry
                        add(button("item_$i", "${entry.name} ›", WardrobeCollection.hint(entry.id)) { item(entry) })
                    }
                }
                if (current.backpack.available && current.backpack.designs.isNotEmpty())
                    add(button("backpacks", "Модели рюкзака  ·  ${current.backpack.designs.size} ›",
                        "Все модели доступны с любым надетым рюкзаком. В счётчик коллекции они не входят.", GOLD) { backpacks() })
                if (!current.cosmetics.available || !current.particles.available) add(retry { collection(page.number) })
            }
            display("collection", title("Коллекция"), body, actions, page) { collection(it) }
        }

        private fun lockedEffect(id: String, name: String) {
            val snapshot = particles.snapshot(player)
            val now = snapshot.presets.firstOrNull { it.collectionId() == id }
            if (now != null) return preset(now, null)
            val body = buildList {
                add(view.effect(id, "Эффект ещё не открыт"))
                add(view.prose(WardrobeCollection.description(id)))
                add(if (snapshot.available) view.prose(WardrobeCollection.hint(id)) else panel("effects-unavailable"))
            }
            val actions = if (snapshot.available) emptyList() else listOf(retry { lockedEffect(id, name) })
            display("preset", title(name), body, actions) { lockedEffect(id, name) }
        }

        private fun effects(requested: Int = 0, notice: Component? = null) {
            val snapshot = particles.snapshot(player)
            val presets = snapshot.presets.sortedWith(compareByDescending<ParticlePresetOption> { it.active }.thenBy { it.name })
            val page = Page(requested, presets.size)
            val body = buildList {
                if (!snapshot.available) add(panel("effects-unavailable")) else {
                    add(view.facts("Сейчас" to activeEffects(snapshot), "Частицы" to if (snapshot.visible) "Видны" else "Скрыты"))
                    if (presets.isEmpty()) add(panel("effects-empty"))
                }
                if (notice != null) add(view.panel(notice))
            }
            val actions = buildList {
                if (snapshot.available) {
                    page.slice(presets).forEachIndexed { index, preset ->
                        add(choice("preset_$index", preset.name, preset.active, false,
                            WardrobeCollection.description(preset.collectionId())) { preset(preset, page.number) })
                    }
                    if (snapshot.activeCount > 0) add(button("reset", "Снять все эффекты ›", color = VIOLET) {
                        resetEffects(page.number)
                    })
                    add(particleToggle(snapshot, "effects") { effects(page.number, it) })
                }
                if (!snapshot.available) add(retry { effects(page.number) })
            }
            display("effects", configured("effects-title"), body, actions, page) { effects(it) }
        }

        private fun preset(captured: ParticlePresetOption, page: Int?, notice: Component? = null) {
            val snapshot = particles.snapshot(player)
            val preset = snapshot.presets.firstOrNull { it.id == captured.id }
            val id = captured.collectionId()
            val reason = when {
                !snapshot.available -> "effects-unavailable"
                preset == null -> "not-owned"
                preset.id in snapshot.shadowedPresetIds -> "effects-shadowed"
                preset.active && snapshot.presetsReplaceActive -> "effects-active"
                snapshot.presetsReplaceActive -> "effects-replace"
                else -> "effects-add"
            }
            val body = buildList {
                if (preset != null) {
                    val description = WardrobeCollection.description(id)
                    add(view.effect(id, if (description.isEmpty()) "Эффект частиц" else description))
                }
                add(panel(reason))
                if (notice != null) add(view.panel(notice))
            }
            val actions = buildList {
                if (preset != null && snapshot.available && preset.id !in snapshot.shadowedPresetIds &&
                    (!preset.active || !snapshot.presetsReplaceActive)) add(button("apply", "Применить набор", color = GREEN) {
                    changeParticles("preset", { result ->
                        if (page != null) effects(page, result) else preset(captured, null, result)
                    }) { particles.applyPreset(player, preset.id, snapshot) }
                })
            }
            display("preset", title(captured.name), body, actions) { preset(captured, page) }
        }

        private fun resetEffects(page: Int) {
            val snapshot = particles.snapshot(player)
            val body = if (snapshot.available) panel("effects-reset-body", "count" to snapshot.activeCount.toString())
                else panel("effects-unavailable")
            val actions = buildList {
                if (snapshot.available && snapshot.activeCount > 0) add(button("confirm", "Снять эффекты", color = RED) {
                    changeParticles("effects.reset", { effects(page, it) }) { particles.reset(player, snapshot) }
                })
            }
            display("effects.reset", configured("effects-reset-title"), listOf(body), actions) { resetEffects(page) }
        }

        private fun particleToggle(snapshot: ParticlePresetsSnapshot, id: String, result: (Component?) -> Unit) =
            toggle("visibility", "Видеть частицы", snapshot.visible, "Влияет только на то, что видите вы.") {
                changeParticles(id, result) { particles.setVisible(player, !snapshot.visible) }
            }

        private fun changeParticles(id: String, result: (Component?) -> Unit, operation: () -> CompletableFuture<ParticlePresetChange>) {
            change(id, result) {
                operation().thenApply { if (it.applied) configured("effects-applied") else configured("effects-unconfirmed") }
            }
        }

        private fun backpacks(requested: Int? = null, notice: Component? = null) {
            val current = wardrobe.snapshot(player)
            val pack = current.backpack
            val designs = pack.designs
            val page = Page(requested ?: (designs.indexOf(pack.design).coerceAtLeast(0) / 12), designs.size, 12)
            val body = buildList {
                when {
                    !pack.available -> add(view.prose("Рюкзак загружается. Повторите через несколько секунд."))
                    pack.design == null -> add(view.prose("Можно посмотреть все модели. Чтобы сменить вид, наденьте рюкзак в разделе «Мой рюкзак»."))
                    else -> add(view.facts("Модель" to pack.design.label, "Положение" to pack.position.label,
                        "Вместимость" to "${pack.size} ячеек"))
                }
                if (current.backpackObscured) add(line("Украшение закрывает рюкзак. Смените его положение.", GOLD))
                else if (pack.design != null && current.preferences.hideOwnBackpack) add(line("Свой рюкзак вы скрыли в настройках видимости."))
                if (notice != null) add(view.panel(notice))
            }
            val actions = buildList {
                if (pack.available) {
                    page.slice(designs).forEachIndexed { index, design ->
                        add(choice("design_$index", design.label, design == pack.design, false,
                            if (design == pack.design) "Выбрано сейчас." else "Посмотреть модель.") { design(design, page.number) })
                    }
                    if (pack.design != null && current.storageReady) add(button("position", "Положение ›") { position() })
                    if (current.storageReady) add(button("visibility", "Видимость ›") { visibility() })
                    add(button("management", "Мой рюкзак ›", "Надеть, снять или открыть рюкзак.") {
                        if (!BackpackWardrobe.openManagement(player))
                            backpacks(page.number, text("Не удалось открыть рюкзак. Проверьте его в инвентаре.", RED))
                    })
                } else add(retry { backpacks(page.number) })
            }
            display("backpacks", title("Рюкзаки"), body, actions, page, columns = 3) { backpacks(it) }
        }

        private fun design(design: BackpackDesign, page: Int) {
            val current = wardrobe.snapshot(player)
            val pack = current.backpack
            val body = buildList {
                add(view.detail(design.label, "Модель рюкзака", design.item, "bundle"))
                add(when {
                    !pack.available || design !in pack.designs -> view.prose("Эта модель сейчас недоступна. Вернитесь к списку рюкзаков.")
                    pack.design == null -> view.prose("Сначала наденьте рюкзак в разделе «Мой рюкзак».")
                    pack.design == design -> view.facts("Сейчас надет" to design.label, "Положение" to pack.position.label)
                    else -> view.prose("Этот вид заменит «${pack.design.label}». Вещи и вместимость рюкзака сохранятся.")
                })
            }
            val actions = buildList {
                if (pack.available && pack.design != null && design in pack.designs && pack.design != design)
                    add(button("apply_design", "Выбрать модель", color = GREEN) {
                        changeWardrobe("backpacks.design", { backpacks(page, it) }) { wardrobe.design(player, current, design) }
                    })
                if (pack.available && pack.design != null && current.storageReady)
                    add(button("position", "Положение рюкзака ›") { position() })
            }
            display("backpacks.design", title(design.label), body, actions) { design(design, page) }
        }

        private fun position(notice: Component? = null) {
            val current = wardrobe.snapshot(player)
            val pack = current.backpack
            val worn = pack.available && pack.design != null
            val body = buildList {
                if (worn && !current.storageReady) add(view.prose("Настройки пока не загрузились. Откройте раздел чуть позже."))
                else if (worn) {
                    add(view.facts("Сейчас" to pack.position.label))
                    add(view.prose("На верёвке рюкзак будет двигаться за вами. Выбор сохраняется между серверами."))
                } else add(view.prose("Сначала наденьте рюкзак."))
                if (notice != null) add(view.panel(notice))
            }
            val actions = if (!worn || !current.storageReady) emptyList() else BackpackPosition.entries.map { next ->
                selection("position_${next.id}", next.label, next == pack.position) {
                    if (next == pack.position) position()
                    else changeWardrobe("backpacks.position", ::position) { wardrobe.position(player, current, next) }
                }
            }
            display("backpacks.position", title("Положение рюкзака"), body, actions) { position() }
        }

        private fun visibility(notice: Component? = null) {
            val current = wardrobe.snapshot(player)
            val prefs = current.preferences
            val body = buildList {
                add(view.prose(when {
                    current.particles.available -> "Эти настройки видны только вам. Если скрыть частицы, выбранный эффект сохранится."
                    current.backpack.available && current.storageReady -> "Эти настройки меняют видимость рюкзаков только для вас."
                    else -> "Настройки пока не загрузились. Откройте раздел чуть позже."
                }))
                if (current.backpackObscured) add(line("На спине уже есть украшение. Переместите рюкзак, чтобы он стал виден.", GOLD))
                if (notice != null) add(view.panel(notice))
            }
            val actions = buildList {
                if (current.backpack.available && current.storageReady) {
                    add(toggle("show_own", "Видеть свой рюкзак", !prefs.hideOwnBackpack, "Свой рюкзак можно скрыть из виду.") {
                        changeWardrobe("visibility", ::visibility) {
                            wardrobe.preferences(player, current, prefs.copy(hideOwnBackpack = !prefs.hideOwnBackpack))
                        }
                    })
                    add(toggle("show_others", "Видеть чужие рюкзаки", !prefs.hideOtherBackpacks, "Рюкзаки других игроков.") {
                        changeWardrobe("visibility", ::visibility) {
                            wardrobe.preferences(player, current, prefs.copy(hideOtherBackpacks = !prefs.hideOtherBackpacks))
                        }
                    })
                }
                if (current.particles.available) add(particleToggle(current.particles, "visibility", ::visibility))
            }
            display("visibility", title("Видимость"), body, actions, columns = 1) { visibility() }
        }

        private fun looks(notice: Component? = null) {
            val current = wardrobe.snapshot(player)
            val body = buildList {
                if (current.storageReady) {
                    add(view.facts(*current.slots.mapIndexed { slot, look ->
                        "Образ ${slot + 1}" to (look?.name ?: if (current.slotValues[slot] == null) "Свободно" else "Не удалось прочитать")
                    }.toTypedArray()))
                    if (!current.canSave) add(view.prose(when {
                        !current.cosmetics.available || !current.particles.available || !current.backpack.available ->
                            "Чтобы сохранить образ, дождитесь загрузки всех разделов гардероба."
                        current.particles.activeCount > 0 && current.wornLook().particle == null ->
                            "Для сохранения образа выберите один набор из коллекции или снимите эффекты."
                        else -> "Не удалось сохранить такое сочетание. Проверьте доступ к украшениям и эффектам."
                    }))
                } else add(view.prose("Ваши образы пока не загрузились. Повторите чуть позже."))
                if (notice != null) add(view.panel(notice))
            }
            val actions = buildList {
                if (current.storageReady) current.slots.forEachIndexed { slot, look ->
                    if (look != null) add(button("slot_$slot", "Образ ${slot + 1} ›", look.name, VIOLET) { look(look, slot) })
                    else if (current.canSave && current.slotValues[slot] == null)
                        add(button("slot_$slot", "Сохранить в ячейку ${slot + 1} ›", color = VIOLET) { editSlot(slot, null, false) })
                }
                if (current.themes.isNotEmpty()) add(button("themes", "Готовые образы ›", color = GOLD) { themes() })
                if (!current.storageReady) add(retry { looks() })
            }
            display("looks", title("Образы"), body, actions) { looks() }
        }

        private fun themes() {
            val current = wardrobe.snapshot(player)
            val body = listOf(view.prose(if (current.backpack.design == null)
                "Наденьте рюкзак, и к каждому образу добавится своя модель. Уже сейчас можно выбрать эффект и доступные украшения."
            else "В каждом образе есть эффект и модель рюкзака. Украшения добавятся, если они у вас открыты."))
            val actions = current.themes.mapIndexed { index, look ->
                val details = listOfNotNull(WardrobeCollection.effects[look.particle], look.design?.label).joinToString(" · ")
                val entry = button("theme_$index", "${look.name} ›", details) { look(look, null) }
                val icon = look.particle?.let(WardrobeCollection::effectIcon)
                if (icon == null) entry else entry.copy(label = view.marker(icon.lowercase(), entry.label, icon == "CHERRY_SAPLING"))
            }
            display("looks.themes", title("Готовые образы"), body, actions) { themes() }
        }

        private fun look(captured: WardrobeLook, slot: Int?) {
            val current = wardrobe.snapshot(player)
            val look = if (slot != null) current.slots.getOrNull(slot) else current.themes.firstOrNull { it.name == captured.name }
            if (look == null || slot != null && look != captured) return looks(configured("changed"))
            val blocked = wardrobe.blocked(current, look)
            val body = buildList {
                val rows = buildList {
                    val extras = look.cosmetics.map { id ->
                        current.cosmetics.entries.firstOrNull { it.entry.id == id }?.entry?.name ?: "Недоступный предмет"
                    }
                    if (extras.isNotEmpty() || !look.theme) add("Украшения" to extras.joinToString(", ").ifEmpty { "Нет" })
                    if (look.design != null) add("Рюкзак" to look.design.label)
                    if (look.position != null) add("Положение" to look.position.label)
                    if (look.particle == null) add("Эффекты" to "Нет")
                }
                if (look.particle != null) add(view.effect(look.particle, WardrobeCollection.effects[look.particle] ?: "Эффект недоступен"))
                if (rows.isNotEmpty()) add(view.facts(*rows.toTypedArray()))
                val target = look.target(current.cosmetics)
                val removing = current.cosmetics.entries.filter { it.equipped && it.entry.id !in target }.map { it.entry.name }
                val explanation = buildList {
                    if (removing.isNotEmpty()) add("Снимутся украшения — ${removing.joinToString(", ")}.")
                    if (current.particles.activeCount > 0 && current.wornLook().particle != look.particle)
                        add(if (look.particle == null) "Текущие эффекты снимутся." else "Набор заменит текущие эффекты.")
                    if (look.design == null && current.backpack.design != null) add("Рюкзак останется без изменений.")
                    if (look.theme && current.backpack.design == null) add("Наденьте рюкзак, чтобы добавить к образу тематическую модель.")
                }
                if (explanation.isNotEmpty()) add(view.prose(explanation.joinToString(" ")))
                if (blocked != null) add(view.panel(text(blocked, GOLD)))
            }
            val actions = buildList {
                if (blocked == null) add(button("apply_look", "Применить образ", color = GREEN) {
                    changeWardrobe("looks.card", ::looks) { wardrobe.apply(player, current, look) }
                })
                if (slot != null && current.storageReady) {
                    if (current.canSave && current.wornLook() != look) add(button("replace", "Заменить текущим ›", color = VIOLET) {
                        editSlot(slot, look, false)
                    })
                    add(button("remove_look", "Удалить образ ›", color = RED) { editSlot(slot, look, true) })
                }
            }
            display("looks.card", title(look.name), body, actions) { look(look, slot) }
        }

        private fun editSlot(slot: Int, previous: WardrobeLook?, delete: Boolean) {
            val current = wardrobe.snapshot(player)
            if (!current.storageReady || current.slots.getOrNull(slot) != previous ||
                previous == null && current.slotValues.getOrNull(slot) != null || !delete && !current.canSave)
                return looks(configured("changed"))
            val action = when { delete -> "Удалить образ"; previous != null -> "Заменить образ"; else -> "Сохранить образ" }
            val body = buildList {
                if (!delete) add(summary(current))
                add(view.prose(when {
                    delete -> "Из ячейки ${slot + 1} исчезнет «${previous?.name}». На персонаже всё останется как сейчас."
                    previous != null -> "В ячейке ${slot + 1} текущий образ заменит «${previous.name}»."
                    else -> "Сохранить то, что сейчас надето, в ячейку ${slot + 1}?"
                }))
            }
            val commit = button(if (delete) "delete" else "save", action, color = if (delete) RED else GREEN) {
                changeWardrobe("looks.edit", ::looks) {
                    if (delete) wardrobe.delete(player, current, slot) else wardrobe.save(player, current, slot)
                }
            }
            display("looks.edit", title("$action ${slot + 1}"), body, listOf(commit)) { editSlot(slot, previous, delete) }
        }

        private fun changeWardrobe(id: String, result: (Component?) -> Unit, operation: () -> CompletableFuture<String>) =
            change(id, result) { operation().thenApply { text(it) } }

        /** The loading visit replaces the clicked card. Late completions cannot revive a dismissed visit. */
        private fun change(id: String, result: (Component?) -> Unit, operation: () -> CompletableFuture<Component>) {
            val token = display(id, configured("title"), listOf(panel("effects-loading")), emptyList()) { result(null) }
            val future = runCatching(operation).getOrElse { CompletableFuture.failedFuture(it) }
            future.whenCompleteSync(tasks) { message, error ->
                if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
                result(if (error == null && message != null) message
                    else text("Не удалось подтвердить изменение. Проверьте, что сейчас надето.", GOLD))
            }
        }

        private fun display(
            id: String,
            title: Component,
            body: List<PaperDialogBody>,
            buttons: List<PaperDialogButton>,
            page: Page? = null,
            columns: Int = 2,
            reopen: (Int) -> Unit,
        ): Long {
            val number = page?.number ?: 0
            val token = navigation.visit(player) { reopen(number) }
            val heading = if (page != null && page.total > 1)
                title.append(text("  ·  ${number + 1} / ${page.total}")) else title
            val screen = PaperDialogScreen(
                id = if (id.isEmpty()) "help.cosmetics" else "help.cosmetics.$id",
                title = view.title(heading), body = body, buttons = buttons, columns = columns,
                exitButton = button("back", "‹ Назад", "Вернуться на предыдущий экран.", action = returnTo).copy(width = 200),
            )
            val paged = if (page == null) screen else PaperDialogNavigation.bottom(screen,
                if (number > 0) PaperDialogNavigation.previous(button("previous", "Предыдущая страница") {
                    reopen(number - 1)
                }, text("Предыдущая страница")) else null,
                if (number + 1 < page.total) PaperDialogNavigation.next(button("next", "Следующая страница") {
                    reopen(number + 1)
                }, text("Следующая страница")) else null)
            val width = when { columns == 3 -> 152; page != null -> 236; else -> 202 }
            show(player, paged.copy(buttons = paged.buttons.map { it.copy(width = width) }))
            return token
        }
    }

    private class Page(requested: Int, size: Int, pageSize: Int = 10) {
        val total = ((size + pageSize - 1) / pageSize).coerceAtLeast(1)
        val number = requested.coerceIn(0, total - 1)
        val indices = number * pageSize until minOf((number + 1) * pageSize, size)
        fun <T> slice(items: List<T>) = items.slice(indices)
    }

    private fun title(value: String) = text(value, PINK)
    private fun line(value: String, color: Int = WardrobeView.PROSE) = PaperDialogBody(text(value, color), WardrobeView.WIDTH)
    private fun panel(key: String, vararg values: Pair<String, String>) = view.panel(configured(key, *values))

    private fun configured(key: String, vararg values: Pair<String, String>): Component = miniMessage.deserialize(
        settings.text("cosmetics-$key"), TagResolver.resolver(values.map { (name, value) -> Placeholder.unparsed(name, value) }),
    ).decoration(TextDecoration.ITALIC, false)

    private fun choice(id: String, name: String, selected: Boolean, locked: Boolean, tooltip: String, action: () -> Unit) =
        button(id, when { selected -> "✔ $name ›"; locked -> "[Недоступно] $name ›"; else -> "$name ›" },
            tooltip, if (selected) GREEN else WHITE, action)

    private fun selection(id: String, name: String, selected: Boolean, action: () -> Unit) =
        button(id, if (selected) "✔ $name" else name, color = if (selected) GREEN else WHITE, action = action)

    private fun toggle(id: String, name: String, enabled: Boolean, tip: String, action: () -> Unit) =
        button(id, if (enabled) "✔ $name" else "○ $name", tip, if (enabled) GREEN else WHITE, action)

    private fun retry(action: () -> Unit) = button("retry", "Повторить", action = action)
    private fun button(id: String, name: String, tip: String = "", color: Int = WHITE, action: () -> Unit) =
        PaperDialogButton(PaperDialogActionId.of(id), text(name, color), text(tip), onClick = { if (active) action() })

    override fun close() {
        active = false
        tasks.close()
        wardrobe.close()
        particles.close()
    }
}
