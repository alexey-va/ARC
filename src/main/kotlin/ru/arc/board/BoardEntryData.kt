package ru.arc.board

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Material
import org.bukkit.boss.BarColor
import org.bukkit.entity.Player
import ru.arc.config.BoardConfig
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal enum class BoardActionResult {
    APPLIED,
    ALREADY_APPLIED,
    NOT_ALLOWED,
}

data class BoardEntryData(
    val entryUuid: UUID,
    val playerUuid: UUID,
    val playerName: String,
    var type: BoardEntryType,
    var text: String,
    var title: String,
    var icon: ItemIcon,
    var color: BarColor = BarColor.YELLOW,
    val timestamp: Long = System.currentTimeMillis(),
    var lastShown: Long = 0L,
    val positiveRatings: MutableSet<String> = ConcurrentHashMap.newKeySet(),
    val negativeRatings: MutableSet<String> = ConcurrentHashMap.newKeySet(),
    val reports: MutableSet<String> = ConcurrentHashMap.newKeySet(),
    val revision: Long = 0,
    var reviewedReports: Int = 0,
) {
    val pendingReports: Int get() = (reports.size - reviewedReports).coerceAtLeast(0)
    fun id(): String = entryUuid.toString()

    /** Menu snapshots and pending revisions never share mutable rating sets with the live cache. */
    fun snapshot() = copy(
        positiveRatings = positiveRatings.toMutableSet(),
        negativeRatings = negativeRatings.toMutableSet(),
        reports = reports.toMutableSet(),
    )

    @Synchronized
    fun merge(other: BoardEntryData) {
        type = other.type
        text = other.text
        title = other.title
        icon = other.icon
        color = other.color
        lastShown = other.lastShown

        positiveRatings.clear()
        positiveRatings.addAll(other.positiveRatings)

        negativeRatings.clear()
        negativeRatings.addAll(other.negativeRatings)

        reports.clear()
        reports.addAll(other.reports)
        reviewedReports = other.reviewedReports
    }

    /**
     * Check if this entry has expired.
     */
    fun isExpired(nowMillis: Long = System.currentTimeMillis()): Boolean =
        nowMillis - timestamp >= BoardConfig.secondsLifetime * 1000L

    /**
     * Get remaining time until expiration.
     */
    fun tillExpire(nowMillis: Long = System.currentTimeMillis()): Long =
        BoardConfig.secondsLifetime * 1000L + timestamp - nowMillis

    /**
     * Check if a player has rated this entry.
     * @return 1 for positive, -1 for negative, 0 for no rating
     */
    @Synchronized
    fun hasRated(player: Player): Int = ratingBy(player.name)

    /**
     * Check if a player has reported this entry.
     */
    @Synchronized
    fun hasReported(player: Player): Boolean = reports.contains(player.name)

    /**
     * Check if a player can edit this entry.
     */
    fun canEdit(player: Player): Boolean = player.uniqueId == playerUuid || player.hasPermission("arc.board.admin")

    fun canModerate(player: Player): Boolean =
        player.uniqueId != playerUuid && player.hasPermission("arc.board.admin") && !hasReported(player)

    /**
     * Check if a player can rate this entry.
     */
    fun canRate(player: Player): Boolean = player.uniqueId != playerUuid || player.hasPermission("arc.board.rate.own")

    /**
     * Rate this entry.
     * @param name player name
     * @param rating 1 for positive, -1 for negative
     */
    @Synchronized
    internal fun tryRate(
        player: Player,
        rating: Int,
    ): BoardActionResult {
        requireValidRating(rating)
        if (!canRate(player)) return BoardActionResult.NOT_ALLOWED
        return tryRate(player.name, rating)
    }

    @Synchronized
    internal fun tryRate(
        name: String,
        rating: Int,
    ): BoardActionResult {
        requireValidRating(rating)
        if (ratingBy(name) == rating) return BoardActionResult.ALREADY_APPLIED

        when (rating) {
            1 -> {
                negativeRatings.remove(name)
                positiveRatings.add(name)
            }

            -1 -> {
                positiveRatings.remove(name)
                negativeRatings.add(name)
            }
        }
        return BoardActionResult.APPLIED
    }

    @Synchronized
    fun rate(
        name: String,
        rating: Int,
    ) {
        tryRate(name, rating)
    }

    /**
     * Report this entry.
     */
    @Synchronized
    internal fun tryReport(player: Player): BoardActionResult {
        if (!canRate(player)) return BoardActionResult.NOT_ALLOWED
        return tryReport(player.name)
    }

    @Synchronized
    internal fun tryReport(name: String): BoardActionResult {
        if (!reports.add(name)) return BoardActionResult.ALREADY_APPLIED
        return BoardActionResult.APPLIED
    }

    @Synchronized
    fun report(name: String) {
        tryReport(name)
    }

    private fun ratingBy(name: String): Int =
        when {
            positiveRatings.contains(name) -> 1
            negativeRatings.contains(name) -> -1
            else -> 0
        }

    private fun requireValidRating(rating: Int) {
        require(rating == 1 || rating == -1) { "Rating must be 1 or -1, got $rating" }
    }

    /**
     * Change the entry text.
     */
    fun changeText(newText: String) {
        if (text != newText) {
            text = newText
        }
    }

    /**
     * Change the entry title.
     */
    fun changeTitle(newTitle: String) {
        if (title != newTitle) {
            title = newTitle
        }
    }

    /**
     * Change the entry icon.
     */
    fun changeIcon(newIcon: ItemIcon) {
        if (icon != newIcon) {
            icon = newIcon
        }
    }

    /**
     * Change the entry type.
     */
    fun changeType(newType: BoardEntryType) {
        if (type != newType) {
            type = newType
        }
    }

    /**
     * Change the entry color.
     */
    fun changeColor(newColor: BarColor) {
        if (color != newColor) {
            color = newColor
        }
    }

    /**
     * Change the last shown timestamp.
     */
    fun changeLastShown(time: Long) {
        if (lastShown != time) {
            lastShown = time
        }
    }

}

enum class BoardEntryType(
    val displayName: Component,
    val icon: Material,
    val defaultColor: BarColor,
) {
    BUY(Component.text("Куплю", NamedTextColor.GREEN), Material.GOLD_INGOT, BarColor.GREEN),
    SELL(Component.text("Продам", NamedTextColor.GOLD), Material.CHEST, BarColor.YELLOW),
    LOOKING_FOR(Component.text("Ищу", NamedTextColor.LIGHT_PURPLE), Material.PLAYER_HEAD, BarColor.PINK),
    INFO(Component.text("Сообщаю", NamedTextColor.AQUA), Material.FLOWER_BANNER_PATTERN, BarColor.BLUE),
}

internal fun selectNextAnnounceEntry(entries: Collection<BoardEntryData>): BoardEntryData? =
    entries.asSequence().filterNot { it.isExpired() }
        .minWithOrNull(compareBy({ it.lastShown }, { it.timestamp }, { it.entryUuid }))
