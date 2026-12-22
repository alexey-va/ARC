package ru.arc.helpcenter

import io.github.pylonmc.rebar.config.RebarConfig
import io.github.pylonmc.rebar.content.guide.RebarGuide
import io.github.pylonmc.rebar.i18n.RebarTranslator.Companion.translate
import io.github.pylonmc.rebar.item.RebarItem
import io.github.pylonmc.rebar.item.research.Research
import io.github.pylonmc.rebar.item.research.Research.Companion.researchPoints
import io.github.pylonmc.rebar.registry.RebarRegistry
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.translation.GlobalTranslator
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.Locale
import java.util.Properties
import java.util.concurrent.TimeUnit

/** Rebar owns the registry and player PDC. Only translated captions are shared across visits. */
internal class RebarResearchSource(private val descriptions: Properties) : PylonResearchSource {
    private val itemNames = mutableMapOf<NamespacedKey, PylonItem>()
    private val researchNames = mutableMapOf<Component, Pair<String, String>>()
    private var cachedAt = System.nanoTime()

    override fun snapshot(player: Player): PylonSnapshot? {
        if (!RebarConfig.ResearchConfig.ENABLED) return null
        // Rebar 0.47.1 reloadlang has no public event. Bound stale captions without
        // rendering both languages for the entire registry on every button click.
        val now = System.nanoTime()
        if (now - cachedAt >= TimeUnit.MINUTES.toNanos(1)) {
            researchNames.clear()
            itemNames.clear()
            cachedAt = now
        }
        val learned = Research.getResearches(player).toHashSet()
        val entries = RebarRegistry.RESEARCHES.mapNotNull { research ->
            if (!visible(research)) return@mapNotNull null
            val (ru, en) = researchNames.getOrPut(research.name) { names(research.name, research.key) }
            val items = research.unlocks.filter(::visibleItem).map { key ->
                itemNames.getOrPut(key) {
                    val (name, original) = names(Component.translatable("pylon.item.${key.key}.name"), key)
                    PylonItem(key.toString(), name, original, descriptions.getProperty("about.${key.key}"))
                }
            }
            if (items.isEmpty()) return@mapNotNull null
            PylonResearch(research.key.toString(), ru, research.cost, research in learned, items, en)
        }
        return PylonSnapshot(player.researchPoints, entries.sortedWith(compareBy({ it.cost ?: Long.MAX_VALUE }, { it.name })))
    }

    override fun preview(player: Player, itemId: String): ItemStack? {
        val key = NamespacedKey.fromString(itemId)?.takeIf(::visibleItem) ?: return null
        return RebarRegistry.ITEMS[key]?.createNewItemStack(1)
    }

    override fun icon(player: Player, itemId: String): ItemStack? {
        // A SHOW_ITEM hover bypasses Rebar's outgoing inventory-packet translator.
        return preview(player, itemId)?.apply {
            translate(player, RebarItem.fromStack(this)?.getPlaceholders().orEmpty())
        }
    }

    override fun learn(player: Player, id: String, expectedCost: Long): PylonLearnResult {
        if (!RebarConfig.ResearchConfig.ENABLED) return PylonLearnResult.UNAVAILABLE
        val key = NamespacedKey.fromString(id) ?: return PylonLearnResult.CHANGED
        val research = RebarRegistry.RESEARCHES[key]?.takeIf {
            it.key == key && visible(it) && it.unlocks.any(::visibleItem)
        } ?: return PylonLearnResult.CHANGED
        if (research.isResearchedBy(player)) return PylonLearnResult.ALREADY_LEARNED
        val cost = research.cost
        if (cost == null || cost < 0 || cost != expectedCost) return PylonLearnResult.CHANGED
        val points = player.researchPoints
        if (points < cost) return PylonLearnResult.INSUFFICIENT

        // Rebar 0.47.1 ResearchButton charges separately. Reserve before recipe callbacks can
        // re-enter. addTo writes the unlock first, then discovers recipes and plays effects.
        player.researchPoints = points - cost
        try {
            research.addTo(player, true, true)
        } finally {
            if (!research.isResearchedBy(player)) player.researchPoints += cost
        }
        return if (research.isResearchedBy(player)) PylonLearnResult.LEARNED else PylonLearnResult.UNAVAILABLE
    }

    private fun visible(research: Research) =
        research.key.namespace == "pylon" && research.key !in RebarGuide.hiddenResearches

    private fun visibleItem(key: NamespacedKey) = key.namespace == "pylon" &&
        key !in RebarGuide.hiddenItems && key !in RebarGuide.adminOnlyItems && RebarRegistry.ITEMS[key]?.isDisabled == false

    private fun names(label: Component, key: NamespacedKey): Pair<String, String> {
        fun render(locale: Locale) = PlainTextComponentSerializer.plainText()
            .serialize(GlobalTranslator.render(label, locale)).trim()
            .takeUnless { it.isBlank() || it.startsWith("pylon.") }
        val en = render(Locale.ENGLISH) ?: key.key.replace('_', ' ')
        return (render(RUSSIAN) ?: en) to en
    }

    private companion object {
        val RUSSIAN: Locale = Locale.forLanguageTag("ru-RU")
    }
}
