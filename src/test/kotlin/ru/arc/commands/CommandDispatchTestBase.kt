package ru.arc.commands

import org.bukkit.event.HandlerList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import ru.arc.TestBase
import ru.arc.chat.ChatGlyphDefinition
import ru.arc.chat.ChatGlyphPolicy
import ru.arc.chat.ChatModeConfig
import ru.arc.chat.ItemsAdderChatGuard
import ru.arc.hooks.HookRegistry

/** Exercise Bukkit dispatch with a ready glyph catalog. TestBase has no ItemsAdder or Redis. */
abstract class CommandDispatchTestBase : TestBase() {
    private var fixtureGlyphGuard: ItemsAdderChatGuard? = null

    @BeforeEach
    override fun setUpBase() {
        super.setUpBase()
        HandlerList.unregisterAll(requireNotNull(HookRegistry.chatGlyphGuard))
        val policy = ChatGlyphPolicy(listOf(ChatGlyphDefinition("test:public", "\uE123", null, false)))
        fixtureGlyphGuard = ItemsAdderChatGuard({ policy }, ChatModeConfig.load(dataPath), runSync = { it() })
            .also { server.pluginManager.registerEvents(it, plugin) }
    }

    @AfterEach
    fun closeGlyphCatalog() {
        fixtureGlyphGuard?.close()
        fixtureGlyphGuard?.let(HandlerList::unregisterAll)
        fixtureGlyphGuard = null
    }
}
