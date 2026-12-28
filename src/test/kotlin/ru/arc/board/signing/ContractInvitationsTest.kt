package ru.arc.board.signing

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Color
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeInstance
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.util.BoundingBox
import org.mockbukkit.mockbukkit.entity.PlayerMock
import ru.arc.board.BoardReceipt
import ru.arc.board.ReceiptState
import ru.arc.board.agreements.Agreement
import ru.arc.board.agreements.AgreementActions
import ru.arc.board.agreements.AgreementDialogs
import ru.arc.board.agreements.AgreementPhase
import ru.arc.board.agreements.Party
import ru.arc.board.agreements.sheet
import ru.arc.board.money.BoardTransfer
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.display.PacketBlockDisplay
import ru.arc.paper.display.PacketTextDisplay
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.util.TextUtil
import java.util.UUID

private fun offerFor(viewer: UUID): Agreement {
    val customer = Party(UUID.randomUUID(), "Builder")
    val receipt = BoardReceipt(UUID.randomUUID(), customer.id, BoardTransfer.RESERVE, -1500, 1, ReceiptState.CONFIRMED)
    return Agreement(UUID.randomUUID(), 2, customer, Party(viewer, "Reader"), "Сделать мост", 15, 2, 1, 1,
        phase = AgreementPhase.OFFER, reserve = receipt)
}

