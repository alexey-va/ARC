package ru.arc.commands.arc

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.verify
import org.junit.jupiter.api.Test
import ru.arc.commands.CommandDispatchTestBase
import ru.arc.travelanchors.TravelAnchorsModule
import ru.arc.util.TextUtils

class AnchorsRootTest : CommandDispatchTestBase() {
    @Test
    fun `players can give themselves an anchor and a staff or name a recipient and amount`() {
        val issuer = server.addPlayer("Issuer")
        val target = server.addPlayer("Target")
        issuer.addAttachment(plugin, "arc.travelanchors.admin", true).setPermission("arc.admin", false)
        val command = requireNotNull(plugin.getCommand("arcanchors"))
        fun suggest(vararg args: String) = command.tabComplete(issuer, "arcanchors", arrayOf(*args))

        mockkObject(TravelAnchorsModule) {
            every { TravelAnchorsModule.isEnabled } returns true
            every { TravelAnchorsModule.giveAnchors(any(), any()) } returns 1
            every { TravelAnchorsModule.giveStaffs(any(), any()) } returns 1
            every { TravelAnchorsModule.giveSharedAnchors(any(), any()) } returns 8
            suggest("").toSet() shouldBe setOf("admin", "give", "public", "staff")
            suggest("AdMiN", "gIvE", "Tar") shouldBe listOf("Target")
            suggest("staff", "Target", "6") shouldBe listOf("64")
            suggest("unknown", "") shouldBe emptyList()

            server.dispatchCommand(issuer, "arcanchors admin") shouldBe true
            val help = generateSequence { issuer.nextComponentMessage() }.joinToString { TextUtils.plain(it) }
            help shouldContain "/arcanchors give"
            help shouldContain "/arcanchors staff"
            help shouldContain "/arcanchors public"
            help shouldNotContain "debug"

            server.dispatchCommand(issuer, "arcanchors give") shouldBe true
            server.dispatchCommand(issuer, "arcanchors staff") shouldBe true
            server.dispatchCommand(issuer, "arcanchors ADMIN PuBlIc Target 8") shouldBe true
            verify(exactly = 1) {
                TravelAnchorsModule.giveAnchors(issuer, 1)
                TravelAnchorsModule.giveStaffs(issuer, 1)
                TravelAnchorsModule.giveSharedAnchors(target, 8)
            }
        }
    }

    @Test
    fun `console needs a target and admin alone or an unavailable module grants no items or target hints`() {
        val admin = server.addPlayer("Admin")
        val grants = admin.addAttachment(plugin, "arc.admin", true)
        grants.setPermission("arc.travelanchors.admin", false)
        val console = server.consoleSender
        val command = requireNotNull(plugin.getCommand("arcanchors"))

        mockkObject(TravelAnchorsModule) {
            every { TravelAnchorsModule.isEnabled } returns true
            every { TravelAnchorsModule.giveAnchors(any(), any()) } returns 16
            command.tabComplete(admin, "arcanchors", arrayOf("give", "")) shouldBe emptyList()
            server.dispatchCommand(admin, "arcanchors give") shouldBe true
            server.dispatchCommand(console, "arcanchors give") shouldBe true
            server.dispatchCommand(console, "arcanchors give Admin 0") shouldBe true
            grants.setPermission("arc.travelanchors.admin", true)
            every { TravelAnchorsModule.isEnabled } returns false
            command.tabComplete(admin, "arcanchors", arrayOf("give", "")) shouldBe emptyList()
            server.dispatchCommand(admin, "arcanchors give") shouldBe true
            verify(exactly = 0) { TravelAnchorsModule.giveAnchors(any(), any()) }

            every { TravelAnchorsModule.isEnabled } returns true
            server.dispatchCommand(console, "arcanchors give Admin 16") shouldBe true
            verify(exactly = 1) { TravelAnchorsModule.giveAnchors(admin, 16) }
        }
    }

    @Test
    fun `only the local console can inspect anchor diagnostics`() {
        val admin = server.addPlayer("Admin").apply { isOp = true }
        val command = requireNotNull(plugin.getCommand("arcanchors"))
        mockkObject(TravelAnchorsModule) {
            every { TravelAnchorsModule.isEnabled } returns false
            server.dispatchCommand(admin, "arcanchors admin DeBuG") shouldBe true
            command.tabComplete(admin, "arcanchors", arrayOf("admin", "DeBuG", "")) shouldBe emptyList()
            verify(exactly = 0) { TravelAnchorsModule.isEnabled }

            val console = server.consoleSender
            server.dispatchCommand(console, "arcanchors debug") shouldBe true
            val snapshot = generateSequence { console.nextMessage() }.joinToString()
            snapshot shouldContain "travelAnchors=false"
            snapshot shouldContain "permission=arc.travelanchors.admin"
        }
    }
}
