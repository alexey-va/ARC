package ru.arc.board

import kotlinx.coroutines.future.await
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags
import org.bukkit.boss.BarColor
import org.bukkit.entity.Player
import ru.arc.config.BoardConfig
import ru.arc.gui.ArcMenus
import ru.arc.helpcenter.pylonArtwork
import ru.arc.helpcenter.pylonPicture
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.ScheduledTask
import ru.arc.xaction.XCondition
import ru.arc.xserver.XMessage
import ru.arc.xserver.announcements.AnnounceManager
import java.util.UUID

/** Player text rides in the existing XMessage envelope as an escaped literal. No PAPI, custom tags or commands. */
private val boardColors = MiniMessage.builder().tags(StandardTags.color()).build()
// Older backends run PlaceholderAPI before deserialization. Keep their entire wire payload free of '%'.
private const val WIRE_PERCENT = "％\u2060"
// Keep the full command on the wire while backends can run different versions.
internal const val BOARD_WIRE_ROUTE = "/arc board"
internal fun boardBarComponent(raw: String): Component {
    val text = boardColors.deserialize(raw.replace(WIRE_PERCENT, "%"))
    val route = text.children().lastOrNull() as? TextComponent ?: return text
    if (route.content() != "  $BOARD_WIRE_ROUTE") return text
    return text.children(text.children().dropLast(1) + route.content("  /board"))
}

internal fun boardMessage(
    text: Component, color: BarColor, seconds: Int, permission: String, order: XMessage.BoardOrder? = null,
) = XMessage(
    type = XMessage.Type.BOSS_BAR,
    serializedMessage = MiniMessage.miniMessage().serialize(text).replace("%", WIRE_PERCENT),
    serializationType = XMessage.SerializationType.MINI_MESSAGE,
    // Older servers only understand the static headline and the wide-frame flag.
    bossBarData = XMessage.BossBarData(name = "board", color = color, seconds = seconds, fullWidth = order != null, order = order),
    conditions = listOf(XCondition.ofPermission("arc.board"), XCondition.ofPermission(permission)),
)

internal class BoardAnnouncements(private val tasks: LifecycleTaskScope) : AutoCloseable {
    private val rotation = ContractBoardAnnouncementRotation()
    private val token = tasks.token()
    private class Visible(
        val player: Player, val bar: BossBar, val duration: Int, val marquee: OrderMarquee?,
    ) {
        var left = duration
    }
    private var lastOrder: XMessage.BoardOrder? = null
    private var lastMarquee: OrderMarquee? = null
    private val visible = mutableMapOf<UUID, Visible>()
    private var ticker: ScheduledTask? = null

    suspend fun announce(notices: BoardNotices) {
        val entry = notices.nextForRotation()
        val now = System.currentTimeMillis()
        val order = tasks.callSync(token) {
            rotation.next(ContractBoardCards.current().filterIsInstance<ContractBoardCard.Order>(), entry != null, now)
        }.await()
        if (order == null && (entry == null || !notices.markShown(entry, now))) return
        tasks.callSync(token) {
            val text = order?.announcement ?: boardHeadline(checkNotNull(entry).playerName, entry.title, route = BOARD_WIRE_ROUTE, style = BoardStyle.from(entry.color))
            val color = if (order != null) BarColor.YELLOW else checkNotNull(entry).color
            AnnounceManager.announce(
                boardMessage(
                    text, color, BoardConfig.secondsOnScreen, BoardConfig.receivePermission,
                    order?.view?.let { XMessage.BoardOrder(it.displayName, it.payoutMinorPerUnit) },
                ),
            )
        }.await()
    }

    /** One timer per backend, alive only for the seconds that someone can see a bar. */
    fun show(player: Player, text: Component, data: XMessage.BossBarData) {
        if (!player.isOnline || !tasks.isCurrent(token)) return
        visible.remove(player.uniqueId)?.let { it.player.hideBossBar(it.bar) }
        val theme = ArcMenus.dialogDecoration?.takeIf { player.pylonArtwork(true) }
        val ticks = data.seconds.coerceIn(1, 60) * 20
        val order = data.order
        val marquee = if (order != null && theme != null) {
            if (order !== lastOrder) {
                lastMarquee = OrderMarquee.create(order, theme, text)
                lastOrder = order
            }
            lastMarquee
        } else null
        val title = when {
            theme == null -> text
            marquee != null -> marquee.title(0, ticks)
            order != null || data.fullWidth -> pylonPicture(text, BoardStyle.from(data.color).frame(text, theme, order = true))
            else -> BoardStyle.from(data.color).frame(text, theme)
        }
        val bar = BossBar.bossBar(title, 1f, BossBar.Color.WHITE, BossBar.Overlay.PROGRESS)
        visible[player.uniqueId] = Visible(player, bar, ticks, marquee)
        player.showBossBar(bar)
        if (ticker == null) ticker = tasks.runTimer(token, STEP, STEP, ::tick)
    }

    private fun tick() {
        visible.values.removeIf { view ->
            view.left -= STEP.toInt()
            val done = !view.player.isOnline || view.left <= 0
            if (done) view.player.hideBossBar(view.bar)
            else {
                view.marquee?.let {
                    val title = it.title(view.duration - view.left, view.duration)
                    if (title !== view.bar.name()) view.bar.name(title)
                }
                view.bar.progress(view.left.toFloat() / view.duration)
            }
            done
        }
        if (visible.isEmpty()) {
            ticker?.cancel()
            ticker = null
        }
    }

    override fun close() {
        ticker?.cancel()
        ticker = null
        visible.values.forEach { it.player.hideBossBar(it.bar) }
        visible.clear()
        lastOrder = null
        lastMarquee = null
        rotation.clear()
    }

    private companion object { const val STEP = 2L }
}
