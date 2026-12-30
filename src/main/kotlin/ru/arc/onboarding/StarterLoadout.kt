package ru.arc.onboarding

import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory

/**
 * Plan against copies. The lower 27 slots are the only destination for keys and displaced
 * belongings. An occupied equipment slot stays equipped, including bound or enchanted armor.
 */
internal class StarterLoadout private constructor(
    private val slots: Array<ItemStack?>,
    private val armor: Array<ItemStack?>,
    private val needsBook: Boolean,
) {
    /**
     * ArcBuilder's systembook issuer writes exactly one item to firstEmpty() synchronously.
     * Reserve that slot and verify the actual native book. A clean refusal is retryable.
     * Unexpected writes or exceptions instead leave the ledger claim held for review.
     */
    fun apply(player: Player, issueBook: (Player) -> Unit): Boolean {
        val inv = player.inventory
        val before = inv.storageContents.map { it?.clone() }.toTypedArray()
        val worn = inv.armorContents.map { it?.clone() }.toTypedArray()
        inv.storageContents = slots
        inv.armorContents = armor
        if (needsBook) {
            check(inv.firstEmpty() == BOOK) { "Starter book slot unavailable" }
            issueBook(player)
            val book = inv.getItem(BOOK)?.takeUnless(ItemStack::isEmpty)
            if (book == null) {
                verify(inv)
                inv.storageContents = before
                inv.armorContents = worn
                check(equalSlots(inv.storageContents, before) && equalSlots(inv.armorContents, worn))
                return false
            }
            check(book.amount == 1 && isOnboardingBuildBook(book)) { "Unexpected starter book" }
            slots[BOOK] = book.clone()
        }
        verify(inv)
        return true
    }

    private fun verify(inv: PlayerInventory) {
        check(equalSlots(inv.storageContents, slots) && equalSlots(inv.armorContents, armor)) {
            "Starter inventory readback failed"
        }
    }

    private fun equalSlots(actual: Array<out ItemStack?>, expected: Array<out ItemStack?>) =
        actual.size == expected.size && actual.indices.all { i ->
            actual[i]?.takeUnless(ItemStack::isEmpty) == expected[i]?.takeUnless(ItemStack::isEmpty)
        }

    companion object {
        private const val BOOK = 6
        private val iron = listOf(Material.IRON_BOOTS, Material.IRON_LEGGINGS, Material.IRON_CHESTPLATE, Material.IRON_HELMET)

        /** A null block denotes an old pending gift whose basic supplies were already owned by CMI. */
        fun plan(inv: PlayerInventory, parcel: StarterParcel, claimBlock: ItemStack?): StarterLoadout? {
            val slots = inv.storageContents.map { it?.takeUnless(ItemStack::isEmpty)?.clone() }.toTypedArray()
            val armor = inv.armorContents.map { it?.takeUnless(ItemStack::isEmpty)?.clone() }.toTypedArray()
            check(slots.size == 36 && armor.size == iron.size)
            val bag = Bukkit.createInventory(null, 27)
            bag.contents = slots.copyOfRange(9, 36)
            fun store(item: ItemStack) = bag.addItem(item.clone()).isEmpty()
            fun place(slot: Int, item: ItemStack?): Boolean {
                slots[slot]?.let { if (!store(it)) return false }
                slots[slot] = item?.clone()
                return true
            }
            if (!parcel.keys.all(::store) || !store(parcel.ammo) || !parcel.anchors.drop(1).all(::store)) return null
            if (!place(0, ItemStack.of(Material.DIAMOND_SWORD)) ||
                !place(1, ItemStack.of(Material.DIAMOND_PICKAXE)) ||
                !place(2, ItemStack.of(Material.DIAMOND_AXE)) ||
                !place(7, parcel.anchors.first()) || !place(8, parcel.pistol)) return null
            if (claimBlock != null && (!place(3, ItemStack.of(Material.APPLE, 16)) ||
                !place(4, ItemStack.of(Material.WHITE_BED)) || !place(5, claimBlock) || !place(BOOK, null))) return null
            iron.forEachIndexed { index, material ->
                val item = ItemStack.of(material)
                if (armor[index] == null) armor[index] = item else if (!store(item)) return null
            }
            bag.contents.copyInto(slots, destinationOffset = 9)
            return StarterLoadout(slots, armor, claimBlock != null)
        }
    }
}
