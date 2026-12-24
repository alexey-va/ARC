package ru.arc.adapt

import de.tr7zw.changeme.nbtapi.NBT
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import ru.arc.hooks.HookRegistry

/** No Adapt types here. ARC also runs on servers where the provider is absent. */
internal object AdaptSkills : CommandExecutor, Listener {
    fun isAvailable() = HookRegistry.adaptHook?.active == true

    fun activeVisitTarget(player: Player): Location? = HookRegistry.adaptHook?.activeVisitTarget(player)

    fun open(player: Player) {
        val hook = HookRegistry.adaptHook
        if (hook?.active == true) hook.open(player)
        else player.sendMessage("Навыки пока недоступны. Попробуйте позже.")
    }

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        when {
            sender !is Player -> sender.sendMessage("Откройте навыки в игре.")
            args.isNotEmpty() -> sender.sendMessage("Чтобы открыть свои навыки, введите /skills.")
            else -> open(sender)
        }
        return true
    }

    // The retired Denizen shop marked custom_data directly. Keep paid potions intact on both servers.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onConsume(event: PlayerItemConsumeEvent) {
        val item = event.item
        if (item.type != Material.POTION || !item.hasItemMeta()) return
        if (!NBT.get<Boolean>(item) { it.hasTag("skill_potion_id") }) return
        event.isCancelled = true
        event.player.sendMessage("Это зелье для прежних навыков. Оно осталось у вас. Новые навыки доступны в /skills.")
    }

    // Only the bare command. Language preferences and admin subcommands stay with the provider.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onCommand(event: PlayerCommandPreprocessEvent) {
        if (isAvailable() && event.message.trimEnd().equals("/adapt", ignoreCase = true)) {
            event.message = "/skills"
        }
    }
}
