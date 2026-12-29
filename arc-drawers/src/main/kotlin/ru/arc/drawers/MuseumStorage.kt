package ru.arc.drawers

import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import java.util.Base64

/** One bounded, versioned drawer header and four item samples. Decode only on the Paper thread. */
internal object MuseumStorage {
    private val examples = listOf(Material.DIAMOND, Material.EMERALD, Material.GOLD_INGOT, Material.IRON_INGOT)
    private const val MAX_SAMPLE_BYTES = 4096
    private const val MAX_LENGTH = 22_000
    private val encoder = Base64.getEncoder()
    private val decoder = Base64.getDecoder()

    fun read(raw: String?): Drawer {
        if (raw == null) return Drawer(DrawerLayout.FOUR)
        require(raw.length in 1..MAX_LENGTH)
        val fields = raw.split(':', limit = 6)
        require(fields.size == 5)
        return DrawerHeader.decode(decoder.decode(fields[0])) { i ->
            fields[i + 1].takeIf(String::isNotEmpty)?.let { sample ->
                val bytes = decoder.decode(sample)
                require(bytes.size in 1..MAX_SAMPLE_BYTES)
                val item = ItemStack.deserializeBytes(bytes)
                require(!item.isEmpty && item.amount == 1)
                DrawerSample(item)
            }
        }.also(::validate)
    }

    /** Keep an explicit empty record on final withdrawal so the next snapshot replaces old stock. */
    fun encode(next: Drawer): String? {
        validate(next)
        return buildString {
            append(encoder.encodeToString(DrawerHeader.encode(next)))
            for (slot in next.slots) {
                append(':')
                val item = slot.sample?.item ?: continue
                val bytes = item.serializeAsBytes()
                if (bytes.size !in 1..MAX_SAMPLE_BYTES || !item.isSimilar(ItemStack.deserializeBytes(bytes))) return null
                append(encoder.encodeToString(bytes))
            }
        }.also { check(it.length <= MAX_LENGTH) }
    }

    private fun validate(drawer: Drawer) {
        require(drawer.layout == DrawerLayout.FOUR && drawer.capacity == Capacity.BASE)
        require(!drawer.locked && !drawer.voidOverflow && drawer.showCounts)
        require(drawer.slots.size == drawer.layout.slotCount && drawer.slots.all { slot ->
            if (slot.sample == null) slot.count == 0 else slot.count in 1..drawer.limit(slot.sample.item)
        })
    }

    /** Display-only illustrations have count zero. They never participate in a transfer. */
    fun facade(drawer: Drawer): Drawer = drawer.copy(slots = drawer.slots.mapIndexed { i, slot ->
        if (slot.sample != null) slot else DrawerSlot(DrawerSample(ItemStack.of(examples[i])), 0)
    })
}
