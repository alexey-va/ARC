package ru.arc.garden

import com.destroystokyo.paper.event.player.PlayerJumpEvent
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import net.kyori.adventure.bossbar.BossBar
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.PotionMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.potion.PotionType
import ru.arc.paper.display.PacketItemDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.failOnUnsupportedMockBukkitOperation
import kotlin.math.abs

class BrewBuzzTest : FunSpec({
    test("deadline preserves the partial point, saturates at 100 and clears on the exact last millisecond") {
        val strong = BrewDrink(BrewRecipe.GR_ABSINTHE, 9)
        val first = checkNotNull(BrewBuzzDose.change(null, 0, 46, strong))
        first.level(5999) shouldBe 46
        first.level(6000) shouldBe 45
        val second = checkNotNull(BrewBuzzDose.change(first, 5999, 46, strong))
        second.level(6000) shouldBe 91
        val full = checkNotNull(BrewBuzzDose.change(second, 7000, 46, strong))
        full.level(7000) shouldBe 100
        full.level(606999) shouldBe 1
        full.level(607000) shouldBe 0
        BrewBuzzDose.decode(full.encode(), 606999) shouldBe full
        BrewBuzzDose.decode(full.encode(), 607000) shouldBe null
        BrewBuzzDose.change(first, 5999, -100, null) shouldBe null
        BrewBuzzDose.change(null, 5000, -6, null) shouldBe null
        listOf("1|2000|coffee|1", "1|2000|beer|11", "1|2000|missing|4", "1|9223372036854775807|wine|3",
            "1|2000|wine|4|trailing", "2|10000|rum|4").forEach { BrewBuzzDose.decode(it, 0) shouldBe null }
    }

    test("each stage starts on its exact boundary and all recipes have a miniature") {
        listOf(0, 1, 14, 15, 34, 35, 64, 65, 100).map { BrewBuzzStage.at(it).ordinal } shouldBe
            listOf(0, 1, 1, 2, 2, 3, 3, 4, 4)
        BrewRecipe.entries.forEach { BrewBuzzMirage.symbol(it).isAir shouldBe false }
        BrewBuzzMirage.symbol(BrewRecipe.SHROOM_VODKA) shouldBe Material.RED_MUSHROOM
        BrewBuzzMirage.symbol(BrewRecipe.RUM) shouldBe Material.OAK_BOAT
    }

    test("repeated clicks keep one scale, private twin mirages and a bounded trail above the aim line") {
        withBuzz {
            repeat(8) { sip(BrewRecipe.GR_ABSINTHE) }
            buzz.status(player) shouldContain "Миражи 46/100"
            bars.size shouldBe 1
            bars.single().progress() shouldBe .46f
            handles.size shouldBe 2
            repeat(8) { step(250) }
            handles.size shouldBe 2
            val viewer = player.uniqueId
            handles.forEach { handle ->
                verify(exactly = 1) { handle.showTo(viewer) }
                verify {
                    handle.isVisibleByDefault = false
                    handle.interpolationDuration = 5
                }
            }
            trails.size shouldBe 48
            val eye = player.eyeLocation
            trails.forEach { (from, to) ->
                for (point in listOf(from, to)) {
                    (abs(point.x - eye.x) > .5) shouldBe true
                    (point.distanceSquared(eye) < 10) shouldBe true
                }
            }
            step(250)
            handles.forEach { handle -> verify(exactly = 1) { handle.remove() } }
            sip(BrewRecipe.RUM)
            bars.size shouldBe 1
            bars.single().progress() shouldBe .76f
            buzz.status(player) shouldContain "Звёздный хмель"
            step(76 * 6_000L)
            buzz.status(player) shouldBe "Ясная голова 0/100"
            hidden shouldBe bars
        }
    }

    test("a jump lifts the apparition and a bow lowers it without moving the viewer or spamming sounds") {
        withBuzz(useDisplays = false) {
            val feet = player.location
            sip(BrewRecipe.WHEATBEER)
            step(2500)
            trails.clear()
            val jump = PlayerJumpEvent(player, feet, feet.clone().add(.0, .4, .0))
            repeat(10) { buzz.jump(jump) }
            step(1000)
            val high = trails.takeLast(4).map { it.first.y }.average()
            step(1500)
            repeat(10) { buzz.crouch(PlayerToggleSneakEvent(player, true)) }
            step(1000)
            val low = trails.takeLast(4).map { it.first.y }.average()
            (high - low > .8) shouldBe true
            sounds.size shouldBe 3
            player.location shouldBe feet
            player.activePotionEffects.isEmpty() shouldBe true
        }
    }

    test("cancelled and custom drinks are ignored while water, milk, bread and both coffees clear exact points") {
        withBuzz {
            paper.server.pluginManager.registerEvents(buzz, paper.createSimplePlugin("GardenBuzz"))
            fun swallow(item: ItemStack, cancelled: Boolean = false) {
                step(1000)
                val event = PlayerItemConsumeEvent(player, item, EquipmentSlot.OFF_HAND)
                event.isCancelled = cancelled
                paper.callEvent(event)
                event.isCancelled shouldBe cancelled
            }
            val water = ItemStack(Material.POTION)
            water.editMeta(PotionMeta::class.java) { it.basePotionType = PotionType.WATER }
            sip(BrewRecipe.GR_ABSINTHE)
            swallow(water, true)
            for (legacy in listOf("breweryx", "brewery")) {
                val other = water.clone()
                other.editMeta { it.persistentDataContainer.set(NamespacedKey(legacy, "brewdata"), PersistentDataType.BYTE, 1) }
                swallow(other)
            }
            buzz.status(player) shouldContain "46/100"
            swallow(water)
            buzz.status(player) shouldContain "42/100"
            swallow(ItemStack(Material.MILK_BUCKET))
            buzz.status(player) shouldContain "36/100"
            swallow(ItemStack(Material.BREAD))
            buzz.status(player) shouldContain "23/100"
            step(1000)
            sip(BrewRecipe.COFFEE)
            buzz.status(player) shouldContain "17/100"
            step(1000)
            sip(BrewRecipe.ICED_COFFEE)
            buzz.status(player) shouldContain "9/100"
            step(1000)
            sip(BrewRecipe.HOT_CHOC)
            buzz.status(player) shouldContain "9/100"
        }
    }

    test("quiet mode removes all current effects immediately and persists with wall-clock decay across reconnects") {
        withBuzz {
            sip(BrewRecipe.RUM)
            buzz.toggle(player) shouldContain "включён"
            hidden shouldBe bars
            handles.forEach { handle -> verify(exactly = 1) { handle.remove() } }
            val particles = trails.size
            step(6000)
            sip(BrewRecipe.BEER)
            buzz.close()
            now += 60_000
            BrewBuzz(displays) { now }.use { restored ->
                restored.tick()
                restored.status(player) shouldContain "25/100 · 2:30 · Тихо"
                restored.crouch(PlayerToggleSneakEvent(player, true))
                bars.size shouldBe 1
                sounds.size shouldBe 1
                trails.size shouldBe particles
                restored.toggle(player) shouldContain "выключен"
                bars.size shouldBe 2
                now += 150_000
                restored.tick()
                restored.status(player) shouldBe "Ясная голова 0/100"
                hidden shouldBe bars
            }
        }
    }

    test("Creative previews end without a saved dose, persistent bar or changes to a Survival deadline") {
        withBuzz {
            paper.server.pluginManager.registerEvents(buzz, paper.createSimplePlugin("GardenBuzz"))
            val data = player.persistentDataContainer
            player.gameMode = GameMode.CREATIVE
            val keys = data.keys.toSet()
            sip(BrewRecipe.RUM)
            sip(BrewRecipe.RUM)
            handles.size shouldBe 1
            step(2250)
            verify(exactly = 1) { handles.single().remove() }
            data.keys shouldBe keys
            bars.isEmpty() shouldBe true
            player.gameMode = GameMode.SURVIVAL
            sip(BrewRecipe.VODKA)
            player.gameMode = GameMode.CREATIVE
            sip(BrewRecipe.COFFEE)
            step(6000)
            player.gameMode = GameMode.SURVIVAL
            buzz.tick()
            buzz.status(player) shouldContain "19/100"
        }
    }
})

