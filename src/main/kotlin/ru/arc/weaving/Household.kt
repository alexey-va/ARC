package ru.arc.weaving

import io.papermc.paper.datacomponent.DataComponentTypes
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.Sound
import org.bukkit.enchantments.Enchantment
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.inventory.meta.BookMeta
import ru.arc.listeners.CreativeRewardItemGuard
import kotlin.math.PI
import kotlin.math.floor

internal fun householdExhibit(n: Int): Exhibit = when (n) {
    9 -> TurnWardrobe()
    10 -> ShulkerRack()
    11 -> SecretShelves()
    12 -> GuestShelf()
    13 -> PostOwl()
    else -> error("Unknown household exhibit $n")
}

internal fun ExhibitContext.householdDrawer(a: ExhibitClick, public: Boolean = false): Inventory? {
    val player = a.player
    val owner = player.uniqueId == this.owner
    if (!owner && !public || owner && !allows(player, base)) {
        tell(player, "Это личный ящик")
        return null
    }
    val storage = barrel.inventory
    if (storage.viewers.isNotEmpty()) {
        tell(player, "Сейчас ящик открыт")
        return null
    }
    if (a.slot != player.inventory.heldItemSlot || player.inventory.itemInMainHand != a.hand) return null
    return storage
}

internal fun Inventory.householdStack(index: Int) = getItem(index)?.takeUnless(ItemStack::isEmpty)

/** A single main-thread handoff. The receiver must have an entirely empty, explicit slot. */
internal fun moveHouseholdStack(
    from: Inventory, slot: Int, to: Inventory, target: Int, amount: Int, creative: Boolean,
): Boolean {
    if (slot !in 0 until from.size || target !in 0 until to.size) return false
    val source = from.householdStack(slot) ?: return false
    if (source.amount !in 1..source.maxStackSize || amount !in 1..minOf(source.amount, to.maxStackSize) ||
        to.householdStack(target) != null || creative && CreativeRewardItemGuard.isProtected(source)
    ) return false
    val moved = source.asQuantity(amount)
    val rest = if (amount == source.amount) null else source.asQuantity(source.amount - amount)
    from.setItem(slot, rest)
    try {
        to.setItem(target, moved)
    } catch (failure: RuntimeException) {
        if (to.householdStack(target) != null) to.clear(target)
        from.setItem(slot, source)
        throw failure
    }
    return true
}

internal fun ExhibitClick.moveHousehold(storage: Inventory, index: Int, amount: Int = 1): Boolean {
    val creative = player.gameMode == GameMode.CREATIVE
    return if (empty) moveHouseholdStack(storage, index, player.inventory, slot, amount, creative)
    else moveHouseholdStack(player.inventory, slot, storage, index, amount, creative)
}

// Match Bukkit's armorContents order. Other equipment, e.g. a wearable backpack, stays on the player.
private val wornSlots = listOf(EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD)

private fun Material.armorIndex() = when {
    name.endsWith("_BOOTS") -> 0
    name.endsWith("_LEGGINGS") -> 1
    name.endsWith("_CHESTPLATE") || this == Material.ELYTRA -> 2
    name.endsWith("_HELMET") -> 3
    else -> -1
}

