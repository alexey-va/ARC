package ru.arc.hooks.elitemobs

import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.shouldBe
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.Component
import ru.arc.dungeons.api.compassTranslation
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Location
import org.bukkit.World
import ru.arc.dungeons.api.compassFallback
import ru.arc.dungeons.api.compassIcons
import ru.arc.dungeons.api.compassText
import java.util.UUID

class QuestCompassRendererTest : FreeSpec({
    val empty = "-".repeat(63)
    fun text(yaw: Float, native: String = empty) = QuestCompassRenderer.render(yaw, native).compassText()
    fun target(index: Int, glyph: Char) = empty.toCharArray().apply { this[index] = glyph }.concatToString()

    "reference strip contains only spaces directions and angle brackets without a ruler" {
        // Official vanilla 1.21.11 advances: spaces=4, cardinals=6, angle brackets=5.
        for (yaw in 0..359) {
            val rendered = QuestCompassRenderer.render(yaw.toFloat(), empty)
            rendered.compassFallback().font() shouldBe Key.key("minecraft", "default")
            val fallback = rendered.compassText()
            rendered.compassIcons().map { it.second }.joinToString("") shouldBe fallback.trim('<', '>', ' ')
            fallback.sumOf { glyph ->
                when (glyph) {
                    '<', '>' -> 5
                    ' ' -> 4
                    'N', 'E', 'S', 'W' -> 6
                    else -> error("Unchecked compass glyph: $glyph")
                }
            }.let { it in 302..304 } shouldBe true
        }
    }

    "cardinal directions match Bukkit yaw and retain constant width" {
        mapOf(0f to 'S', 90f to 'W', 180f to 'N', -90f to 'E').forEach { (yaw, cardinal) ->
            text(yaw).length shouldBe QuestCompassRenderer.WIDTH + 2
            text(yaw)[37] shouldBe cardinal
        }
        text(0f).trim('<', '>', ' ') shouldBe "S"
        text(45f).trim('<', '>', ' ') shouldBe ""
    }

    "rotation wraps smoothly across negative yaw and multiple revolutions" {
        for (yaw in -360..360) {
            text(yaw.toFloat()) shouldBe text(yaw + 720f)
            text(yaw.toFloat()).length shouldBe 75
        }
        text(Float.NaN) shouldBe text(0f)
    }

    "different POI types keep distinct glyphs on the correct side" {
        text(0f, target(31, '⦿'))[37] shouldBe '◇'
        text(0f, target(19, '☠'))[1] shouldBe '☠'
        text(0f, target(43, '⚔'))[73] shouldBe '⚔'
        val ring = QuestCompassRenderer.render(0f, target(31, '⬯'))
        ring.compassText()[37] shouldBe '○'
        ring.compassIcons() shouldBe listOf(119 to '○')
    }

    "targets outside the reference window are not falsely pinned to its edges" {
        for (index in listOf(0, 18, 44, 62)) {
            QuestCompassRenderer.render(0f, target(index, '⦿')) shouldBe QuestCompassRenderer.render(0f, empty)
        }
    }

    "height cue wins when nearby projected markers collapse into its cell" {
        for (arrow in listOf('↑', '↓', '↕')) {
            val native = target(31, arrow).toCharArray().apply { this[32] = '☠' }.concatToString()
            val rendered = QuestCompassRenderer.render(10f, native)
            rendered.compassText()[37] shouldBe arrow
            rendered.compassIcons() shouldBe listOf(89 to 'S', 119 to arrow, 128 to '☠')
        }
    }

    "waiting and unresolved targets stay compact and do not become bogus markers" {
        text(0f, "Waiting for the dungeon to start") shouldBe "< Ожидание старта данжа >"
        text(0f, "[EM] No quest destination found!") shouldBe "< Цель пока не найдена >"
        text(0f, "[EM] Go to world dungeon_instance_123!") shouldBe "< Цель в мире: dungeon_instance_123 >"
        text(0f, "[EM] Go to world " + "long_world_".repeat(10) + "!").length shouldBe 44
        text(0f, "§a" + empty) shouldBe text(0f)
        text(0f, "x".repeat(100)).length shouldBe 44
    }

    "ambient compass projects distinct nearby roles and chests without a quest" {
        val strip = QuestCompassRenderer.render(
            0f, null, listOf(
                CompassPoi(-30.0, 12.0, DungeonCompassPointKind.GUILD_NPC),
                CompassPoi(-24.0, 10.0, DungeonCompassPointKind.CLASS_TRAINER),
                CompassPoi(-18.0, 10.0, DungeonCompassPointKind.TRANSPORT),
                CompassPoi(-12.0, 10.0, DungeonCompassPointKind.SHOP),
                CompassPoi(-6.0, 10.0, DungeonCompassPointKind.NPC_SERVICE),
                CompassPoi(6.0, 10.0, DungeonCompassPointKind.ELITE_MOB),
                CompassPoi(12.0, 10.0, DungeonCompassPointKind.ELITE_BOSS),
                CompassPoi(18.0, 10.0, DungeonCompassPointKind.CHEST),
                CompassPoi(180.0, 10.0, DungeonCompassPointKind.CHEST),
                CompassPoi(10.0, 65.0, DungeonCompassPointKind.CHEST),
            ),
        )
        val rendered = strip.compassText()
        strip.compassIcons().map { it.second }.joinToString("") shouldBe "⚑▲↔¤●S⚔☠□"
        rendered.filterNot { it in "< >" } shouldBe "⚑▲↔¤●S⚔☠□"
        strip.compassIcons().map { it.first } shouldBe listOf(29, 47, 65, 83, 101, 119, 137, 155, 173)
    }

    "only a visible point nearest the crosshair supplies the range and native tracking always takes precedence" {
        fun range(strip: Component) = (strip.children().lastOrNull() as? TextComponent)?.content()
        val points = listOf(
            CompassPoi(3.0, 40.3, DungeonCompassPointKind.CHEST),
            CompassPoi(20.0, 2.0, DungeonCompassPointKind.SHOP),
            CompassPoi(4.0, 1.0, DungeonCompassPointKind.ELITE_MOB),
            CompassPoi(180.0, 1.0, DungeonCompassPointKind.ELITE_BOSS),
        )
        val ambient = QuestCompassRenderer.render(0f, null, points)
        range(ambient) shouldBe " 40м"
        range(QuestCompassRenderer.render(19f, null, points)) shouldBe " 2м"
        range(QuestCompassRenderer.render(0f, null, points +
            CompassPoi(-3.0, 7.0, DungeonCompassPointKind.GUILD_NPC))) shouldBe " 7м"
        range(QuestCompassRenderer.render(90f, null, points)) shouldBe null
        range(QuestCompassRenderer.render(0f, empty, points)) shouldBe null
        val tracked = QuestCompassRenderer.render(0f, target(31, '⦿'), points)
        range(tracked) shouldBe null
        tracked.compassIcons() shouldBe listOf(119 to '◇', 128 to '□', 179 to '¤')
        val themed = tracked.compassTranslation()!!.arguments()[1].value() as TextComponent
        themed.children().filter { it.color()?.value() == 0xaaaaaa }.map { (it as TextComponent).content() } shouldBe listOf("\uE209")
    }

    "tracked target wins a collision and nearby POIs cannot overcrowd the strip" {
        val strip = QuestCompassRenderer.render(
            0f, target(31, '⦿'), listOf(
                CompassPoi(0.0, 1.0, DungeonCompassPointKind.CHEST),
                CompassPoi(12.0, 20.0, DungeonCompassPointKind.ELITE_BOSS),
                CompassPoi(12.0, 2.0, DungeonCompassPointKind.AVAILABLE_QUEST),
                CompassPoi(Double.NaN, 3.0, DungeonCompassPointKind.ELITE_MOB),
            ),
        )
        val rendered = strip.compassText()
        strip.compassIcons() shouldBe listOf(119 to '◇', 155 to '☠')
        rendered[37] shouldBe '◇'
        rendered[49] shouldBe '☠'
        rendered.count { it == '□' } shouldBe 0
    }

    "unresolved tracking still permits real nearby points instead of inventing quest coordinates" {
        val strip = QuestCompassRenderer.render(
            0f, "[EM] No quest destination found!",
            listOf(CompassPoi(0.0, 3.0, DungeonCompassPointKind.AVAILABLE_QUEST)),
        )
        val rendered = strip.compassText()
        strip.compassIcons() shouldBe listOf(119 to '!')
        rendered[37] shouldBe '!'
        rendered.contains('◇') shouldBe false
    }

    "POI bearing follows movement but never crosses world or nearby radius boundaries" {
        val id = UUID.randomUUID()
        val world = mockk<World> { every { uid } returns id }
        val point = DungeonCompassPoint(id, 0.0, 64.0, 10.0, DungeonCompassPointKind.CHEST)
        point.project(Location(world, 0.0, 64.0, 0.0))!!.bearing shouldBe 0.0
        point.project(Location(world, 0.0, 64.0, 20.0))!!.bearing.let { kotlin.math.abs(it) } shouldBe 180.0
        point.project(Location(world, 0.0, 64.0, -60.0)) shouldBe null
        point.copy(worldId = UUID.randomUUID()).project(Location(world, 0.0, 64.0, 0.0)) shouldBe null
        point.copy(x = Double.NaN).project(Location(world, 0.0, 64.0, 0.0)) shouldBe null
        point.project(Location(world, 0.0, 64.0, 10.0)) shouldBe null
    }

    "available quests remain visible across the same world beyond the nearby radius" {
        val id = UUID.randomUUID()
        val world = mockk<World> { every { uid } returns id }
        val origin = Location(world, 0.0, 64.0, 0.0)
        val point = DungeonCompassPoint(id, 0.0, 64.0, 10_000.0, DungeonCompassPointKind.AVAILABLE_QUEST)
        val projected = point.project(origin)!!
        projected.distance shouldBe 10_000.0
        val rendered = QuestCompassRenderer.render(0f, null, listOf(projected))
        rendered.compassText()[19] shouldBe '!'
        rendered.compassIcons() shouldBe listOf(119 to '!')
        point.copy(kind = DungeonCompassPointKind.CHEST).project(origin) shouldBe null
        point.copy(worldId = UUID.randomUUID()).project(origin) shouldBe null
    }

    "crowded compass draws no more than eight visible nearby points" {
        val points = (-30..30 step 3).map { CompassPoi(it.toDouble(), 10.0, DungeonCompassPointKind.ELITE_MOB) }
        val strip = QuestCompassRenderer.render(0f, null, points)
        strip.compassText().count { it == '⚔' } shouldBe 8
        strip.compassIcons().count { it.second == '⚔' } shouldBe 8
    }

    "bosses outrank nearer common elites when the strip is crowded" {
        val points = (-30..-9 step 3).map { CompassPoi(it.toDouble(), 1.0, DungeonCompassPointKind.ELITE_MOB) } +
            CompassPoi(30.0, 64.0, DungeonCompassPointKind.ELITE_BOSS)
        val strip = QuestCompassRenderer.render(0f, null, points)
        strip.compassText().count { it == '☠' } shouldBe 1
        strip.compassText().count { it == '⚔' } shouldBe 7
        strip.compassIcons().map { it.second }.joinToString("") shouldBe "⚔⚔⚔⚔⚔⚔⚔S☠"
    }

    "elite NPC service roles use distinct visible markers" {
        val markers = mapOf(
            DungeonCompassPointKind.REPAIR to '+',
            DungeonCompassPointKind.SCRAP to '×',
            DungeonCompassPointKind.ENCHANT to '★',
            DungeonCompassPointKind.UNBIND to '÷',
            DungeonCompassPointKind.SCROLL to '≡',
        )
        markers.forEach { (kind, marker) ->
            val rendered = QuestCompassRenderer.render(45f, null, listOf(CompassPoi(45.0, 4.0, kind)))
            rendered.compassText()[19] shouldBe marker
            rendered.compassIcons() shouldBe listOf(119 to marker)
        }
    }
})
