package ru.arc.garden

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.potion.PotionEffect

/** Leave eating, inventory sync, bowl return, milk and effect expiry to the server. */
internal object KitchenEffects : Listener {
    private val survival = setOf("mining", "survival_nether", "vanilla_nether", "world_nether", "world_the_end")

    private fun allowed(player: Player) = player.isOnline && !player.isDead && player.gameMode == GameMode.SURVIVAL &&
        (gardenWorld(player.world) || player.world.name in survival)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun check(event: PlayerItemConsumeEvent) {
        if (allowed(event.player) || KitchenFood.servingBenefits(event.item) == null) return
        event.isCancelled = true
        event.player.sendActionBar(Component.text("Съешьте блюдо в обычном режиме на Выживании.", NamedTextColor.GOLD))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun eaten(event: PlayerItemConsumeEvent) {
        val player = event.player
        if (!allowed(player)) return
        val meal = event.item
        val benefits = KitchenFood.servingBenefits(meal) ?: return
        if (!meal.isSimilar(player.inventory.getItem(event.hand))) return
        val ticks = benefits.minutes * 60 * 20
        for (benefit in benefits.effects) {
            val type = benefit.type
            val active = player.getPotionEffect(type)
            if (active != null && (active.isInfinite || active.amplifier > 0 || active.duration >= ticks)) continue
            player.addPotionEffect(PotionEffect(type, ticks, 0, false, false, true))
        }
    }
}