/** A barrel row is one outfit. The four pieces may be placed in any order among other supplies. */
internal fun swapHouseholdOutfit(storage: Inventory, row: Int, player: PlayerInventory, creative: Boolean): String? {
    require(row in 0..2)
    val old = player.armorContents
    val incoming = arrayOfNulls<ItemStack>(4)
    val source = IntArray(4) { -1 }
    val empty = ArrayDeque<Int>()
    for (index in row * 9 until (row + 1) * 9) {
        val piece = storage.householdStack(index)
        if (piece == null) {
            empty.add(index)
            continue
        }
        val pos = piece.type.armorIndex()
        if (pos < 0) continue
        if (source[pos] >= 0) return "В ряду есть две вещи для одного слота"
        if (piece.amount != 1) return "Раздели стопку брони"
        val fit = piece.getData(DataComponentTypes.EQUIPPABLE)
        if (fit == null || fit.slot() != wornSlots[pos] || !fit.swappable() || fit.allowedEntities() != null) {
            return "Эту вещь нельзя надеть через гардероб"
        }
        if (piece.containsEnchantment(Enchantment.BINDING_CURSE)) return "Надень проклятую вещь вручную"
        source[pos] = index
        incoming[pos] = piece.clone()
    }
    for (pos in old.indices) {
        val piece = old[pos]?.takeUnless(ItemStack::isEmpty) ?: continue
        if (piece.type.armorIndex() != pos || piece.amount != 1) return "Сними особую экипировку вручную"
        if (piece.containsEnchantment(Enchantment.BINDING_CURSE)) return "Проклятие несъёмности мешает смене"
        if (source[pos] < 0) source[pos] = empty.removeFirstOrNull() ?: return "В этом ряду мало места для твоей брони"
    }
    if (source.all { it < 0 }) return "Положи броню в ряд ${row + 1} через Shift + ПКМ"
    if (creative && (incoming + old.toList()).any { it != null && CreativeRewardItemGuard.isProtected(it) }) {
        return "Эту экипировку нельзя менять в творческом режиме"
    }
    // Reads, validation and both writes are synchronous. Nothing is dropped into the world.
    try {
        for (pos in source.indices) {
            if (source[pos] >= 0) storage.setItem(source[pos], old[pos]?.takeUnless(ItemStack::isEmpty)?.clone())
        }
        player.armorContents = incoming
    } catch (failure: RuntimeException) {
        player.armorContents = old
        for (pos in source.indices) if (source[pos] >= 0) storage.setItem(source[pos], incoming[pos])
        throw failure
    }
    return null
}

private class TurnWardrobe : Exhibit() {
    override val hint = "Ряд — комплект · ЛКМ поворот · ПКМ смена брони"
    private val suits = List(3) { arrayOfNulls<Material>(4) }
    private var row = 0
    private var turnedAt: Long? = null
    private var progress = 1.0

    override fun load(c: ExhibitContext) {
        row = c.read("outfit")?.toIntOrNull()?.takeIf { it in 0..2 } ?: 0
        inventory(c)
    }

    override fun inventory(c: ExhibitContext) {
        suits.forEach { it.fill(null) }
        c.barrel.inventory.contents.forEachIndexed { index, piece ->
            val mat = piece?.type ?: return@forEachIndexed
            val pos = mat.armorIndex()
            if (pos >= 0) suits[index / 9][pos] = mat
        }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val storage = c.householdDrawer(a) ?: return
        if (turnedAt != null) return c.tell(a.player, "Подожди, пока стойка остановится")
        if (a.left) {
            row = (row + 1) % 3
            c.write("outfit", row.toString())
            turnedAt = c.now
            progress = 0.0
            c.sound(Sound.BLOCK_WOODEN_DOOR_OPEN, 1.32f)
            c.tell(a.player, "Ряд ${row + 1} · ПКМ, чтобы сменить броню")
            return
        }
        if (!a.empty) return c.tell(a.player, "Shift + ПКМ · Клади каждый комплект в свой ряд")
        val problem = swapHouseholdOutfit(storage, row, a.player.inventory, a.player.gameMode == GameMode.CREATIVE)
        if (problem != null) return c.tell(a.player, problem)
        inventory(c)
        c.sound(Sound.ITEM_ARMOR_EQUIP_IRON)
        c.tell(a.player, "Ряд ${row + 1} · Экипировка заменена")
    }

    override fun tick(c: ExhibitContext): Boolean {
        val start = turnedAt ?: return false
        val t = ((c.now - start) / 16.0).coerceIn(0.0, 1.0)
        progress = t * t * (3 - 2 * t)
        if (t >= 1.0) turnedAt = null
        return true
    }

    override fun draw(f: ExhibitFrame) = f.turnWardrobe(suits, row, 2 * PI / 3 * (row - 1 + progress))
}

internal data class RackBox(val color: Material, val filled: Int)

internal fun rackPosition(x: Double, y: Double): Int? {
    if (x !in -2.175..2.175 || y !in 1.06..3.76) return null
    val col = floor((x + 2.175) / 1.45).toInt().coerceIn(0, 2)
    val row = floor((3.76 - y) / .9).toInt().coerceIn(0, 2)
    return 3 * row + col
}

private fun Material.shulker() = this == Material.SHULKER_BOX || name.endsWith("_SHULKER_BOX")

