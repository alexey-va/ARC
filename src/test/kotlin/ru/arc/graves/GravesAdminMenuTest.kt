@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE") // Headless presenter with real native history and action dispatch.

package ru.arc.graves

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.papermc.paper.connection.PlayerGameConnection
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import ru.arc.config.ConfigManager
import ru.arc.gui.ArcMenus
import ru.arc.gui.MenuEscapeBehavior
import ru.arc.paper.menu.PaperDialogClickContext
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogSessionRegistration
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.menu.PaperDialogScreen
import java.util.UUID

class GravesAdminMenuTest : FunSpec({
    test("network admin list shows current graves from all owners with owner and aliased world only") {
        val f = GravesAdminFixture()
        val current = (1L..7L).map(f::record)
        f.menu.open(f.player, current + listOf(f.record(20).copy(phase = NativeGravePhase.CLAIMED),
            f.record(21).copy(phase = NativeGravePhase.REVIEW), f.record(22).copy(expiresAt = 1)))
        f.screen.buttons.count { it.id.value.startsWith("admin_grave_") } shouldBe 6
        f.text() shouldContain "Owner7 · Ванильный мир"
        f.text() shouldNotContain "survival"
        f.text() shouldNotContain "vanilla"
        f.screen.buttons.none { "claim" in it.id.value || "teleport" in it.id.value } shouldBe true
        PlainTextComponentSerializer.plainText().serialize(f.screen.exitButton!!.label) shouldBe "Закрыть"
        f.click("next_page")
        f.requests shouldBe listOf(1 to null)
        f.menu.open(f.player, current, page = 1)
        f.click("admin_grave_0")
        f.screen.id shouldBe "graves.admin.detail"
        f.opened shouldBe emptyList()
        f.teleported shouldBe emptyList()
        f.closed shouldBe 0
        f.click("admin_contents")
        f.opened shouldBe listOf(f.record(1).id)
        f.teleported shouldBe emptyList()
    }

    test("the card identifies the selected grave and only dispatches its UUID to the chosen action") {
        val f = GravesAdminFixture()
        val target = f.record(2).copy(x = -312, y = 81, z = 778)
        val duplicateOwner = target.copy(id = f.record(3).id, createdAt = 3, x = 89)
        f.menu.open(f.player, listOf(target, duplicateOwner))
        f.click("admin_grave_1")
        f.text() shouldContain "Могила игрока Owner2"
        f.text() shouldContain "Ванильный мир"
        f.text() shouldContain "-312, 81, 778"
        f.text() shouldContain "Бессрочно"
        f.text() shouldNotContain "survival"
        f.screen.buttons.map { it.id.value } shouldBe listOf("admin_contents", "admin_teleport")
        (f.screen.buttons.sumOf { it.width } + 2 <= 300) shouldBe true
        f.screen.buttons.map { plain(it.label) } shouldBe listOf("Содержимое ›", "Телепортироваться")
        plain(f.screen.buttons.first().tooltip) shouldContain "только посмотреть"
        plain(f.screen.buttons.last().tooltip) shouldContain "без оплаты"
        plain(checkNotNull(f.screen.exitButton).label) shouldBe "‹ Назад"
        f.click("admin_teleport")
        f.teleported shouldBe listOf(target.id)
        f.opened shouldBe emptyList()
    }

    test("expired list and detail clicks reload the filtered page without dispatching an action") {
        for (action in listOf(null, "admin_contents", "admin_teleport")) {
            val f = GravesAdminFixture()
            val records = (1L..7L).map(f::record).map { it.copy(expiresAt = f.now + 1) }
            f.menu.open(f.player, records, page = 1, serverFilter = "survival")
            if (action != null) f.click("admin_grave_0")
            f.now++
            f.click(action ?: "admin_grave_0")
            f.requests shouldBe listOf(1 to "survival")
            f.opened shouldBe emptyList()
            f.teleported shouldBe emptyList()
        }
    }

    test("revoked access or disconnect blocks both actions on an already visible card") {
        for (online in listOf(true, false)) {
            val f = GravesAdminFixture()
            f.menu.open(f.player, listOf(f.record(1)))
            f.click("admin_grave_0")
            f.admin = !online
            every { f.player.isOnline } returns online
            f.click("admin_contents")
            f.click("admin_teleport")
            f.opened shouldBe emptyList()
            f.teleported shouldBe emptyList()
            f.closed shouldBe if (online) 2 else 0
        }
    }

    test("revoked admin access prevents stale contents page and refresh callbacks") {
        val f = GravesAdminFixture()
        f.menu.open(f.player, (1L..7L).map(f::record))
        val reopen = f.reopen!!
        f.admin = false
        f.click("admin_grave_0")
        f.click("next_page")
        reopen()
        f.opened shouldBe emptyList()
        f.requests shouldBe emptyList()
        f.screen.id shouldBe "graves.admin"
        f.closed shouldBe 3
    }

    test("the native footer reloads the actual filtered page and rejects stale detail clicks for either Escape setting") {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("GravesHistory")
            val player: Player = spyk(paper.addPlayer("Inspector"))
            every { player.isOnline } returns true
            every { player.hasPermission(GRAVES_ADMIN_PERMISSION) } returns true
            var closes = 0
            every { player invokeNoArgs "closeDialog" } answers { closes++; Unit }
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            lateinit var shown: PaperDialogScreen
            lateinit var registration: PaperDialogSessionRegistration
            PaperDialogRuntime(plugin) { _, screen, keys -> shown = screen; registration = keys }.use { runtime ->
                fun key(id: String): Key = Key.key(registration.key(
                    (shown.buttons + listOfNotNull(shown.exitButton)).single { it.id.value == id }.id))
                fun send(key: Key) = runtime.onCustomClick(mockk {
                    every { commonConnection } returns connection
                    every { identifier } returns key
                    every { dialogResponseView } returns null
                })
                val records = (1L..7L).map(::adminRecord) + adminRecord(8).copy(server = "parkour")
                for (escapeBack in listOf(true, false)) {
                    val requests = mutableListOf<Pair<Int, String?>>()
                    lateinit var menu: GravesAdminMenu
                    menu = GravesAdminMenu(GravesConfig(ConfigManager.empty()).snapshot(), { Component.text("Ванильный мир") },
                        requestPage = { viewer, page, server -> requests += page to server; menu.loading(viewer) },
                        openContents = { _, _ -> error("Unexpected contents") },
                        teleport = { _, _ -> error("Stale teleport") },
                        showDialog = { viewer, screen, reopen, dismiss ->
                            val back = MenuEscapeBehavior.footerGoesBack(screen, escapeBack)
                            runtime.openInFlow(viewer, ArcMenus.prepareDialog(screen, back, graveCloseButton()),
                                reopen, dismiss, !back)
                        }, closeDialog = runtime::close)
                    runtime.beginFlow(player)
                    menu.open(player, records, serverFilter = "survival")
                    val initialCloses = closes
                    send(key("next_page"))
                    repeat(3) {
                        requests.last() shouldBe (1 to "survival")
                        menu.open(player, records, requests.last().first, requests.last().second)
                        plain(shown.buttons.first().label) shouldContain "Owner1"
                        send(key("admin_grave_0"))
                        shown.id shouldBe "graves.admin.detail"
                        val stale = key("admin_teleport")
                        send(key("back"))
                        shown.id shouldBe "graves.admin"
                        requests.size shouldBe it + 2
                        send(stale)
                        closes shouldBe initialCloses
                    }
                    menu.open(player, records, requests.last().first, requests.last().second)
                    send(key("previous_page"))
                    requests.last() shouldBe (0 to "survival")
                    menu.open(player, records, serverFilter = "survival")
                    send(key("close_graves"))
                    closes shouldBe initialCloses + 1
                    runtime.hasCurrentVisit(player) shouldBe false
                }
            }
        }
    }

    test("optional server filter and unavailable empty and loading states remain read only") {
        val f = GravesAdminFixture()
        var dismissals = 0
        f.menu.loading(f.player) { dismissals++ }
        f.text() shouldContain "Загружаем"
        f.onDismiss()
        dismissals shouldBe 1
        f.menu.open(f.player, null)
        f.text() shouldContain "Не удалось загрузить"
        f.menu.open(f.player, emptyList())
        f.text() shouldContain "Активных могил по этому запросу нет"
        f.menu.open(f.player, listOf(f.record(1), f.record(2).copy(server = "parkour")), serverFilter = "parkour")
        f.screen.buttons.size shouldBe 1
        f.text() shouldContain "Owner2"
        f.text() shouldNotContain "Owner1"
    }
})

