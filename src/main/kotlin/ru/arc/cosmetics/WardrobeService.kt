package ru.arc.cosmetics

import org.bukkit.entity.Player
import ru.arc.backpacks.BackpackDesign
import ru.arc.backpacks.BackpackPosition
import ru.arc.backpacks.BackpackWardrobe
import ru.arc.core.LifecycleTaskScope
import ru.arc.hooks.HookRegistry
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level
import java.util.logging.Logger

/** Orchestrates the existing providers. All Bukkit reads, including readback after asynchronous saves, run on the owner thread. */
internal class WardrobeService(
    private val cosmetics: CosmeticsCoreGateway,
    private val particles: PlayerParticlesGateway,
) : AutoCloseable {
    private val tasks = LifecycleTaskScope()
    private val busy = ConcurrentHashMap.newKeySet<UUID>()
    private var closed = false

    fun snapshot(player: Player): WardrobeSnapshot {
        val clothes = cosmetics.collection(player)
        val effects = particles.snapshot(player)
        val pack = BackpackWardrobe.snapshot(player)
        val meta = HookRegistry.luckPermsHook?.cachedMetaLookup(player.uniqueId)
        val values = List(WardrobeLook.SLOT_COUNT) { meta?.invoke(WardrobeLook.key(it)) }
        val slots = values.map { WardrobeLook.decode(it, clothes) }
        val preferences = WardrobePreferences.from(meta?.invoke(WardrobePreferences.KEY))
        val current = WardrobeSnapshot(clothes, effects, pack, slots,
            WardrobeCollection.themes(clothes, pack.design != null), preferences,
            pack.design != null && pack.position == BackpackPosition.BACK && WardrobeVisibility.blockedBy(clothes.equippedIds()),
            canSave = false, storageReady = meta != null, slotValues = values)
        val canSave = meta != null && pack.available && clothes.available && effects.available &&
            (effects.activeCount == 0 || effects.outfitPreset() != null) &&
            current.wornLook().let { it.encode() != null && blocked(current, it) == null }
        return current.copy(canSave = canSave)
    }

    fun blocked(snapshot: WardrobeSnapshot, look: WardrobeLook): String? {
        val bag = snapshot.backpack
        if (look.design != null) {
            if (!bag.available) return "Рюкзак загружается. Обновите гардероб."
            if (bag.design == null) return "Сначала наденьте рюкзак."
            if (look.design !in bag.designs) return "Модель рюкзака сейчас недоступна."
        }
        val effects = snapshot.particles
        if (!effects.available) return "Эффекты пока недоступны."
        if (!effects.presetsReplaceActive) return "Изменился режим эффектов. Выберите эффект отдельно."
        if (look.particle != null && effects.resolvePreset(look.particle) == null)
            return "Проверьте доступ к эффекту «${WardrobeCollection.effects[look.particle] ?: "Неизвестный"}»."
        if (look.theme && look.cosmetics.isEmpty()) return null
        val target = look.target(snapshot.cosmetics)
        return when (cosmetics.canApply(snapshot.cosmetics, target)) {
            CosmeticChange.APPLIED -> null
            CosmeticChange.WORLD -> "В этом мире нельзя менять украшения."
            CosmeticChange.LIMIT -> "Сначала освободите место для украшений."
            CosmeticChange.NOT_OWNED -> {
                val missing = snapshot.cosmetics.entries.firstOrNull { !it.owned && it.entry.id in target }
                if (missing == null) "Проверьте доступ к украшениям и предметы в инвентаре."
                else "Недоступно «${missing.entry.name}». ${WardrobeCollection.hint(missing.entry.id)}"
            }
            else -> "Не удалось проверить украшения. Обновите гардероб."
        }
    }

    fun save(player: Player, expected: WardrobeSnapshot, slot: Int) = editSlot(player, expected, slot, false)
    fun delete(player: Player, expected: WardrobeSnapshot, slot: Int) = editSlot(player, expected, slot, true)

    private fun editSlot(player: Player, expected: WardrobeSnapshot, slot: Int, delete: Boolean) =
        guarded(player) {
            val current = snapshot(player)
            if (slot !in current.slotValues.indices || slot !in expected.slotValues.indices ||
                current.slotValues[slot] != expected.slotValues[slot] || !current.storageReady ||
                (current.slotValues[slot] != null && current.slots[slot] == null)) return@guarded answer(CHANGED)
            val value = if (delete) {
                if (current.slots[slot] == null) return@guarded answer(CHANGED)
                null
            } else {
                if (!expected.canSave || !current.canSave || !expected.sameSelection(current)) return@guarded answer(CHANGED)
                current.wornLook().encode() ?: return@guarded answer(CHANGED)
            }
            write(player, WardrobeLook.key(slot), value, if (delete) "Образ удалён." else "Образ сохранён.")
        }

    fun preferences(player: Player, expected: WardrobeSnapshot, value: WardrobePreferences) = guarded(player) {
        if (snapshot(player).preferences != expected.preferences) return@guarded answer(CHANGED)
        write(player, WardrobePreferences.KEY, value.encode(), "Видимость изменена.")
    }

    private fun write(player: Player, key: String, value: String?, success: String): CompletableFuture<String> {
        val hook = HookRegistry.luckPermsHook ?: return answer(UNAVAILABLE)
        val id = player.uniqueId
        return hook.setMeta(id, key, value).thenCompose {
            tasks.callSync {
                if (!player.isOnline || hook.getCachedMeta(id, key) != value) return@callSync UNCERTAIN
                if (key == WardrobePreferences.KEY) WardrobeVisibility.invalidate(player)
                success
            }
        }
    }

    fun design(player: Player, expected: WardrobeSnapshot, design: BackpackDesign) = guarded(player) {
        answer(if (BackpackWardrobe.changeDesign(player, expected.backpack, design)) "Новый облик — «${design.label}»." else CHANGED)
    }

    fun position(player: Player, expected: WardrobeSnapshot, position: BackpackPosition) = guarded(player) {
        BackpackWardrobe.changePosition(player, expected.backpack, position).thenApply { if (it) "Положение изменено." else CHANGED }
    }

    fun apply(player: Player, expected: WardrobeSnapshot, look: WardrobeLook) = guarded(player) {
        val current = snapshot(player)
        if (!expected.sameSelection(current) || look !in expected.themes && look !in expected.slots ||
            look !in current.themes && look !in current.slots) return@guarded answer(CHANGED)
        blocked(current, look)?.let { return@guarded answer(it) }
        val before = current.particles
        val preset = look.particle?.let { before.resolvePreset(it) }
        if (look.particle != null && expected.particles.resolvePreset(look.particle) != preset) return@guarded answer(CHANGED)
        val change = when {
            preset != null && !preset.active -> particles.applyPreset(player, preset.id, before)
            preset == null && before.activeCount > 0 -> particles.reset(player, before)
            else -> CompletableFuture.completedFuture(ParticlePresetChange(true, before))
        }
        change.thenCompose { result ->
            if (!result.applied) return@thenCompose answer(UNCERTAIN)
            tasks.callSync { finishLook(player, look, current) }.thenCompose { it }
        }
    }

    private fun finishLook(player: Player, look: WardrobeLook, before: WardrobeSnapshot): CompletableFuture<String> {
        if (!player.isOnline || player.isDead) return answer(UNCERTAIN)
        val now = snapshot(player)
        if (look !in now.themes && look !in now.slots ||
            now.backpack != before.backpack || now.cosmetics.equippedIds() != before.cosmetics.equippedIds() ||
            blocked(now, look) != null || !matchesEffects(now, look)) return answer(UNCERTAIN)
        val target = look.target(now.cosmetics)
        if (target != now.cosmetics.equippedIds()) {
            val result = cosmetics.applySet(player, target, now.cosmetics)
            WardrobeVisibility.invalidate(player)
            if (result != CosmeticChange.APPLIED) return answer(UNCERTAIN)
        }
        val pack = now.backpack
        if (look.design != null && pack.design != look.design &&
            !BackpackWardrobe.changeDesign(player, pack, look.design)) return answer(UNCERTAIN)
        val worn = BackpackWardrobe.snapshot(player)
        val move = if (look.position != null && worn.position != look.position) {
            if (worn.design != look.design) return answer(UNCERTAIN)
            BackpackWardrobe.changePosition(player, worn, look.position)
        } else CompletableFuture.completedFuture(true)
        return move.thenCompose { ok ->
            tasks.callSync {
                if (!ok || !player.isOnline || player.isDead) return@callSync UNCERTAIN
                val after = snapshot(player)
                if (after.cosmetics.equippedIds() != target || !matchesEffects(after, look) ||
                    look.design != null && (after.backpack.design != look.design || after.backpack.size != pack.size ||
                        after.backpack.position != look.position)) UNCERTAIN
                else "Образ «${look.name}» надет."
            }
        }
    }

    private fun matchesEffects(current: WardrobeSnapshot, look: WardrobeLook) =
        current.particles.available && if (look.particle == null) current.particles.activeCount == 0
            else current.particles.outfitPreset() == look.particle

    private fun guarded(player: Player, operation: () -> CompletableFuture<String>): CompletableFuture<String> {
        if (closed || !player.isOnline || player.isDead) return answer(UNAVAILABLE)
        val id = player.uniqueId
        if (!busy.add(id)) return answer("Дождитесь предыдущего изменения.")
        return runCatching(operation).getOrElse { CompletableFuture.failedFuture(it) }.handle { message, error ->
            busy.remove(id)
            if (error == null) message else {
                Logger.getLogger("ARC").log(Level.WARNING, "Could not confirm wardrobe action", error)
                UNCERTAIN
            }
        }
    }

    override fun close() {
        closed = true
        tasks.close()
        busy.clear()
    }

    private companion object {
        const val CHANGED = "Состояние изменилось. Обновите гардероб и повторите выбор."
        const val UNAVAILABLE = "Гардероб пока недоступен. Попробуйте чуть позже."
        const val UNCERTAIN = "Не всё удалось подтвердить. Проверьте, что сейчас надето."
        fun answer(text: String): CompletableFuture<String> = CompletableFuture.completedFuture(text)
    }
}
