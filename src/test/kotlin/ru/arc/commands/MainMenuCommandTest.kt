package ru.arc.commands

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import org.bukkit.command.Command
import org.bukkit.entity.Player
import ru.arc.helpcenter.HelpCenterModule
import ru.arc.helpcenter.HelpCenterPage

class MainMenuCommandTest : StringSpec({
    "menu opens the wardrobe directly, keeps the default root and rejects extra arguments" {
        val player = mockk<Player>()
        val command = mockk<Command>()
        fun execute(vararg args: String) = MainMenuCommand.onCommand(player, command, "menu", arrayOf(*args))
        mockkObject(HelpCenterModule) {
            every { HelpCenterModule.open(player, any()) } returns true
            execute() shouldBe true
            for (name in listOf("гардероб", "Косметика", "wardrobe")) execute(name) shouldBe true
            execute("unknown") shouldBe false
            execute("гардероб", "anotherPlayer") shouldBe false
            verify(exactly = 1) { HelpCenterModule.open(player, HelpCenterPage.ROOT) }
            verify(exactly = 3) { HelpCenterModule.open(player, HelpCenterPage.WARDROBE) }
        }
        MainMenuCommand.onTabComplete(player, command, "menu", arrayOf("")) shouldBe listOf("гардероб")
        MainMenuCommand.onTabComplete(player, command, "menu", arrayOf("косм")) shouldBe listOf("косметика")
        MainMenuCommand.onTabComplete(player, command, "menu", arrayOf("гардероб", "")) shouldBe emptyList()
    }

    "skin and skins open one self-service tab and never dispatch a supplied target" {
        val player = mockk<Player>()
        val command = mockk<Command>()
        mockkObject(HelpCenterModule) {
            every { HelpCenterModule.open(player, HelpCenterPage.SKINS) } returns true
            for (name in listOf("skin", "skins")) {
                SkinMenuCommand.onCommand(player, command, name, emptyArray()) shouldBe true
                SkinMenuCommand.onCommand(player, command, name, arrayOf("set", "anotherPlayer")) shouldBe true
                SkinMenuCommand.onTabComplete(player, command, name, arrayOf("")) shouldBe emptyList()
                HelpCenterPage.from(name) shouldBe HelpCenterPage.SKINS
            }
            verify(exactly = 4) { HelpCenterModule.open(player, HelpCenterPage.SKINS) }
        }
    }
})