private fun withBuzz(useDisplays: Boolean = true, check: BuzzFixture.() -> Unit) = failOnUnsupportedMockBukkitOperation {
    MockBukkitTestRuntime.open().use { paper ->
        val player = paper.addPlayer("Sommelier")
        player.gameMode = GameMode.SURVIVAL
        mockkObject(player) {
            val fixture = BuzzFixture(paper, player, useDisplays)
            fixture.buzz.use { fixture.check() }
        }
    }
}

private class BuzzFixture(val paper: MockBukkitTestRuntime, val player: Player, useDisplays: Boolean) {
    val displays = mockk<PaperPacketDisplays>(relaxed = true)
    var now = 1_700_000_000_000L
    val buzz = BrewBuzz(if (useDisplays) displays else null) { now }
    val handles = mutableListOf<PacketItemDisplay>()
    val trails = mutableListOf<Pair<Location, Location>>()
    val bars = mutableListOf<BossBar>()
    val hidden = mutableListOf<BossBar>()
    val sounds = mutableListOf<Sound>()

    init {
        every { player.isDead } returns false
        every { player.isValid } returns true
        every { player.showBossBar(any()) } answers { bars.add(firstArg()); Unit }
        every { player.hideBossBar(any()) } answers { hidden.add(firstArg()); Unit }
        every { player.playSound(any<Location>(), any<Sound>(), any<SoundCategory>(), any(), any()) } answers {
            sounds.add(secondArg())
            Unit
        }
        every { player.spawnParticle(Particle.TRAIL, any<Location>(), any(), any(), any(), any(), any(), any<Particle.Trail>()) } answers {
            trails.add(secondArg<Location>() to arg<Particle.Trail>(7).target)
            Unit
        }
        every { displays.spawnItem(any(), any()) } answers {
            mockk<PacketItemDisplay>(relaxed = true) { every { isValid } returns true }.also(handles::add)
        }
    }

    fun sip(recipe: BrewRecipe) = buzz.sip(player, BrewDrink(recipe, 9))
    fun step(ms: Long) {
        now += ms
        buzz.tick()
    }
}