private class GravesAdminFixture {
    val player = mockk<Player>(relaxed = true)
    var admin = true
    var closed = 0
    var now = 1_000L
    lateinit var screen: PaperDialogScreen
    var reopen: (() -> Unit)? = null
    var onDismiss: () -> Unit = {}
    val opened = mutableListOf<UUID>()
    val teleported = mutableListOf<UUID>()
    val requests = mutableListOf<Pair<Int, String?>>()
    val menu: GravesAdminMenu

    init {
        every { player.isOnline } returns true
        every { player.hasPermission(GRAVES_ADMIN_PERMISSION) } answers { admin }
        menu = GravesAdminMenu(GravesConfig(ConfigManager.empty()).snapshot(), { Component.text("Ванильный мир") },
            { _, page, filter -> requests += page to filter }, { _, id -> opened += id }, { _, id -> teleported += id },
            { _, value, callback, dismissed -> screen = value; reopen = callback; onDismiss = dismissed }, { closed++ }, { now })
    }

    fun record(id: Long) = adminRecord(id)
    fun click(id: String) {
        val context = mockk<PaperDialogClickContext>()
        every { context.player } returns player
        screen.buttons.single { it.id.value == id }.onClick.handle(context)
    }
    fun text() = PlainTextComponentSerializer.plainText().serialize(screen.buttons.fold(
        screen.body.fold(Component.empty().append(screen.title)) { a, b -> a.append(b.text) },
    ) { a, b -> a.append(b.label) })
}

private fun adminRecord(id: Long) =
    NativeGraveRecord(UUID(0, id), UUID(1, id), "Owner$id", "survival", "vanilla", 0, 64, 0, id, -1, 0, emptyList())

private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
