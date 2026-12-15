package ru.arc.commands

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import org.bukkit.command.CommandSender
import org.bukkit.command.Command as BukkitCommand
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import io.kotest.matchers.shouldBe
import org.mockito.Mockito.mock
import ru.arc.TestBase
import ru.arc.commands.arc.ArcCommand
import ru.arc.commands.arc.subcommands.FurnitureSubCommand
import ru.arc.itemcatalog.ItemsCatalogModule

class FurnitureCommandAccessTest : TestBase() {
    private lateinit var arcCommand: ArcCommand
    private lateinit var command: BukkitCommand

    @BeforeEach
    override fun setUpBase() {
        super.setUpBase()
        mockkObject(FurnitureSubCommand)
        every { FurnitureSubCommand.name } returns "furniture"
        every { FurnitureSubCommand.aliases } returns listOf("мебель")
        every { FurnitureSubCommand.isAvailable() } returns true
        every { FurnitureSubCommand.permission } returns "arc.furniture.admin"
        every { FurnitureSubCommand.playerOnly } returns true
        every { FurnitureSubCommand.isPublicAction(any()) } answers { callOriginal() }
        arcCommand = ArcCommand()
        command = mock(BukkitCommand::class.java)
    }

    @AfterEach
    fun unmockFurnitureCommand() {
        unmockkObject(FurnitureSubCommand)
    }

    @Test
    fun `only exact public furniture actions bypass admin permission`() {
        every { FurnitureSubCommand.execute(any<CommandSender>(), any<Array<String>>()) } returns true
        val visitor = server.addPlayer("FurnitureVisitor")
        listOf("guide", "gallery", "recipes").forEach { action ->
            arcCommand.onCommand(visitor, command, "arc", arrayOf("furniture", action)) shouldBe true
        }
        val cleanup = arcCommand.onCommand(visitor, command, "arc", arrayOf("furniture", "cleanup", "4"))
        val guideWithExtraArg = arcCommand.onCommand(visitor, command, "arc", arrayOf("furniture", "guide", "extra"))

        cleanup shouldBe true
        guideWithExtraArg shouldBe true
        arcCommand.onCommand(visitor, command, "arc", arrayOf("furniture", "recipes", "extra")) shouldBe true
        arcCommand.onCommand(visitor, command, "arc", arrayOf("furniture", "bench")) shouldBe true
        verify(exactly = 3) { FurnitureSubCommand.execute(any<CommandSender>(), any<Array<String>>()) }
    }

    @Test
    fun `bench checks admin access on dispatch direct use and completion independently of catalog grants`() {
        val player = server.addPlayer("WorkshopViewer")
        val rights = player.addAttachment(plugin, "arc.items.catalog.give", true)
        val bench = arrayOf("furniture", "bench")
        fun complete(prefix: String) = arcCommand.onTabComplete(player, command, "arc", arrayOf("furniture", prefix))

        mockkObject(ItemsCatalogModule) {
            every { ItemsCatalogModule.furnitureRecipesEnabled() } returns true
            every { ItemsCatalogModule.openFurnitureWorkbench(any()) } returns Unit
            every { ItemsCatalogModule.openFurnitureRecipes(any(), null) } returns Unit

            complete("b") shouldBe emptyList()
            arcCommand.onCommand(player, command, "arc", bench) shouldBe true
            FurnitureSubCommand.execute(player, arrayOf("bench")) shouldBe true
            verify(exactly = 0) { ItemsCatalogModule.openFurnitureWorkbench(any()) }

            rights.setPermission("arc.items.catalog.give", false)
            rights.setPermission("arc.furniture.admin", true)
            complete("B") shouldBe listOf("bench")
            arcCommand.onTabComplete(player, command, "arc", bench + "") shouldBe emptyList()
            arcCommand.onCommand(player, command, "arc", arrayOf("мебель", "BENCH")) shouldBe true
            arcCommand.onCommand(player, command, "arc", bench + "extra") shouldBe true
            arcCommand.onCommand(server.consoleSender, command, "arc", bench) shouldBe true
            arcCommand.onCommand(player, command, "arc", arrayOf("furniture", "recipes")) shouldBe true
            verify(exactly = 1) { ItemsCatalogModule.openFurnitureWorkbench(player) }
            verify(exactly = 1) { ItemsCatalogModule.openFurnitureRecipes(player, null) }

            every { ItemsCatalogModule.furnitureRecipesEnabled() } returns false
            complete("b") shouldBe emptyList()
            complete("c") shouldBe listOf("cleanup")
        }
    }
}
