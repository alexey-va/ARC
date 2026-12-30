package ru.arc.onboarding

import dev.lone.itemsadder.api.CustomStack
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import ru.arc.core.LifecycleTaskScope
import ru.arc.hooks.ManagedCrates
import ru.arc.travelanchors.TravelAnchorsModule
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Native templates only. Never dispatch a give command or turn a calendar key into an ordinary key. */
internal object StarterBonusItems {
    private val keys = linkedMapOf("case_daily" to 3, "case_weekly" to 2)
    private const val PISTOL = "gold_guns:gold_five_seven"
    private const val AMMO_BOX = "arc:firearm_ammo_box"
    val summary = keys.entries.joinToString(",") + "|personal-anchors=3|$PISTOL=1|$AMMO_BOX=1"

    fun prepare(name: String, tasks: LifecycleTaskScope): CompletableFuture<StarterParcel?> {
        val crates = ManagedCrates.service() ?: return CompletableFuture.completedFuture(null)
        val templates = keys.keys.associateWith { crates.keyTemplateAsync(it) }
        return CompletableFuture.allOf(*templates.values.toTypedArray()).orTimeout(10, TimeUnit.SECONDS).thenCompose {
            tasks.callSync {
                if (ManagedCrates.service() !== crates) return@callSync null
                assemble(name, { templates.getValue(it).getNow(null) }, TravelAnchorsModule::createPersonalAnchorStacks, ::custom)
            }
        }
    }

    private fun custom(id: String): ItemStack? {
        val plugins = Bukkit.getPluginManager()
        if (!plugins.isPluginEnabled("ArcEvents") || !plugins.isPluginEnabled("ItemsAdder")) return null
        return CustomStack.getInstance(id)?.itemStack?.takeIf {
            it.type == Material.PAPER && CustomStack.byItemStack(it)?.namespacedID == id
        }
    }

    internal fun assemble(
        name: String,
        key: (String) -> ItemStack?,
        anchors: (String, Int) -> List<ItemStack>?,
        custom: (String) -> ItemStack?,
    ): StarterParcel? {
        fun stack(template: ItemStack?, count: Int): ItemStack? = template
            ?.takeIf { !it.isEmpty && it.amount == 1 && it.maxStackSize >= count }
            ?.clone()?.apply { amount = count }
        val keyStacks = keys.map { (id, count) -> stack(key(id), count) ?: return null }
        val personal = anchors(name, 3) ?: return null
        if (personal.sumOf { it.amount } != 3 || personal.any { it.isEmpty || it.amount > it.maxStackSize }) return null
        return StarterParcel(keyStacks, personal, stack(custom(PISTOL), 1) ?: return null,
            stack(custom(AMMO_BOX), 1) ?: return null)
    }
}

internal class StarterParcel(
    val keys: List<ItemStack>,
    val anchors: List<ItemStack>,
    val pistol: ItemStack,
    val ammo: ItemStack,
)