private fun ItemStack.rackBox(): RackBox {
    val color = if (type == Material.SHULKER_BOX) Material.PURPUR_BLOCK
        else Material.valueOf(type.name.removeSuffix("_SHULKER_BOX") + "_CONCRETE")
    val count = getData(DataComponentTypes.CONTAINER)?.contents()?.count { !it.isEmpty } ?: 0
    return RackBox(color, count.coerceIn(0, 27))
}

private class ShulkerRack : Exhibit() {
    override val hint = "ПКМ по ручке · ЛКМ по бирке · ЛКМ внизу сменить ряд"
    override val faceZ = .412
    private var page = 0
    private var boxes = List<RackBox?>(9) { null }
    private var pulled = -1
    private var until = 0L

    override fun load(c: ExhibitContext) = inventory(c)

    override fun inventory(c: ExhibitContext) {
        val storage = c.barrel.inventory
        boxes = List(9) { i -> storage.householdStack(page * 9 + i)?.takeIf { it.type.shulker() }?.rackBox() }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val storage = c.householdDrawer(a) ?: return
        val cell = rackPosition(a.x, a.y)
        if (cell == null) {
            if (!a.left) return c.tell(a.player, "Нажми ЛКМ внизу, чтобы сменить ряд")
            page = (page + 1) % 3
            pulled = -1
            inventory(c)
            c.sound(Sound.ITEM_BOOK_PAGE_TURN)
            return c.tell(a.player, "Ряд ${page + 1} из 3 · ПКМ по ручке")
        }
        val slot = page * 9 + cell
        val saved = storage.householdStack(slot)
        if (saved != null && !saved.type.shulker()) return c.tell(a.player, "Сначала освободи место ${slot + 1} в ящике")
        if (a.left) {
            if (saved == null) return c.tell(a.player, "Место ${slot + 1} · ПКМ с шалкером")
            val title = saved.itemMeta?.displayName()?.let { PlainTextComponentSerializer.plainText().serialize(it) }
                ?.filter { it.isLetterOrDigit() || it in " ._-!" }?.take(15)?.trim()
                ?.takeIf(String::isNotEmpty) ?: "Шалкер №${slot + 1}"
            return c.tell(a.player, "$title · Занято ${saved.rackBox().filled}/27 · ПКМ забрать")
        }
        if (a.empty && saved == null) return c.tell(a.player, "Возьми шалкер и нажми ПКМ по месту")
        if (!a.empty && saved != null) return c.tell(a.player, "Чтобы забрать шалкер, освободи руку")
        if (!a.empty && !a.hand.type.shulker()) return c.tell(a.player, "На стеллаж можно ставить шалкеры")
        if (!a.moveHousehold(storage, slot)) return c.tell(a.player, "Не удалось переместить шалкер")
        pulled = cell
        until = c.now + 7
        inventory(c)
        c.sound(if (a.empty) Sound.BLOCK_SHULKER_BOX_OPEN else Sound.BLOCK_SHULKER_BOX_CLOSE)
        c.tell(a.player, if (a.empty) "Шалкер в руке" else "Место ${slot + 1} · ЛКМ проверить бирку")
    }

    override fun tick(c: ExhibitContext): Boolean {
        if (pulled < 0 || c.now < until) return false
        pulled = -1
        return true
    }

    override fun draw(f: ExhibitFrame) = f.shulkerRack(boxes, page, pulled)
}

internal fun plainSnack(item: ItemStack) =
    !item.isEmpty && item.type.isEdible && item.isSimilar(ItemStack(item.type))

/** Only an owner placing plain food on a particular tray grants access to that exact portion. */
internal fun sharedSnack(item: ItemStack?, permit: String?): Boolean =
    item != null && plainSnack(item) &&
        item.amount in 1..item.maxStackSize && permit == "${item.type.name}.${item.amount}"

private class GuestShelf : Exhibit() {
    override val publicUse = true
    override val hint = "ПКМ по блюду · Хозяин кладёт, гость берёт"
    override val faceZ = .308
    private val plates = arrayOfNulls<ItemStack>(3)

    override fun load(c: ExhibitContext) = inventory(c)

