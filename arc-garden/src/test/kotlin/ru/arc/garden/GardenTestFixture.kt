package ru.arc.garden

import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.bukkit.event.HandlerList
import ru.arc.paper.testing.MockBukkitTestRuntime

internal fun MockBukkitTestRuntime.loadGarden(): ArcGardenPlugin {
    createSimplePlugin("ArcCore")
    createSimplePlugin("CustomCrops")
    val items = createSimplePlugin("ItemsAdder")
    items.dataFolder.mkdirs()
    items.dataFolder.resolve("config.yml").writeText("entities:\n  max-furniture-vehicles-per-chunk: 37\n")
    // The compile-only ItemsAdder event stub throws from getHandlerList() without the real plugin.
    mockkStatic(ItemsAdderLoadDataEvent::class)
    return try {
        every { ItemsAdderLoadDataEvent.getHandlerList() } returns HandlerList()
        loadPlugin(ArcGardenPlugin::class.java)
    } finally {
        unmockkStatic(ItemsAdderLoadDataEvent::class)
    }
}
