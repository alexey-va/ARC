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
import ru.arc.backpacks.backpackCapacity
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
import ru.arc.cosmetics.SkinChoice
import ru.arc.cosmetics.SkinResult
import ru.arc.cosmetics.WardrobeCollection
import ru.arc.cosmetics.WardrobeLook
import ru.arc.cosmetics.WardrobeParticlesGateway
import ru.arc.cosmetics.WardrobeService
import ru.arc.cosmetics.WardrobeSkins
import ru.arc.cosmetics.WardrobeSnapshot
import ru.arc.helpcenter.WardrobeView.Companion.GOLD
import ru.arc.helpcenter.WardrobeView.Companion.GREEN
import ru.arc.helpcenter.WardrobeView.Companion.PINK
import ru.arc.helpcenter.WardrobeView.Companion.RED
import ru.arc.helpcenter.WardrobeView.Companion.VIOLET
import ru.arc.helpcenter.WardrobeView.Companion.WHITE
import ru.arc.helpcenter.WardrobeView.Companion.text
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogNavigation
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.menu.PaperDialogTextInput
import java.util.concurrent.CompletableFuture

/** One native flow. Each card captures its target, and each return reads the providers again. */
internal class HelpCenterCosmeticsController(
    private val settings: HelpCenterSettings,
    private val navigation: HelpCenterNavigation,
    private val show: (Player, PaperDialogScreen) -> Unit,
    private val cosmetics: CosmeticsCoreGateway,
    private val particles: WardrobeParticlesGateway,
    private val wardrobe: WardrobeService = WardrobeService(cosmetics, particles),
    private val skins: WardrobeSkins = WardrobeSkins.Unavailable,
) : AutoCloseable {
    private val view = WardrobeView(settings)
    private val miniMessage = MiniMessage.miniMessage()
    private val tasks = LifecycleTaskScope()
    private var active = true

    fun canOpen(player: Player): Boolean = skins.allowed(player) || cosmetics.canOpen(player) || particles.snapshot(player).available ||
        wardrobe.snapshot(player).backpack.available

    fun open(player: Player, returnTo: () -> Unit) = Visit(player, returnTo).root()

    fun openSkins(player: Player, returnTo: () -> Unit) = Visit(player, returnTo, directSkins = true).skinCatalog()

    private inner class Visit(
        private val player: Player,
        private val returnTo: () -> Unit,
        private val directSkins: Boolean = false,
    ) {
        // A command can lead to the wardrobe and then back into its own child tab.
        // Core must keep that real wardrobe visit when it recognizes a returning screen.
        private val skinCatalogId = if (directSkins) "skins.direct" else "skins"

        fun root() {
            val current = wardrobe.snapshot(player)
            val index = WardrobeIndex(current)
            val clothes = current.cosmetics
            val readFailed = !clothes.available && cosmetics.canOpen(player)
            val body = buildList {
                if (clothes.available || current.backpack.available || current.particles.available) add(summary(current))
                if (index.total > 0) add(view.progress(index.progressLabel, index.unlocked, index.total))
                if (readFailed) add(panel("unavailable"))
                if (clothes.available && !clothes.worldAllowed) add(panel("world"))
            }
            fun destination(id: String, name: String, symbol: String, tip: String, color: Int = WHITE, action: () -> Unit) =
                button(id, "$name ›", tip, color, action).let { it.copy(label = view.marker(symbol, it.label)) }
            val buttons = buildList {
                if (clothes.available) for (category in CosmeticCategory.entries) {
                    val options = clothes.entries.filter { !it.entry.retired && it.entry.category == category }
                    if (options.isEmpty()) continue
                    add(destination("category_${category.key}", category.caption, category.sprite,
                        "Открыто ${options.count { it.owned }} из ${options.size}") { catalog(category) })
                }
                if (current.particles.available) add(destination("effects", "Эффекты", "amethyst_shard", "Выберите эффект и настройте видимость частиц.") { effects() })
                if (current.backpack.available) add(destination("backpacks", "Рюкзаки", "bundle", "Модель, положение и видимость рюкзака.") { backpacks() })
                if (skins.allowed(player)) add(button("skins", "Скины ›", "Выбрать готовый скин или найти игрока по нику.") { skinCatalog() })
                if (clothes.available && (current.canSave || current.slots.any { it != null } || current.themes.isNotEmpty()))
                    add(destination("looks", "Образы", "armor_stand", "Сохраните свой образ или подберите готовый.", VIOLET) { looks() })
                else if (current.particles.available && current.themes.isNotEmpty())
                    add(destination("looks", "Образы", "armor_stand", "Выберите готовый образ.", VIOLET) { looks() })
                if (index.total > 0) add(destination("collection", "Коллекция", "book", "Что уже открыто и как получить остальное.", VIOLET) { collection() })
                if (current.backpack.available && current.storageReady || current.particles.available)
                    add(destination("visibility", "Видимость", "ender_eye", "Выберите, что видеть в игре.") { visibility() })
                if (clothes.available && clothes.entries.any { it.equipped })
                    add(destination("equipped", "Сейчас надето", "leather_chestplate", "Выберите предмет, чтобы снять его.") { catalog(null) })
                if (readFailed) add(retry { root() })
            }
            display("", configured("title"), body, buttons, columns = if (buttons.size >= 6) 3 else 2) { root() }
        }

        private var skinPage = 0

        fun skinCatalog(notice: Component? = null) {
            val allowed = skins.allowed(player)
            val presets = if (allowed) skins.presets() else emptyList()
            val page = Page(skinPage, presets.size, pageSize = 12)
            skinPage = page.number
            fun turn(target: Int) {
                skinPage = target
                skinCatalog()
            }
            val body = when {
                !allowed -> view.skinNotice(SkinResult.DENIED)
                notice != null -> notice
                presets.isEmpty() -> text("Готовых скинов пока нет.")
                else -> text("Выбранный скин сразу заменит текущий.")
            }
            val actions = buildList {
                page.indices.forEach { index ->
                    val preset = presets[index]
                    val action = button("skin_$index", preset.name, "Надеть скин «${preset.name}».") {
                        applySkin(skinCatalogId, SkinChoice.Preset(preset.id))
                    }
                    add(action.copy(label = view.skinLabel(preset, action.label)))
                }
                if (allowed) {
                    add(button("skin_nickname", "По нику ›", "Взять скин игрока Minecraft.", WHITE) { skinForm(upload = false) })
                    if (skins.canUpload(player)) add(button("skin_upload", "Свой скин ›",
                        "Загрузить PNG в личном кабинете или вставить ссылку.", WHITE) { skinForm(upload = true) })
                    if (skins.canClear(player)) add(button("skin_reset", "Сбросить ›", "Вернуть исходный скин.", RED) { resetSkin() })
                }
                if (page.total > 1) {
                    val previous = (page.number + page.total - 1) % page.total
                    val next = (page.number + 1) % page.total
                    // Keep the wardrobe between arrows. Generic previous/next actions are regrouped by the menu presenter.
                    add(button("skin_previous", "‹ Страница ${previous + 1}") { turn(previous) })
                    add(button("skin_wardrobe", "В гардероб") { if (directSkins) returnTo() else root() })
                    add(button("skin_next", "Страница ${next + 1} ›") { turn(next) })
                } else if (directSkins) add(button("skin_wardrobe", "В гардероб", action = returnTo))
            }
            val caption = if (page.total > 1) "Скины  ·  ${page.number + 1} / ${page.total}" else "Скины"
            display(skinCatalogId, title(caption), listOf(view.panel(body)), actions, columns = 3) { skinCatalog() }
        }

        private fun skinForm(upload: Boolean, initial: String = "", error: Component? = null) {
            if (!skins.allowed(player) || upload && !skins.canUpload(player)) return skinCatalog(view.skinNotice(SkinResult.DENIED))
            val id = if (upload) "skins.upload" else "skins.nickname"
            val field = PaperDialogTextInput(
                PaperDialogInputId.of(if (upload) "url" else "nickname"),
                text(if (upload) "Или вставьте прямую HTTPS-ссылку на PNG" else "Ник игрока Minecraft"),
                initial = initial, maxLength = if (upload) 512 else 16,
            )
            val body = buildList {
                if (upload) add(view.skinUpload())
                else if (error == null) add(view.prose("От 3 до 16 знаков. Латиница, цифры и «_»."))
                if (error != null) add(view.panel(error))
            }
            val submit = PaperDialogButton(PaperDialogActionId.of("skin_apply"),
                text(if (upload) "Применить по ссылке" else "Применить по нику", GREEN), onClick = { context ->
                    if (active) {
                        val value = context.text(field.id).orEmpty()
                        val choice = if (upload) SkinChoice.Upload(value) else SkinChoice.Nickname(value)
                        applySkin(id, choice) { skinForm(upload, value.take(field.maxLength), it) }
                    }
                })
            display(id, title(if (upload) "Свой скин" else "Скин по нику"), body, listOf(submit), input = field) {
                skinForm(upload, initial)
            }
        }

        private fun resetSkin() {
            if (!skins.canClear(player)) return skinCatalog(view.skinNotice(SkinResult.DENIED))
            val action = button("skin_clear", "Сбросить скин", color = RED) { applySkin("skins.reset", SkinChoice.Clear) }
            display("skins.reset", title("Сбросить скин"), listOf(view.prose("Вернуть исходный скин вместо выбранного?")),
                listOf(action)) { resetSkin() }
        }

        private fun applySkin(id: String, choice: SkinChoice, retry: (Component?) -> Unit = ::skinCatalog) {
            if (!skins.allowed(player) || choice is SkinChoice.Upload && !skins.canUpload(player) ||
                choice == SkinChoice.Clear && !skins.canClear(player)) return skinCatalog(view.skinNotice(SkinResult.DENIED))
            submitChange(id, title("Скины"), { retry(null) }, { skins.apply(player, choice) }) { result ->
                val message = view.skinNotice(result ?: SkinResult.UNAVAILABLE)
                when (result) {
                    SkinResult.APPLIED, SkinResult.CLEARED, SkinResult.SAVED, SkinResult.DENIED -> skinCatalog(message)
                    else -> retry(message)
                }
            }
        }

        private fun summary(current: WardrobeSnapshot): WardrobeView.Section {
            val pack = current.backpack
            val worn = buildList {
                if (current.cosmetics.available) for (category in CosmeticCategory.entries) {
                    val name = when (category) {
                        CosmeticCategory.HAT -> "Голова"
                        CosmeticCategory.BODY -> "На спине"
                        CosmeticCategory.BALLOON -> "Спутники"
                    }
                    add(name to abbreviated(current.cosmetics.equipped(category).filterNot { it.entry.retired }.map { it.entry.name }))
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
                    if (pack.design != null) add(when {
                        current.preferences.hideOwnBackpack -> "Для меня" to "Скрыт"
                        current.backpackObscured -> "Для меня" to "Скрыт украшением"
                        else -> "Положение" to pack.position.label
                    })
                }
                if (current.particles.available) add("Частицы" to activeEffects(current.particles))
            }
            return view.summary(worn, extrasTitle, extras)
        }

        private fun activeEffects(snapshot: ParticlePresetsSnapshot): String {
            val names = snapshot.selectedNames()
            return if (names.isEmpty() && snapshot.activeCount > 0) "Прежний эффект" else abbreviated(names)
        }

        private fun ParticlePresetsSnapshot.selectedNames(except: String? = null) =
            presets.filter { it.active && it.id != except }.map { it.name }

        private fun ParticlePresetsSnapshot.slots() = "Выбрано" to "$activeCount из $limit"

        private fun abbreviated(names: List<String>): String = when (names.size) {
            0 -> "Нет"
            1 -> names.first()
            else -> "${names.first()} +${names.size - 1}"
        }

        private fun catalog(category: CosmeticCategory?, requested: Int = 0, blocks: Boolean? = null) {
            val snapshot = wardrobe.snapshot(player).cosmetics
            val entries = snapshot.entries.filter {
                if (category == null) it.equipped
                else !it.entry.retired && it.entry.category == category && (blocks == null || blocks == it.entry.isBlock)
            }.sortedWith(compareByDescending<CosmeticOption> { it.equipped }.thenByDescending { it.owned }.thenBy { it.entry.name })
            if (snapshot.available && category == CosmeticCategory.BALLOON && blocks == null &&
                entries.any { it.entry.isBlock } && entries.any { !it.entry.isBlock }) {
                val choices = listOf(false, true).map { group ->
                    val groupItems = entries.filter { it.entry.isBlock == group }
                    val name = if (group) "Летающие блоки" else "Шары и змеи"
                    val action = button(if (group) "blocks" else "balloons", "$name  ·  ${groupItems.size} ›",
                        "Открыто ${groupItems.count { it.owned }} из ${groupItems.size}") { catalog(category, blocks = group) }
                    action.copy(label = view.marker(if (group) "diamond_block" else "lead", action.label, group))
                }
                display("catalog.balloon", title(category.caption),
                    listOf(view.facts("Сейчас с вами" to abbreviated(entries.filter { it.equipped }.map { it.entry.name })),
                        view.progress("Открыто спутников", entries.count { it.owned }, entries.size)),
                    choices) { catalog(category) }
                return
            }
            val page = Page(requested, entries.size)
            val visible = page.slice(entries)
            val allLocked = visible.isNotEmpty() && visible.none { it.owned || it.equipped }
            val name = when (blocks) {
                true -> "Летающие блоки"
                false -> "Шары и змеи"
                null -> category?.caption ?: "Сейчас надето"
            }
            val body = buildList {
                when {
                    !snapshot.available -> add(panel("unavailable"))
                    entries.isEmpty() -> add(panel("empty-category"))
                    category == null -> add(view.prose("Выберите украшение, чтобы снять его."))
                    else -> {
                        val equipped = snapshot.equipped(category)
                        val rows = buildList {
                            add("Надето" to abbreviated(equipped.filterNot { it.entry.retired }.map { it.entry.name }))
                            add("Занято мест" to "${equipped.size} из ${snapshot.limits.getValue(category)}")
                            if (allLocked) add("На странице" to "Нет открытых предметов")
                        }
                        add(view.facts(*rows.toTypedArray()))
                        add(view.progress("Открыто", entries.count { it.owned }, entries.size))
                    }
                }
            }
            val actions = buildList {
                if (snapshot.available) visible.forEachIndexed { index, option ->
                    val entry = option.entry
                    val locked = !option.owned && !option.equipped
                    val tip = when {
                        locked -> WardrobeCollection.hint(entry.id)
                        option.equipped -> "Уже надето. Можно снять."
                        else -> WardrobeCollection.description(entry.id)
                    }
                    val action = choice("item_$index", entry.name, option.equipped, locked && !allLocked, tip) { item(entry) }
                    add(action.copy(label = view.itemLabel(entry, action.label)))
                }
                if (!snapshot.available) add(retry { catalog(category, page.number, blocks) })
            }
            val id = "catalog.${category?.key ?: "equipped"}" + when (blocks) { true -> ".blocks"; false -> ".balloons"; null -> "" }
            display(id, title(name), body, actions, page) { catalog(category, it, blocks) }
        }

        private fun item(entry: CosmeticEntry, notice: Component? = null) {
            val snapshot = wardrobe.snapshot(player).cosmetics
            val option = snapshot.entries.firstOrNull { it.entry == entry }
            val replacing = if (option?.equipped == false) snapshot.replacements(entry) else emptyList()
            val mustRemove = entry.category == CosmeticCategory.HAT && replacing.any { !it.owned }
            val blocked = when {
                !snapshot.available -> "unavailable"
                option == null -> "changed"
                option.equipped -> null
                !option.owned -> "not-owned"
                !snapshot.worldAllowed -> "world"
                mustRemove -> "manual-removal"
                !snapshot.hasSlot(entry) -> "limit"
                else -> null
            }
            val body = buildList {
                if (snapshot.available && option != null) {
                    val state = when {
                        option.equipped -> "Надето"
                        option.owned -> "Открыто"
                        else -> "Ещё не открыто"
                    }
                    add(view.item(entry, "${entry.category.caption}  ·  $state"))
                    val description = WardrobeCollection.description(entry.id)
                    if (description.isNotBlank()) add(view.prose(description))
                }
                if (blocked == "not-owned") add(view.prose(WardrobeCollection.hint(entry.id)))
                else if (blocked == "manual-removal") add(line("Сначала снимите «${replacing.first().entry.name}». Повторно надеть этот убор пока нельзя.", GOLD))
                else if (blocked != null) add(panel(blocked))
                else if (replacing.isNotEmpty()) {
                    if (entry.category == CosmeticCategory.HAT) add(view.facts("Снимется" to replacing.single().entry.name))
                    else add(panel("wing-replace", "names" to replacing.joinToString(", ") { it.entry.name }))
                }
                if (option?.equipped == true && entry.category == CosmeticCategory.HAT)
                    add(view.prose("Вид от третьего лица — F5."))
                if (notice != null) add(view.panel(notice))
            }
            val actions = buildList {
                if (option != null && blocked == null) {
                    val equip = !option.equipped
                    add(button("change", if (equip) "Надеть" else "Снять", color = if (equip) GREEN else VIOLET) {
                        val result = cosmetics.change(player, entry, equip, snapshot)
                        // The provider no longer returns a retired bag once it has been removed.
                        if (entry.retired && !equip && result == CosmeticChange.APPLIED) return@button catalog(null)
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
            val readFailed = !current.cosmetics.available && cosmetics.canOpen(player)
            val missing = index.missingEffects.entries.toList()
            val page = Page(requested, missing.size + index.missingItems.size, 8)
            val body = buildList {
                if (index.total > 0) {
                    add(view.progress(index.progressLabel, index.unlocked, index.total))
                    if (index.rows.size > 1) add(view.facts(*index.rows.map { it.caption to "${it.owned} / ${it.total}" }.toTypedArray()))
                }
                if (readFailed) add(panel("unavailable"))
                if (!current.particles.available) add(panel("effects-unavailable"))
                if (index.total > index.unlocked) add(line(if (current.cosmetics.available)
                    "Выберите предмет или эффект, чтобы узнать, как его открыть."
                else "Выберите эффект, чтобы узнать, как его открыть."))
                else if (index.total > 0 && !readFailed && current.particles.available)
                    add(line("Коллекция собрана", GREEN))
            }
            val actions = buildList {
                for (i in page.indices) {
                    if (i < missing.size) {
                        val (id, name) = missing[i]
                        val action = button("effect_$i", "$name ›", WardrobeCollection.hint(id)) { lockedEffect(id, name) }
                        add(action.copy(label = view.effectLabel(id, action.label)))
                    } else {
                        val entry = index.missingItems[i - missing.size].entry
                        val action = button("item_$i", "${entry.name} ›", WardrobeCollection.hint(entry.id)) { item(entry) }
                        add(action.copy(label = view.itemLabel(entry, action.label)))
                    }
                }
                if (current.backpack.available && current.backpack.designs.isNotEmpty())
                    add(button("backpacks", "Модели рюкзака  ·  ${current.backpack.designs.size} ›",
                        "Все модели доступны с любым надетым рюкзаком. В счётчик коллекции они не входят.", GOLD) { backpacks() })
                if (readFailed || !current.particles.available) add(retry { collection(page.number) })
            }
            display("collection", title("Коллекция"), body, actions, page) { collection(it) }
        }

        private fun lockedEffect(id: String, name: String) {
            val snapshot = particles.snapshot(player)
            val now = snapshot.presets.firstOrNull { it.id == id }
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
                    val selection = if (snapshot.limit > 1 && snapshot.legacyId == null) snapshot.slots()
                        else "Сейчас" to activeEffects(snapshot)
                    add(view.facts(selection, "Частицы" to if (snapshot.visible) "Видны" else "Скрыты"))
                    if (presets.isEmpty()) add(panel("effects-empty"))
                }
                if (notice != null) add(view.panel(notice))
            }
            val actions = buildList {
                if (snapshot.available) {
                    page.slice(presets).forEachIndexed { index, preset ->
                        val action = choice("preset_$index", preset.name, preset.active, false,
                            WardrobeCollection.description(preset.id)) { preset(preset, page.number) }
                        add(action.copy(label = view.effectLabel(preset.id, action.label)))
                    }
                    if (snapshot.activeCount > 0) add(button("reset",
                        if (snapshot.activeCount > 1) "Снять все эффекты ›" else "Снять эффект ›", color = VIOLET) {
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
            val id = captured.id
            val combined = snapshot.available && preset != null && snapshot.limit > 1 && snapshot.legacyId == null
            val replacing = combined && snapshot.activeCount > 0 && preset?.active == false
            val reason = when {
                !snapshot.available -> "effects-unavailable"
                preset == null -> "not-owned"
                preset.active -> "effects-active"
                snapshot.legacyId != null -> "effects-legacy-replace"
                combined -> null
                snapshot.activeCount > 0 -> "effects-replace"
                else -> null
            }
            val body = buildList {
                if (preset != null) {
                    add(view.effect(id, "Эффект частиц"))
                    val description = WardrobeCollection.description(id)
                    if (description.isNotBlank()) add(view.prose(description))
                }
                if (reason != null) add(panel(reason))
                if (replacing) {
                    add(view.facts(snapshot.slots(), "Сейчас" to snapshot.selectedNames().joinToString(", ")))
                    if (snapshot.activeCount >= snapshot.limit) add(line("Все места заняты. Снимите один эффект или замените все.", GOLD))
                }
                if (snapshot.hasDormant() && preset?.active == false)
                    add(line("При замене снимутся и временно недоступные эффекты.", GOLD))
                if (snapshot.available && !snapshot.visible) add(line("Вы скрыли частицы. Включите их в разделе «Видимость».", GOLD))
                if (notice != null) add(view.panel(notice))
            }
            fun changePreset(operation: () -> CompletableFuture<ParticlePresetChange>) =
                changeParticles("preset", { result ->
                    if (page != null) effects(page, result) else preset(captured, null, result)
                }, operation)
            val actions = buildList {
                if (preset != null && snapshot.available) {
                    if (preset.active) {
                        if (combined && snapshot.activeCount > 1) add(button("remove_one", "Снять этот эффект", color = RED) {
                            changePreset { particles.removePreset(player, id, snapshot) }
                        })
                    } else {
                        if (replacing && snapshot.canAdd()) add(button("add_effect", "Добавить эффект", color = GREEN) {
                            changePreset { particles.addPreset(player, id, snapshot) }
                        })
                        val label = when {
                            snapshot.hasDormant() -> "Заменить все"
                            !replacing -> "Выбрать эффект"
                            snapshot.activeCount == 1 -> "Заменить текущий"
                            else -> "Заменить все"
                        }
                        add(button("apply", label, color = if (replacing) VIOLET else GREEN) {
                            changePreset { particles.applyPreset(player, id, snapshot) }
                        })
                    }
                }
            }
            display("preset", title(captured.name), body, actions) { preset(captured, page) }
        }

        private fun resetEffects(page: Int) {
            val snapshot = particles.snapshot(player)
            val multiple = snapshot.activeCount > 1
            val personalLooks = cosmetics.canOpen(player)
            val body = when {
                !snapshot.available -> panel("effects-unavailable")
                snapshot.activeCount == 0 -> panel("changed")
                snapshot.legacyId != null -> panel("effects-legacy-reset")
                multiple -> view.prose("Снимутся все выбранные эффекты — ${snapshot.selectedNames().joinToString(", ")}." +
                    if (personalLooks) " Сохранённые образы останутся доступны." else "")
                !personalLooks -> view.prose("Снять эффект «${activeEffects(snapshot)}»?")
                else -> panel("effects-reset-body", "effect" to activeEffects(snapshot), "count" to snapshot.activeCount.toString())
            }
            val actions = buildList {
                if (snapshot.available && snapshot.activeCount > 0) add(button("remove_effect",
                    if (multiple) "Снять все эффекты" else "Снять эффект", color = RED) {
                    changeParticles("effects.reset", { effects(page, it) }) { particles.reset(player, snapshot) }
                })
            }
            val heading = if (multiple) title("Снять все эффекты") else configured("effects-reset-title")
            val panels = buildList {
                add(body)
                if (snapshot.hasDormant()) add(line("Временно недоступные эффекты тоже снимутся.", GOLD))
            }
            display("effects.reset", heading, panels, actions) { resetEffects(page) }
        }

        private fun particleToggle(snapshot: ParticlePresetsSnapshot, id: String, result: (Component?) -> Unit) =
            toggle("visibility", "Видеть частицы", snapshot.visible, "Влияет только на то, что видите вы.") {
                changeParticles(id, result) { particles.setVisible(player, !snapshot.visible, snapshot) }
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
                        "Вместимость" to backpackCapacity(pack.size), "Свой рюкзак" to when {
                            !current.storageReady -> "Настройки загружаются"
                            current.preferences.hideOwnBackpack -> "Скрыт"
                            current.backpackObscured -> "Скрыт украшением"
                            else -> "Виден"
                        }))
                }
                if (current.backpackObscured && !current.preferences.hideOwnBackpack)
                    add(line("Смените положение рюкзака, чтобы его было видно.", GOLD))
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
                    current.particles.available -> "Эти настройки видны только вам. Если скрыть частицы, выбор эффектов сохранится."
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
            // Personal slots require a complete selection. Themes can still apply an effect and a pack design.
            if (!current.cosmetics.available) return themes(current, notice)
            val body = buildList {
                if (current.storageReady) {
                    add(view.facts(*current.slots.mapIndexed { slot, look ->
                        "Образ ${slot + 1}" to (look?.name ?: if (current.slotValues[slot] == null) "Свободно" else "Не удалось прочитать")
                    }.toTypedArray()))
                    if (!current.canSave) add(view.prose(when {
                        !current.particles.available || !current.backpack.available ->
                            "Чтобы сохранить образ, дождитесь загрузки всех разделов гардероба."
                        current.particles.activeCount > 1 ->
                            "В образе можно сохранить только один эффект. Оставьте один или снимите все."
                        current.particles.activeCount > 0 && current.wornLook().particle == null ->
                            "Для сохранения образа выберите эффект из коллекции или снимите прежний."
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

        private fun themes(current: WardrobeSnapshot = wardrobe.snapshot(player), notice: Component? = null) {
            val description = if (current.backpack.design == null)
                "Выберите эффект. Наденьте рюкзак, чтобы добавить к образу тематическую модель."
            else "В каждом образе есть эффект и модель рюкзака."
            val extras = if (current.cosmetics.available) " Украшения добавятся, если они у вас открыты." else ""
            val body = listOfNotNull(view.prose(description + extras), notice?.let(view::panel))
            val actions = current.themes.mapIndexed { index, look ->
                val details = listOfNotNull(WardrobeCollection.effects[look.particle], look.design?.label).joinToString(" · ")
                val entry = button("theme_$index", "${look.name} ›", details) { look(look, null) }
                if (look.particle == null) entry else entry.copy(label = view.effectLabel(look.particle, entry.label))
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
                    if (current.particles.legacyId == null && current.particles.activeCount > 1) {
                        val removed = current.particles.selectedNames(except = look.particle)
                        add(if (removed.size == 1) "Снимется эффект «${removed.single()}»."
                            else "Снимутся эффекты — ${removed.joinToString(", ")}.")
                    } else if (current.particles.legacyId == null && current.particles.activeCount > 0 && current.wornLook().particle != look.particle)
                        add(if (look.particle == null) "Текущий эффект снимется." else "Выбранный эффект заменит текущий.")
                    if (current.particles.hasDormant() && current.wornLook().particle != look.particle)
                        add("Временно недоступные эффекты тоже снимутся.")
                    if (look.design == null && current.backpack.design != null) add("Рюкзак останется без изменений.")
                    if (look.theme && current.backpack.design == null) add("Наденьте рюкзак, чтобы добавить к образу тематическую модель.")
                }
                if (explanation.isNotEmpty()) add(view.prose(explanation.joinToString(" ")))
                if (blocked != null) add(view.panel(text(blocked, GOLD)))
                else if (current.particles.legacyId != null)
                    add(panel(if (look.particle == null) "effects-legacy-reset" else "effects-legacy-replace"))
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

        private fun change(id: String, result: (Component?) -> Unit, operation: () -> CompletableFuture<Component>) {
            submitChange(id, configured("title"), { result(null) }, operation) {
                result(it ?: text("Не удалось подтвердить изменение. Проверьте, что сейчас надето.", GOLD))
            }
        }

        /** The loading visit replaces the clicked card. Late completions cannot revive a dismissed visit. */
        private fun <T> submitChange(
            id: String, heading: Component, reopen: () -> Unit, operation: () -> CompletableFuture<T>, result: (T?) -> Unit,
        ) {
            val token = display(id, heading, listOf(panel("effects-loading")), emptyList()) { reopen() }
            val future = runCatching(operation).getOrElse { CompletableFuture.failedFuture(it) }
            future.whenCompleteSync(tasks) { message, error ->
                if (!active || !player.isOnline || !navigation.isCurrent(player, token)) return@whenCompleteSync
                result(message.takeIf { error == null })
            }
        }

        private fun display(
            id: String,
            title: Component,
            body: List<WardrobeView.Section>,
            buttons: List<PaperDialogButton>,
            page: Page? = null,
            columns: Int = 2,
            input: PaperDialogTextInput? = null,
            reopen: (Int) -> Unit,
        ): Long {
            val number = page?.number ?: 0
            val token = navigation.visit(player) { reopen(number) }
            val heading = if (page != null && page.total > 1)
                title.append(text("  ·  ${number + 1} / ${page.total}")) else title
            // A 427px GUI needs 20px outside the body and 10px for the panel's native padding.
            // 394px splits exactly into both two and three columns with 2px gaps.
            val grid = 394
            fun cellWidth(count: Int) = (grid + 2) / count - 2
            val preferred = if (page == null) minOf(columns, buttons.size.coerceAtLeast(1)) else columns
            val required = buttons.maxOfOrNull(view::buttonWidth) ?: 0
            val fitting = (preferred downTo 1).firstOrNull { cellWidth(it) >= required } ?: 1
            val skinWidths = if (id == skinCatalogId || id.isEmpty() && buttons.any { it.id.value == "skins" })
                view.skinWidths(buttons, fitting) else null
            val usedColumns = skinWidths?.size ?: fitting
            val width = if (preferred == 1 && id.isNotEmpty() && page == null && required <= 300) 300 else cellWidth(usedColumns)
            val panelWidth = if (skinWidths != null) 288 else width * usedColumns + 2 * (usedColumns - 1)
            val screen = PaperDialogScreen(
                id = if (id.isEmpty()) "help.cosmetics" else "help.cosmetics.$id",
                title = view.title(heading), externalTitle = heading, body = view.card(body, panelWidth), buttons = buttons, columns = usedColumns,
                inputs = listOfNotNull(input),
                exitButton = if (id == "skins.direct") null
                    else button("back", "‹ Назад", "Вернуться на предыдущий экран.", action = returnTo).copy(width = 200),
            )
            val paged = if (page == null) screen else PaperDialogNavigation.bottom(screen,
                if (number > 0) PaperDialogNavigation.previous(button("previous", "Предыдущая страница") {
                    reopen(number - 1)
                }, text(if (usedColumns == 3) "Страница $number" else "Предыдущая страница")) else null,
                if (number + 1 < page.total) PaperDialogNavigation.next(button("next", "Следующая страница") {
                    reopen(number + 1)
                }, text(if (usedColumns == 3) "Страница ${number + 2}" else "Следующая страница")) else null)
            val controls = if (skinWidths != null) view.skinGrid(paged.buttons, skinWidths)
                else paged.buttons.map { view.button(it.copy(width = width)) }
            show(player, paged.copy(buttons = controls))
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
    private fun line(value: String, color: Int = WardrobeView.PROSE) = view.panel(text(value, color))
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
