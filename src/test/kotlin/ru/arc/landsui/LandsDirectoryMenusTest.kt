package ru.arc.landsui

import com.google.gson.GsonBuilder
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.land.Land
import me.angeschossen.lands.api.land.enums.LandType
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.gui.ArcDialogPresentation
import ru.arc.gui.ArcMenus
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogInputId
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

class LandsDirectoryMenusTest : StringSpec({
    "Lands decides visibility, including excluded owners, with no administrative fallback" {
        MockBukkitTestRuntime.open().use {
            val integration = mockk<LandsIntegration>(relaxed = true)
            val player = mockk<Player>(relaxed = true)
            val owner = UUID.randomUUID()
            val id = mockk<ULID>()
            val public = mockk<Land>()
            every { id.toString() } returns "public"
            every { public.ulid } returns id
            every { public.exists() } returns true
            every { public.landType } returns LandType.LAND
            every { public.name } returns "Берег"
            every { public.ownerUID } returns owner
            every { public.chunksAmount } returns 12
            every { public.playersAmount } returns 5
            val first = mockk<me.angeschossen.lands.api.levels.Level>()
            every { first.previous } returns null
            every { public.level } returns first
            val deleted = mockk<Land>()
            every { deleted.exists() } returns false
            val others = listOf(LandType.ADMIN, LandType.CAMP).map { type ->
                val land = mockk<Land>()
                every { land.exists() } returns true
                every { land.landType } returns type
                land
            }
            every { player.hasPermission("lands.admin.command.edit") } returns true
            landsDirectoryEntries(integration, player) shouldBe emptyList()
            verify(exactly = 0) { integration.getSortingContext(any()) }
            every { player.hasPermission("lands.admin.command.edit") } returns false
            every { player.hasPermission("lands.command.list") } returns true
            val hidden = mockk<Land>()
            every { integration.lands } returns listOf(public, hidden)
            every { integration.getSortingContext("land")!!.targets } returns others + public + deleted
            landsDirectoryEntries(integration, player) shouldBe listOf(LandsDirectoryEntry("public", "Берег", owner, 12, 5))
            every { integration.getSortingContext("land") } returns null
            landsDirectoryEntries(integration, player) shouldBe emptyList()
            verify(exactly = 0) { integration.lands }
            verify(exactly = 0) { integration.getLandPlayer(any()) }
            verify(exactly = 0) { public.balance }
        }
    }

    "native search keeps page and draft, top covers the full list and stale cards never select a settlement" {
        MockBukkitTestRuntime.open().use {
            val player = mockk<Player>(relaxed = true)
            val gateway = mockk<LandsUiGateway>()
            val owner = UUID.randomUUID()
            val names = listOf("Янтарный лес", "Лесное озеро", "Северный лес", "ДолинаСеверныхСтроителей",
                "Лесная речка", "Лесной порт", "Лесная дача", "Зимний лес", "Белый лес", "Тихий лес",
                "Заречье", "Вершина", "Лесные холмы", "Чайная роща")
            var entries = names.mapIndexed { i, name ->
                LandsDirectoryEntry("land$i", name, owner, if (i == 10 || i == 11) 121 else i + 1, i + 2,
                    panorama = 4, motto = "За мостом всегда горит свет")
            }
            var permitted = true
            every { player.hasPermission("lands.command.list") } answers { permitted }
            every { gateway.publicLands(player) } answers { entries }
            every { gateway.directoryOwner(any(), any()) } returns null
            every { gateway.playerName(owner) } returns "Mira"
            val click = mockk<PaperDialogClickContext>()
            var draft = ""
            every { click.text(PaperDialogInputId.of("query")) } answers { draft }
            var denied = 0
            val menus = LandsDirectoryMenus(LandsUiConfig.defaults(), gateway) { denied++ }
            val theme = ArcDialogPresentation("arc:dialog_ui")
            val exports = linkedMapOf<String, Any>()
            mockkObject(ArcMenus)
            try {
                lateinit var screen: PaperDialogScreen
                var reopen: (() -> Unit)? = null
                every { ArcMenus.dialogDecoration } returns theme.decoration
                every { ArcMenus.openDialog(player, any(), any(), any(), any()) } answers {
                    screen = secondArg()
                    reopen = arg(3)
                }
                fun capture(name: String) {
                    exports[name] = exportLandsDialogScreen(theme.screen(screen, true)) +
                        ("draft" to screen.inputs.firstOrNull()?.initial.orEmpty())
                }
                fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
                fun button(id: String) = screen.buttons.single { it.id.value == id }
                fun press(id: String) {
                    val button = button(id)
                    button.closeDialogBeforeAction shouldBe false
                    button.onClick.handle(click)
                }
                fun body() = screen.body.joinToString { plain(it.text) }
                menus.available(player) shouldBe true
                menus.open(player, top = false)
                screen.id shouldBe "lands.directory"
                screen.buttons.last().id.value shouldBe "next"
                capture("directory")
                draft = "  лЕс "
                press("search")
                screen.inputs.single().initial shouldBe "лЕс"
                body().contains("найдено 10") shouldBe true
                draft = "лЕс"
                press("next")
                screen.buttons.last().id.value shouldBe "previous"
                plain(button("result_1").tooltip).contains("Янтарный лес") shouldBe true
                capture("directory-filtered")
                draft = "Лесная"
                val restore = checkNotNull(reopen)
                press("result_1")
                screen.id shouldBe "lands.directory-details"
                screen.buttons.isEmpty() shouldBe true
                screen.exitButton!!.closeDialogBeforeAction shouldBe false
                body().contains("Mira") shouldBe true
                body().contains("«За мостом всегда горит свет»") shouldBe true
                body().codePointAt(0) shouldBe 0x10C014
                capture("directory-details")
                restore()
                screen.id shouldBe "lands.directory"
                screen.inputs.single().initial shouldBe "Лесная"
                body().contains("Страница 2 из 2") shouldBe true
                entries = entries.filterNot { it.name == "Янтарный лес" }
                press("result_1")
                screen.id shouldBe "lands.directory"
                body().contains("больше недоступно") shouldBe true
                screen.buttons.none { it.id.value == "result_1" } shouldBe true
                draft = "<red>лес"
                press("search")
                body().contains("«<red>лес»") shouldBe true
                screen.buttons.map { it.id.value } shouldBe listOf("search", "clear")
                press("clear")
                screen.inputs.single().initial shouldBe ""
                draft = ""
                press("top")
                screen.id shouldBe "lands.directory-top"
                screen.inputs.isEmpty() shouldBe true
                plain(button("result_0").label).contains("Вершина") shouldBe true
                plain(button("result_1").label).contains("Заречье") shouldBe true
                capture("directory-top")
                press("next")
                plain(button("result_0").label).contains("13.") shouldBe true
                screen.buttons.map { it.id.value } shouldBe listOf("result_0", "previous")
                capture("directory-top-last")
                val longName = "Щ".repeat(24)
                entries = listOf(LandsDirectoryEntry("long", longName, owner, 1234567, 17))
                menus.open(player, top = true)
                plain(button("result_0").label).contains("…") shouldBe true
                plain(button("result_0").label).contains("1234567") shouldBe true
                plain(button("result_0").tooltip).contains(longName) shouldBe true
                entries = (1..200).map { LandsDirectoryEntry("new$it", "Хутор $it", owner, it, 1) }
                menus.open(player, top = true)
                plain(button("result_0").label).contains("Хутор 200") shouldBe true
                val other = UUID.randomUUID()
                every { gateway.playerName(other) } returns "Moss"
                every { gateway.playerName(owner) } returns "IIILV"
                every { gateway.directoryOwner("iiiLV", setOf(owner, other)) } returns owner
                entries = listOf(
                    LandsDirectoryEntry("old", "IIILV Север", other, 30_000, 4, directoryScore(30_000, 8, 0.25)),
                    LandsDirectoryEntry("house", "HouseofFallen", owner, 9_663, 19, directoryScore(9_663, 8)),
                    LandsDirectoryEntry("near", "IIILV Юг", other, 3_000, 3, directoryScore(3_000, 3)),
                    LandsDirectoryEntry("exact", "IIILV", other, 1, 1),
                )
                menus.open(player, top = false)
                fun result(index: Int) = plain(button("result_$index").label)
                body().contains("активность участников") shouldBe true
                result(0).contains("HouseofFallen") shouldBe true
                result(1).contains("IIILV Юг") shouldBe true
                capture("directory-ranked")
                draft = "iiiLV"
                press("search")
                result(0).contains("IIILV") shouldBe true
                result(0).contains("Север") shouldBe false
                result(0).contains("Юг") shouldBe false
                result(1).contains("HouseofFallen") shouldBe true
                result(2).contains("IIILV Юг") shouldBe true
                result(3).contains("IIILV Север") shouldBe true
                press("clear")
                press("top")
                result(0).contains("IIILV Север") shouldBe true
                body().contains("активность участников") shouldBe false
                permitted = false
                press("result_0")
                denied shouldBe 1
                menus.available(player) shouldBe false
                verify(exactly = 0) { gateway.select(player, any()) }
                verify(exactly = 0) { gateway.managementView(player, any()) }
                verify(exactly = 0) { gateway.searchLands(player, any()) }
                verify(exactly = 0) { gateway.execute(player, any()) }
                val output = Path.of("build/reports/lands-command-ui/directory.json")
                Files.createDirectories(output.parent)
                Files.writeString(output, GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(exports))
            } finally {
                unmockkObject(ArcMenus)
            }
        }
    }
})
