package ru.arc.garden

import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import dev.lone.itemsadder.api.Events.CustomBlockPlaceEvent
import dev.lone.itemsadder.api.Events.CustomBlockBreakEvent
import dev.lone.itemsadder.api.Events.FurnitureBreakEvent
import dev.lone.itemsadder.api.Events.FurnitureInteractEvent
import dev.lone.itemsadder.api.Events.FurniturePlaceEvent
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.bukkit.event.HandlerList
import ru.arc.paper.testing.MockBukkitTestRuntime

internal fun MockBukkitTestRuntime.loadGarden(): ArcGardenPlugin {
    createSimplePlugin("ArcCore")
    val items = createSimplePlugin("ItemsAdder")
    items.dataFolder.mkdirs()
    items.dataFolder.resolve("config.yml").writeText("entities:\n  max-furniture-vehicles-per-chunk: 37\n")
    // The compile-only ItemsAdder event stub throws from getHandlerList() without the real plugin.
    val events = arrayOf(ItemsAdderLoadDataEvent::class,
        CustomBlockPlaceEvent::class,
        CustomBlockBreakEvent::class,
        FurnitureBreakEvent::class,
        FurnitureInteractEvent::class,
        FurniturePlaceEvent::class)
    mockkStatic(*events)
    return try {
        every { ItemsAdderLoadDataEvent.getHandlerList() } returns HandlerList()
        every { CustomBlockPlaceEvent.getHandlerList() } returns HandlerList()
        every { CustomBlockBreakEvent.getHandlerList() } returns HandlerList()
        every { FurnitureBreakEvent.getHandlerList() } returns HandlerList()
        every { FurnitureInteractEvent.getHandlerList() } returns HandlerList()
        every { FurniturePlaceEvent.getHandlerList() } returns HandlerList()
        loadPlugin(ArcGardenPlugin::class.java)
    } finally {
        unmockkStatic(*events)
    }
}
