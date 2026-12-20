package ru.arc.itemlore

import org.bukkit.event.HandlerList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import ru.arc.TestBase
import ru.arc.config.ConfigManager

class ItemLoreModuleTest : TestBase() {
    @Test
    fun `only a configured editor with Citizens registers NPC and quit events across reloads`() {
        fun registered() = HandlerList.getRegisteredListeners(plugin).count { it.listener === ItemLoreModule }
        val config = ConfigManager.ofModule(dataPath, "item-lore.yml")
        assertEquals(0, registered())
        config.setInt("npc-id", 449)
        ItemLoreModule.reload()
        assertEquals(0, registered())
        val citizens = MockBukkit.createMockPlugin("Citizens")
        ItemLoreModule.reload()
        assertEquals(2, registered())
        ItemLoreModule.reload()
        assertEquals(2, registered())
        config.setInt("npc-id", -1)
        ItemLoreModule.reload()
        assertEquals(0, registered())
        config.setInt("npc-id", 449)
        server.pluginManager.disablePlugin(citizens)
        ItemLoreModule.reload()
        assertEquals(0, registered())
    }
}