class ContractInvitationsTest : StringSpec({
    "the three announcement rows link to one private card without exposing the terms or a sign action" {
        val offer = offerFor(UUID.randomUUID())
        val raw = offerAnnouncement(offer.id)
        val message = TextUtil.mm(raw)
        val plain = PlainTextComponentSerializer.plainText().serialize(message)
        val rows = plain.lines()
        rows.size shouldBe 5
        rows.first() shouldBe ""
        rows.last() shouldBe ""
        rows[1].endsWith("Вам предложили договор") shouldBe true
        rows[2].endsWith("Заказчик внёс оплату в резерв.") shouldBe true
        raw.contains(offer.customer.name) shouldBe false
        raw.contains(offer.contractor.name) shouldBe false
        rows[3].contains('\uE532') shouldBe true
        rows[3].endsWith("Нажмите, чтобы открыть условия") shouldBe true
        raw.contains(offer.terms) shouldBe false
        raw.contains('%') shouldBe false
        fun links(c: Component): List<ClickEvent<*>> = listOfNotNull(c.clickEvent()) + c.children().flatMap(::links)
        links(message) shouldBe List(3) { ClickEvent.runCommand("/arc board deal ${offer.id}") }
        val page = ContractParchment(offer.sheet())
        val copy = page.body + page.invitation()
        copy.any { it.key == "customerInk" } shouldBe true
        copy.any { it.key in listOf("quill", "signature", "wax") } shouldBe false
        copy.filterIsInstance<ParchmentPart.Text>().single { it.key == "label" }.value shouldBe "Открыть"
    }

    "the whole sheet including the roller opens, never its back, empty corners or a distant block" {
        val top = BoundingBox(0.0, .5, 0.0, 1.0, 1.0, 1.0)
        val page = requireNotNull(ParchmentPlacement.fit(top, 0f, listOf(top)))
        fun fromAbove(x: Double, y: Double, height: Double = 2.6, reach: Double = 4.5) =
            page.invitationHit(Location(null, .5 - x * page.pixel, height, .5 - y * page.pixel, 0f, 90f), reach)
        for (x in listOf(-127.0, 0.0, 127.0)) for (y in listOf(-94.0, 0.0, 94.0))
            (fromAbove(x, y) != null) shouldBe true
        (fromAbove(139.0, 99.0) != null) shouldBe true
        fromAbove(139.0, 90.0) shouldBe null
        fromAbove(0.0, 0.0, reach = 1.0) shouldBe null
        fromAbove(0.0, 0.0, height = .7) shouldBe null
        val boxes = oakShelf()
        val wall = requireNotNull(ParchmentPlacement.fitShelf(boxes.first(), BlockFace.NORTH, boxes))
        val at = wall.anchor(null)
        (wall.invitationHit(Location(null, at.x, at.y, .0), 4.5) != null) shouldBe true
        wall.invitationHit(Location(null, at.x, at.y, 1.7, 180f, 0f), 4.5) shouldBe null
    }

    "only the invited player sees the glow and can read the card in Survival and Creative for three minutes" {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ContractCopy")
            // MockBukkit has no default for the Paper block-interaction range.
            val reach = mockk<AttributeInstance> { every { value } returns 4.5 }
            val player = object : PlayerMock(paper.server, "Reader") {
                override fun getAttribute(attribute: Attribute): AttributeInstance? =
                    if (attribute == Attribute.BLOCK_INTERACTION_RANGE) reach else super.getAttribute(attribute)
            }
            paper.server.addPlayer(player)
            val other = paper.addPlayer("Observer")
            player.addAttachment(plugin, "arc.board", true)
            other.addAttachment(plugin, "arc.board", true)
            val offer = offerFor(player.uniqueId)
            val clock = TestTaskScheduler()
            val table = mockk<SigningTable>()
            val top = BoundingBox(4.0, 79.0, 4.0, 5.0, 80.0, 5.0)
            val page = requireNotNull(ParchmentPlacement.fit(top, 0f, listOf(top)))
            val world = player.world
            val block = world.getBlockAt(4, 79, 4)
            val near = Location(world, 4.5, 80.0, 4.5, 0f, 90f)
            player.teleport(near)
            other.teleport(near)
            var clear = true
            every { table.supported(player, any()) } returns true
            every { table.visible(player, any()) } answers { clear }
            every { table.valid(player, any()) } returns true
            every { table.sees(player, any()) } answers { clear }
            val displays = mockk<PaperPacketDisplays>(relaxed = true)
            val edge = mockk<PacketBlockDisplay>(relaxed = true) { every { isValid } returns true }
            val words = mockk<PacketTextDisplay>(relaxed = true) { every { isValid } returns true }
            val anchors = mutableListOf<Location>()
            every { displays.spawnBlock(capture(anchors), any()) } returns edge
            every { displays.spawnText(any(), any()) } returns words
            mockkObject(AgreementDialogs, AgreementActions)
            try {
                var current: Agreement? = offer
                every { AgreementActions.detail(player, offer.id, any()) } answers { thirdArg<(Agreement?) -> Unit>()(current) }
                var opened = 0
                every { AgreementDialogs.openDetail(player, offer.id) } answers { opened++ }
                LifecycleTaskScope(clock).use { tasks ->
                    ContractInvitations(plugin, tasks, table, lazyOf(displays)) { true }.use { invitations ->
                        fun click(action: Action, hand: EquipmentSlot = EquipmentSlot.HAND, viewer: Player = player,
                                  denied: Boolean = false): PlayerInteractEvent {
                            val event = PlayerInteractEvent(viewer, action, null, block, BlockFace.UP, hand)
                            if (denied) event.setUseInteractedBlock(Event.Result.DENY)
                            invitations.use(event)
                            return event
                        }
                        invitations.offer(offer.copy(phase = AgreementPhase.FUNDING), world, page)
                        invitations.offer(offer.copy(reserve = null), world, page)
                        clock.timerCount() shouldBe 0
                        invitations.offer(offer, world, page)
                        invitations.offer(offer, world, page)
                        clock.timerCount() shouldBe 1
                        verify {
                            edge.isGlowing = true
                            edge.glowColorOverride = Color.fromRGB(0xFFD66E)
                            edge.isVisibleByDefault = false
                            edge.showTo(player.uniqueId)
                            words.isVisibleByDefault = false
                            words.showTo(player.uniqueId)
                        }
                        verify(exactly = 0) {
                            words.isGlowing = true
                            edge.showTo(other.uniqueId)
                            words.showTo(other.uniqueId)
                            edge.showTo(offer.customer.id)
                        }
                        click(Action.RIGHT_CLICK_BLOCK, viewer = other).useInteractedBlock() shouldBe Event.Result.ALLOW
                        click(Action.RIGHT_CLICK_BLOCK, EquipmentSlot.OFF_HAND).useItemInHand() shouldBe Event.Result.DENY
                        click(Action.RIGHT_CLICK_BLOCK, denied = true)
                        clear = false
                        click(Action.LEFT_CLICK_BLOCK)
                        clear = true
                        opened shouldBe 0
                        for (mode in listOf(GameMode.SURVIVAL, GameMode.CREATIVE)) {
                            player.gameMode = mode
                            for (action in listOf(Action.RIGHT_CLICK_BLOCK, Action.LEFT_CLICK_BLOCK)) {
                                val event = click(action)
                                event.useInteractedBlock() shouldBe Event.Result.DENY
                                event.useItemInHand() shouldBe Event.Result.DENY
                            }
                        }
                        opened shouldBe 4
                        current = null
                        clock.tick(200)
                        click(Action.RIGHT_CLICK_BLOCK)
                        opened shouldBe 4
                        current = offer
                        clock.tick(200)
                        click(Action.RIGHT_CLICK_BLOCK)
                        opened shouldBe 5
                        clock.tick(3199)
                        click(Action.RIGHT_CLICK_BLOCK)
                        opened shouldBe 6
                        clock.tick()
                        click(Action.RIGHT_CLICK_BLOCK)
                        opened shouldBe 6
                        clock.timerCount() shouldBe 0
                        verify { edge.remove(); words.remove() }
                        invitations.offer(offer, world, page)
                        current = offer.copy(phase = AgreementPhase.CANCELLED)
                        clock.tick(200)
                        clock.timerCount() shouldBe 0
                        invitations.offer(offer, world, page)
                        invitations.remove(player.uniqueId, offer.id)
                        clock.timerCount() shouldBe 0
                        // A second nearby offer must not double the scene. The closest one wins on approach.
                        anchors.clear()
                        invitations.offer(offer, world, page)
                        val count = anchors.size
                        (count > 0) shouldBe true
                        val away = top.clone().shift(5.0, .0, .0)
                        val second = requireNotNull(ParchmentPlacement.fit(away, 0f, listOf(away)))
                        invitations.offer(offerFor(player.uniqueId), world, second)
                        anchors.size shouldBe count
                        player.teleport(near.clone().add(5.0, 0.0, 0.0))
                        clock.tick(10)
                        anchors.size shouldBe count * 2
                        anchors.last() shouldBe second.anchor(world)
                        player.teleport(near.clone().add(30.0, 0.0, 0.0))
                        clock.tick(10)
                        anchors.size shouldBe count * 2
                        player.teleport(near)
                        clock.tick(10)
                        anchors.last() shouldBe page.anchor(world)
                    }
                    clock.timerCount() shouldBe 0
                }
            } finally {
                unmockkObject(AgreementDialogs, AgreementActions)
            }
        }
    }
})