    override fun inventory(c: ExhibitContext) {
        val storage = c.barrel.inventory
        for (tray in plates.indices) {
            val item = storage.householdStack(24 + tray)
            val permit = c.read("tray$tray")
            val valid = sharedSnack(item, permit)
            if (permit != null && !valid) c.write("tray$tray", null)
            plates[tray] = if (valid) item?.asQuantity(1) else null
        }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val owner = c.owner == a.player.uniqueId
        if (a.y < 1.0) return c.tell(a.player, if (owner) "Shift + ПКМ · Личный ящик" else "Угощение на полке выше")
        if (a.left) return c.tell(a.player, if (owner) hint else "ПКМ пустой рукой · Взять угощение")
        if (!owner && !a.empty) return c.tell(a.player, "Бери угощение пустой рукой")
        val storage = c.householdDrawer(a, public = true) ?: return
        val tray = when {
            a.x < -.41 -> 0
            a.x > .41 -> 2
            else -> 1
        }
        val slot = 24 + tray
        val saved = storage.householdStack(slot)
        val key = "tray$tray"
        if (a.empty) {
            if (plates[tray] == null || !sharedSnack(saved, c.read(key))) {
                return c.tell(a.player, if (owner) "Поставь обычную еду на блюдо через ПКМ" else "Это блюдо пусто")
            }
        } else {
            if (!plainSnack(a.hand)) return c.tell(a.player, "Нужна обычная еда без меток")
            if (saved != null) return c.tell(a.player, "Освободи место ${slot + 1} через Shift + ПКМ")
        }
        val amount = if (a.empty) 1 else a.hand.amount
        if (!a.moveHousehold(storage, slot, amount)) return c.tell(a.player, "Не удалось передать угощение")
        c.write(key, storage.householdStack(slot)?.let { "${it.type.name}.${it.amount}" })
        inventory(c)
        c.sound(if (a.empty) Sound.ITEM_BUNDLE_REMOVE_ONE else Sound.ITEM_BUNDLE_INSERT)
        c.tell(a.player, if (a.empty) "Приятного аппетита!" else "На блюде $amount шт. · Гости берут по одной")
    }

    override fun draw(f: ExhibitFrame) {
        f.guestShelf()
        plates.forEachIndexed { index, item ->
            if (item != null) f.item("food$index", item, (index - 1) * .82, 1.54, .268, .39, roll = -.14)
        }
    }
}

private class PostOwl : Exhibit() {
    override val publicUse = true
    override val hint = "ПКМ с подписанной книгой · Забирает хозяин"
    private var waiting = false
    private var wings = 0.0

    override fun load(c: ExhibitContext) {
        inventory(c)
        wings = if (waiting) 1.0 else 0.0
    }

    override fun inventory(c: ExhibitContext) {
        waiting = c.barrel.inventory.contents.any { it?.type == Material.WRITTEN_BOOK && !it.isEmpty }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val owner = c.owner == a.player.uniqueId
        if (a.left || !owner && a.empty) return c.tell(a.player, if (owner) "ПКМ пустой рукой · Забрать письмо" else hint)
        val storage = c.householdDrawer(a, public = true) ?: return
        val slot: Int
        if (a.empty) {
            slot = storage.first(Material.WRITTEN_BOOK)
            if (slot < 0) return c.tell(a.player, "Писем пока нет")
        } else {
            val meta = a.hand.itemMeta as? BookMeta
            if (a.hand.type != Material.WRITTEN_BOOK || meta == null || !meta.hasPages() || !meta.hasTitle() ||
                meta.author != a.player.name
            ) return c.tell(a.player, "Подпиши книгу от своего имени")
            slot = storage.firstEmpty()
            if (slot < 0) return c.tell(a.player, "Почтовый ящик полон · Письмо осталось у тебя")
        }
        if (!a.moveHousehold(storage, slot)) return c.tell(a.player, "Не удалось передать письмо")
        inventory(c)
        c.sound(if (a.empty) Sound.ITEM_BOOK_PAGE_TURN else Sound.BLOCK_BELL_USE, 1.54f, .34f)
        c.tell(a.player, when {
            !a.empty -> "Сова приняла письмо"
            waiting -> "Есть ещё письма · ПКМ пустой рукой"
            else -> "Вся почта у тебя"
        })
    }

    override fun tick(c: ExhibitContext): Boolean {
        val last = wings
        wings = (wings + if (waiting) .25 else -.25).coerceIn(0.0, 1.0)
        return wings != last
    }

    override fun draw(f: ExhibitFrame) = f.postOwl(wings)
}
