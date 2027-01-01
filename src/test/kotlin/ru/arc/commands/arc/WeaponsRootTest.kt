package ru.arc.commands.arc

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.Material
import org.bukkit.command.CommandSender
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.ServicePriority
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.commands.CommandDispatchTestBase
import ru.arc.dungeons.api.ArcDungeonsService
import ru.arc.util.TextUtils

class WeaponsRootTest : CommandDispatchTestBase() {
    private val command get() = requireNotNull(plugin.getCommand("arcweapons"))
    private val styles = listOf("dragon", "wolf")
    private val spells = listOf("chain", "frost")

    private fun provider(): ArcDungeonsService {
        val service = mockk<ArcDungeonsService>()
        every { service.nativeReady() } returns true
        every { service.maxTestBladeLevel() } returns 100
        every { service.bladeStyleIds() } returns styles
        every { service.staffSpellsReady() } returns true
        every { service.staffSpellIds() } returns spells
        every { service.createTestBlades(any(), any(), any()) } answers {
            secondArg<List<String>>().map { ItemStack(Material.DIAMOND_SWORD) }
        }
        every { service.giveStaffSpells(any(), any()) } returns true
        server.servicesManager.register(ArcDungeonsService::class.java, service, plugin, ServicePriority.Normal)
        return service
    }

    private fun tabs(sender: CommandSender, vararg args: String) =
        command.tabComplete(sender, "arcweapons", arrayOf(*args))

    private fun PlayerMock.messages() = generateSequence { nextComponentMessage() }.joinToString { TextUtils.plain(it) }

    @Test
    fun `registered root forwards styles levels targets and all to the original handlers`() {
        val service = provider()
        val player = server.addPlayer("Tester")
        val target = server.addPlayer("Recipient")
        player.addAttachment(plugin, "arc.test", true)
        (command.executor is OperatorCommand) shouldBe true
        server.dispatchCommand(player, "arcweapons admin") shouldBe true
        val help = player.messages()
        help shouldContain "/arcweapons blade all"
        help shouldContain "/arcweapons blade dragon 60"
        help shouldContain "/arcweapons staff all"
        help shouldNotContain "debug"
        tabs(player, "blade", "dr") shouldBe listOf("dragon")
        tabs(player, "ADMIN", "BLADE", "dragon", "6") shouldBe listOf("60")
        tabs(player, "blade", "dragon", "60", "Re") shouldBe listOf("Recipient")
        tabs(player, "staff", "ch") shouldBe listOf("chain")
        tabs(player, "staff", "chain", "Re") shouldBe listOf("Recipient")

        server.dispatchCommand(player, "arcweapons blade all") shouldBe true
        server.dispatchCommand(player, "arcweapons admin BLADE dragon 60") shouldBe true
        server.dispatchCommand(player, "arcweapons staff all") shouldBe true
        server.dispatchCommand(server.consoleSender, "arcweapons staff chain Recipient") shouldBe true
        verify(exactly = 1) { service.createTestBlades(player, styles, 20) }
        verify(exactly = 1) { service.createTestBlades(player, listOf("dragon"), 60) }
        verify(exactly = 1) { service.giveStaffSpells(player, spells) }
        verify(exactly = 1) { service.giveStaffSpells(target, listOf("chain")) }
        player.inventory.firstEmpty() shouldBe 3
    }

    @Test
    fun `administration alone grants no weapons and each configured action keeps its permission`() {
        val service = provider()
        val admin = server.addPlayer("Admin")
        admin.addAttachment(plugin, "arc.admin", true)
        admin.addAttachment(plugin, "arc.test", false)
        server.dispatchCommand(admin, "arcweapons admin") shouldBe true
        admin.messages() shouldNotContain "/arcweapons"
        tabs(admin, "") shouldBe listOf("admin")
        server.dispatchCommand(admin, "arcweapons blade all")
        server.dispatchCommand(admin, "arcweapons staff all")
        val player = server.addPlayer("Tester")
        player.addAttachment(plugin, "arc.test", true)
        mockkObject(CommandConfig) {
            every { CommandConfig.getCommandPermission("stafftest", "arc.test") } returns "arc.staff.fixture"
            plugin.refreshOperatorPermissions()
            val staffOnly = server.addPlayer("Staves")
            staffOnly.addAttachment(plugin, "arc.staff.fixture", true)
            command.testPermissionSilent(staffOnly) shouldBe true
            tabs(staffOnly, "").toSet() shouldBe setOf("admin", "staff")
            server.dispatchCommand(staffOnly, "arcweapons blade all")
            tabs(player, "") shouldBe listOf("admin", "blade")
            tabs(player, "staff", "") shouldBe emptyList()
            server.dispatchCommand(player, "arcweapons staff all")
            every { CommandConfig.isPlayerOnly("stafftest", false) } returns true
            tabs(server.consoleSender, "staff", "") shouldBe emptyList()
            server.dispatchCommand(server.consoleSender, "arcweapons staff all Tester")
        }
        verify(exactly = 0) {
            service.createTestBlades(any(), any(), any())
            service.giveStaffSpells(any(), any())
        }
    }

    @Test
    fun `missing and partially ready providers report the blocker and hide unavailable completions`() {
        val player = server.addPlayer("Tester")
        player.addAttachment(plugin, "arc.test", true)
        server.dispatchCommand(player, "arcweapons") shouldBe true
        player.messages() shouldContain "ArcDungeons"
        tabs(player, "") shouldBe listOf("admin")
        server.dispatchCommand(player, "arcweapons blade all")
        player.messages() shouldContain "недоступны"
        val service = provider()
        every { service.staffSpellsReady() } returns false
        tabs(player, "") shouldBe listOf("admin", "blade")
        tabs(player, "staff", "") shouldBe emptyList()
        server.dispatchCommand(player, "arcweapons")
        player.messages() shouldContain "посохи недоступны"
        server.dispatchCommand(player, "arcweapons staff all")
        verify(exactly = 0) { service.giveStaffSpells(any(), any()) }
        every { service.staffSpellsReady() } returns true
        every { service.maxTestBladeLevel() } returns 0
        tabs(player, "") shouldBe listOf("admin", "staff")
        tabs(player, "blade", "") shouldBe emptyList()
    }

    @Test
    fun `debug never resolves weapons for an operator player and local console sees readiness`() {
        val admin = server.addPlayer("Admin").apply { isOp = true }
        val service = provider()
        server.dispatchCommand(admin, "arcweapons admin DeBuG") shouldBe true
        tabs(admin, "admin", "de") shouldBe emptyList()
        admin.messages() shouldNotContain "weapons="
        verify(exactly = 0) { service.nativeReady() }
        val console = server.consoleSender
        server.dispatchCommand(console, "arcweapons debug") shouldBe true
        val text = generateSequence { console.nextMessage() }.joinToString()
        text shouldContain "weapons=ArcDungeons"
        text shouldContain "maxBladeLevel=100"
        text shouldContain "staffReady=true"
    }
}
