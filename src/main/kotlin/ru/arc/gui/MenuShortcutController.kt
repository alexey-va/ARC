package ru.arc.gui

import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerItemHeldEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.plugin.Plugin
import ru.arc.onboarding.ClaimBlockIdentity
import ru.arc.landsui.LandsUiModule
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage
import ru.arc.hooks.HookRegistry
import ru.arc.integrations.mounts.mountService
import ru.arc.ARC
import ru.arc.config.ConfigManager
import ru.arc.backpacks.BackpacksModule
import ru.arc.util.TextUtil
import java.lang.reflect.Method
import java.util.logging.Level

/** Personal bindings share one dispatcher; contextual Shift + swap-hands keeps its original priority. */
class MenuShortcutController(
    plugin: Plugin,
    private val selection: (Player) -> MenuShortcutAction = MenuShortcutAction::selected,
    private val openMenu: (Player, HelpCenterPage) -> Boolean = HelpCenterModule::open,
    private val summonMount: (Player) -> Boolean = { player -> mountService()?.summonFavorite(player) == true },
    private val inDungeon: (Player) -> Boolean = { ru.arc.dungeons.dungeonService()?.usesMenuShortcut(it) == true },
    private val openDungeonMenu: (Player) -> Unit = { ru.arc.dungeons.dungeonService()?.dungeonAction(it, "menu", emptyList()) },
    private val eliteMobsAbilityListener: (Listener) -> Boolean = {
        it.javaClass.name == "com.magmaguy.elitemobs.advancedcombat.input.ClassAbilityInputRouter"
    },
    private val additionalBinding: (Player, MenuShortcutGesture) -> MenuShortcutAction = { player, gesture -> gesture.selected(player) },
    private val personalEnabled: (Player) -> Boolean = { player ->
        HelpCenterModule.personalHotkeysEnabled && MenuShortcutGesture.enabled(
            HookRegistry.luckPermsHook?.getCachedMeta(player.uniqueId, MenuShortcutGesture.ENABLED_META_KEY),
        )
    },
    private val openBackpack: (Player) -> Boolean = BackpacksModule::openEquipped,
) : Listener, AutoCloseable {
    private val firearmSettingsMethod = object : ClassValue<Method?>() {
        override fun computeValue(type: Class<*>): Method? = try {
            type.getMethod("tryOpenFirearmSettings", Player::class.java)
        } catch (_: NoSuchMethodException) {
            null
        }
    }

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
        moveEliteMobsAbilityListenerAfterShortcut()
    }

    /**
     * EliteMobs also consumes swap-hands at LOWEST while class controls are active. Its matching
     * listener is moved after this one when startup timing registered it first, so cancelling
     * Shift+F here makes EliteMobs' ignoreCancelled listener skip it, even when the player cannot
     * open a dungeon panel (for example, a spectator). Dungeon and claim shortcuts retain their
     * already-cancelled fallback; personal shortcuts respect other cancellations. ArcBuilder's
     * active display editor owns both F variants. Additional swap bindings defer to vanilla ability
     * listeners and only run for an explicitly bound movement input.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    fun onSwapHands(event: PlayerSwapHandItemsEvent) {
        if (isEditingDisplay(event.player)) {
            event.isCancelled = true
            return
        }
        if (!event.player.isSneaking) return
        if (isClaimBlockShortcut(event.player)) {
            openClaimBlockMenu(event)
            return
        }
        if (inDungeon(event.player)) {
            event.isCancelled = true
            openDungeonMenu(event.player)
            return
        }
        if (event.isCancelled) return
        if (openHeldFirearmSettings(event.player)) {
            event.isCancelled = true
            return
        }
        if (personalEnabled(event.player) && inGameplay(event.player)) perform(event.player, selection(event.player), event)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onModifiedSwap(event: PlayerSwapHandItemsEvent) {
        val player = event.player
        if (player.isSneaking || player.gameMode == GameMode.SPECTATOR || event.isCancelled) return
        val jump = additionalBinding(player, MenuShortcutGesture.JUMP_SWAP)
        val sprint = additionalBinding(player, MenuShortcutGesture.SPRINT_SWAP)
        if (jump == MenuShortcutAction.DISABLED && sprint == MenuShortcutAction.DISABLED) return
        if (!personalEnabled(player) || !inGameplay(player) || isEditingDisplay(player)) return
        val input = player.currentInput
        if (input.isSneak || input.isJump == input.isSprint) return
        perform(player, if (input.isJump) jump else sprint, event)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onHotbarChange(event: PlayerItemHeldEvent) {
        val player = event.player
        if (event.isCancelled || event.newSlot == event.previousSlot || player.gameMode == GameMode.SPECTATOR) return
        val gesture = MenuShortcutGesture.forSlot(event.newSlot) ?: return
        val action = additionalBinding(player, gesture)
        if (action == MenuShortcutAction.DISABLED || !personalEnabled(player) || !inGameplay(player)) return
        if (!player.currentInput.isSneak || isEditingDisplay(player)) return
        perform(player, action, event)
    }

    private fun isEditingDisplay(player: Player): Boolean = player.getMetadata("arcbuilder-display-editor").any {
        val owner = it.owningPlugin
        owner?.name == "ArcBuilder" && owner.isEnabled && it.asBoolean()
    }

    private fun inGameplay(player: Player): Boolean = player.isOnline && !player.isDead && !player.isSleeping &&
        when (player.openInventory.type) {
            InventoryType.CRAFTING, InventoryType.CREATIVE -> true
            else -> false
        }

    private fun perform(player: Player, action: MenuShortcutAction, event: Cancellable) {
        if (action == MenuShortcutAction.DISABLED) return
        event.isCancelled = true
        val accepted = when (action) {
            MenuShortcutAction.MOUNT -> summonMount(player)
            MenuShortcutAction.BACKPACK -> openBackpack(player)
            else -> action.page?.let { openMenu(player, it) } == true
        }
        if (!accepted) player.sendMessage(TextUtil.mm(
            ConfigManager.ofModule(ARC.instance.dataPath, "help-center.yml").string(
                "text.shortcut-unavailable",
                "<red>Назначенное действие сейчас недоступно. Выберите другое в настройках меню.",
            ), true,
        ))
    }

    private fun openHeldFirearmSettings(player: Player): Boolean {
        // ArcEvents already depends on ARC. Resolve the optional entry on its current plugin instance.
        val provider = player.server.pluginManager.getPlugin("ArcEvents")?.takeIf { it.isEnabled } ?: return false
        val open = firearmSettingsMethod.get(provider.javaClass) ?: return false
        return try {
            open.invoke(provider, player) == true
        } catch (failure: ReflectiveOperationException) {
            provider.logger.log(Level.WARNING, "ArcEvents could not open firearm settings from Shift+F", failure)
            false
        }
    }

    private fun isClaimBlockShortcut(player: Player): Boolean =
        ClaimBlockIdentity.matches(player.inventory.itemInMainHand) ||
            ClaimBlockIdentity.matches(player.inventory.itemInOffHand)

    private fun openClaimBlockMenu(event: PlayerSwapHandItemsEvent) {
        event.isCancelled = true
        LandsUiModule.openCurrent(event.player)
    }

    private fun moveEliteMobsAbilityListenerAfterShortcut() {
        val handlers = PlayerSwapHandItemsEvent.getHandlerList()
        val registered = handlers.registeredListeners.toList()
        val shortcutIndex = registered.indexOfFirst {
            it.listener === this && it.priority == EventPriority.LOWEST
        }
        val abilityIndex = registered.indexOfFirst {
            it.priority == EventPriority.LOWEST && eliteMobsAbilityListener(it.listener)
        }
        if (abilityIndex in 0 until shortcutIndex) {
            val ability = registered[abilityIndex]
            handlers.unregister(ability)
            handlers.register(ability)
        }
    }

    override fun close() = HandlerList.unregisterAll(this)
}
