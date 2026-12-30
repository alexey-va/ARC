package ru.arc.onboarding

import dev.lone.itemsadder.api.CustomStack
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import ru.arc.core.LifecycleTaskScope
import ru.arc.hooks.ManagedCrates
import ru.arc.travelanchors.TravelAnchorsModule
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Native templates only. Never dispatch a give command or turn a calendar key into an ordinary key. */
internal object StarterBonusItems {
    private val keys = linkedMapOf(
        "case_daily" to 5, "case_weekly" to 3, "case_rank_artisan" to 1, "case_rank_knight" to 1,
        "case_furniture" to 1, "case_mounts" to 1, "case_collections" to 1,
    )
    private const val PISTOL = "gold_guns:gold_five_seven"
    private const val AMMO_BOX = "arc:firearm_ammo_box"
    // The box contains the same 24 rounds. Keep the v1 entitlement evidence for existing ledger rows.
    val fingerprint = keys.entries.joinToString(",") + "|personal-anchors=3|$PISTOL=1|arc:firearm_ammo=24"

    fun prepare(name: String, tasks: LifecycleTaskScope): CompletableFuture<List<ItemStack>?> {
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
    ): List<ItemStack>? {
        val items = mutableListOf<ItemStack>()
        fun add(template: ItemStack?, amount: Int): Boolean {
            if (template == null || template.isEmpty || template.amount != 1 || template.maxStackSize < amount) return false
            items += template.clone().apply { this.amount = amount }
            return true
        }
        for ((id, count) in keys) if (!add(key(id), count)) return null
        val personal = anchors(name, 3) ?: return null
        if (personal.sumOf { it.amount } != 3 || personal.any { it.isEmpty || it.amount > it.maxStackSize }) return null
        items += personal
        if (!add(custom(PISTOL), 1) || !add(custom(AMMO_BOX), 1)) return null
        return items
    }

    /** Simulate stacking in a detached 36-slot inventory. Equipment and the cursor never participate. */
    fun plan(player: Player, items: List<ItemStack>): Array<ItemStack?>? {
        val storage = Bukkit.createInventory(null, 36)
        storage.contents = player.inventory.storageContents.map { it?.clone() }.toTypedArray()
        if (items.isEmpty() || items.any { storage.addItem(it.clone()).isNotEmpty() }) return null
        return storage.contents.map { it?.clone() }.toTypedArray()
    }
}
