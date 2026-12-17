package ru.arc.weaving

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.entity.Player
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.menu.DialogTextLayout
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Personal feedback for an already committed order. No firework entity or world broadcasts. */
internal object FurnitureLevelUp {
    private val gold = TextColor.color(0xFFD385)
    private val mint = TextColor.color(0x76E6D0)
    private val linen = TextColor.color(0xFFEBCE)
    private val quiet = TextColor.color(0xB1BFBD)
    private val column = DialogTextLayout.spacing.padding(31)
    // arc:announce_furniture_large occupies all three lines, with a 25 px advance on the last.
    private val badge = DialogTextLayout.spacing.padding(1)
        .append(Component.text('\uE53A', NamedTextColor.WHITE).font(Key.key("minecraft:default"))
            .decoration(TextDecoration.BOLD, false))
        .append(DialogTextLayout.spacing.padding(5))

    fun show(player: Player, base: Location, skill: FurnitureSkill, unlocked: List<Component>, tasks: LifecycleTaskScope) {
        player.sendMessage(notice(skill, unlocked))
        firework(player, base, tasks)
    }

    fun notice(skill: FurnitureSkill, unlocked: List<Component>): Component {
        val maximum = if (skill.nextXp == null) " (максимум)" else ""
        return Component.newline().append(column)
            .append(Component.text("Мебельное дело", gold))
            .append(Component.text("  ·  ", TextColor.color(0x8C8C8C)))
            .append(Component.text("Уровень ${skill.level}$maximum", mint))
            .appendNewline().append(column)
            .append(Component.text("На ${skill.bonusPercent}% больше", mint))
            .append(Component.text(" ткани, щитов и петель", linen))
            .appendNewline().append(badge).append(blueprints(unlocked))
            .appendNewline()
    }

    private fun blueprints(names: List<Component>): Component {
        if (names.isEmpty()) return Component.text("На этом уровне нет новых чертежей", linen)
        val label = if (names.size == 1) "Открыт новый чертёж" else "Новые чертежи (${names.size})"
        val title = Component.text(label, linen)
        if (names.size <= 10) {
            val hint = if (names.size == 1) "Наведи для названия" else "Наведи для списка"
            return title.append(Component.text("   $hint", quiet))
                .hoverEvent(Component.join(JoinConfiguration.newlines(), names))
        }
        // A single tooltip for the 20–30 plans in a tier would extend beyond the bottom of the screen.
        val size = maxOf(10, (names.size + 2) / 3)
        var row = title
        for (start in names.indices step size) {
            val end = minOf(start + size, names.size)
            val range = if (end == start + 1) "$end" else "${start + 1}–$end"
            row = row.append(Component.text("   $range", mint)
                .hoverEvent(Component.join(JoinConfiguration.newlines(), names.subList(start, end))))
        }
        return row
    }

    private fun firework(player: Player, base: Location, tasks: LifecycleTaskScope) {
        fun present() = player.isOnline && !player.isDead && player.gameMode != GameMode.SPECTATOR &&
            player.world == base.world && player.eyeLocation.distanceSquared(base) <= 36.0
        if (!present()) return
        // A wide loom's wheel can be three blocks off centre. Fix the burst above the
        // player's final line of sight so even the worker at the far end sees it.
        val view = player.eyeLocation
        val reach = (view.distance(base) * .55).coerceIn(.9, 1.4)
        val radius = reach * .22
        val right = view.clone().apply { pitch = 0f; yaw += 90f }.direction.multiply(radius)
        val up = view.clone().apply { pitch -= 90f }.direction.multiply(radius)
        val bloom = view.clone().add(view.direction.multiply(reach)).add(up)
        fun point(x: Double, y: Double) = bloom.clone().add(right.clone().multiply(x)).add(up.clone().multiply(y))
        fun spark(from: Location, to: Location, color: TextColor, duration: Int) {
            val trail = Particle.Trail(to, Color.fromRGB(color.value()), duration)
            player.spawnParticle(Particle.TRAIL, from, 1, .0, .0, .0, .0, trail)
        }

        // Two threads meet, open into a five-point star, then the gold tips fall away.
        spark(point(-.32, -.9), bloom, gold, 5)
        spark(point(.32, -.9), bloom, mint, 5)
        tasks.runLater(4) {
            if (!present()) return@runLater
            player.playSound(bloom, Sound.BLOCK_AMETHYST_BLOCK_CHIME, .45f, 1.35f)
            repeat(10) { i ->
                val angle = i * PI / 5
                val x = sin(angle)
                val y = cos(angle)
                if (i % 2 == 0) {
                    spark(bloom, point(x, y), gold, 6)
                    spark(bloom, point(.72 * x, .72 * y), linen, 6)
                } else spark(bloom, point(.51 * x, .51 * y), mint, 7)
            }
            tasks.runLater(5) {
                if (present()) repeat(5) { i ->
                    val angle = i * 2 * PI / 5
                    val x = sin(angle)
                    val y = cos(angle)
                    spark(point(x, y), point(1.16 * x, y - .42), gold, 6)
                }
            }
        }
    }
}
