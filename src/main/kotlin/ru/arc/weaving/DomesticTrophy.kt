package ru.arc.weaving

import de.tr7zw.changeme.nbtapi.NBT
import de.tr7zw.changeme.nbtapi.NBTType
import de.tr7zw.changeme.nbtapi.iface.ReadableNBT
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Material.*
import org.bukkit.NamespacedKey
import org.bukkit.Sound
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

// Serialized custom_data key on catches issued before ArcFishing.
internal const val LEGACY_CATCH_TAG = "CustomFishing"

private enum class Species(
    val id: String, val model: Int, val title: String, val cm: IntRange, val itemModel: NamespacedKey? = null,
) {
    TUNA("tuna_fish", 50001, "Тунец", 40..180),
    PIKE("pike_fish", 50004, "Щука", 25..140),
    GOLD("gold_fish", 50007, "Золотая рыбка", 3..25),
    PERCH("perch_fish", 50010, "Окунь", 10..50),
    MULLET("mullet_fish", 50013, "Кефаль", 20..70),
    SARDINE("sardine_fish", 50016, "Сардина", 8..25),
    CARP("carp_fish", 50019, "Карп", 20..100),
    CATFISH("cat_fish", 50022, "Сом", 30..250),
    OCTOPUS("octopus", 50025, "Осьминог", 10..150),
    SUNFISH("sunfish", 50028, "Рыба-луна", 40..240),
    SNAPPER("red_snapper_fish", 50031, "Красный луциан", 15..95),
    SALMON("salmon_void_fish", 50034, "Лосось Пустоты", 25..110),
    WOODSKIP("woodskip_fish", 50037, "Древолаз", 10..45),
    STURGEON("sturgeon_fish", 50040, "Осётр", 50..220),
    BLUE("blue_jellyfish", 50043, "Синяя медуза", 2..35),
    PINK("pink_jellyfish", 50046, "Розовая медуза", 3..45),
    SKOREN("skoren", 50170, "Скорен", 12..75, NamespacedKey("arc", "fishing/skoren")),
}

internal fun isPublicFishModel(model: Float, itemModel: NamespacedKey?) =
    Species.entries.any { it.model.toFloat() == model && (it.itemModel == null || it.itemModel == itemModel) }

internal data class DomesticCatch(
    val title: String, val model: Int, val millimetres: Int, val itemModel: NamespacedKey? = null,
) {
    val length get() = domesticLength(millimetres)
    // An explicitly approximate game scale, never written back into the real catch.
    val weight: String get() {
        val cm = millimetres / 10.0
        val grams = (cm * cm * cm / 100).roundToInt().coerceAtLeast(1)
        return if (grams < 1000) "≈ $grams г" else "≈ " + decimal(grams / 1000.0) + " кг"
    }
}

private fun decimal(value: Double) = String.format(Locale.ROOT, "%.1f", value).replace('.', ',').removeSuffix(",0")
private fun domesticLength(mm: Int) = decimal(mm / 10.0) + " см"

internal fun domesticCatch(id: String, model: Float, cm: Float): DomesticCatch? {
    val kind = Species.entries.find { it != Species.SKOREN && it.id == id && it.model.toFloat() == model } ?: return null
    if (!cm.isFinite() || cm < kind.cm.first || cm > kind.cm.last) return null
    return DomesticCatch(kind.title, kind.model, (cm * 10).roundToInt())
}

private val fishVersion = NamespacedKey("arcfishing", "version")
private val fishSpecies = NamespacedKey("arcfishing", "species")
private val fishLength = NamespacedKey("arcfishing", "length_mm")

/** Display only. Never infer a length from lore or a renamed item. */
private fun catchIn(stack: ItemStack?): DomesticCatch? {
    if (stack == null || stack.type != COD || stack.isEmpty) return null
    val meta = stack.itemMeta
    if (meta.hasCustomName() || !meta.hasItemName()) return null
    val number = meta.customModelDataComponent.floats.singleOrNull() ?: return null
    val kind = Species.entries.find { it.model.toFloat() == number } ?: return null
    if (PlainTextComponentSerializer.plainText().serialize(meta.itemName()) != kind.title) return null
    val data = meta.persistentDataContainer
    if (data.has(fishVersion) || data.has(fishSpecies) || data.has(fishLength)) {
        if (!data.has(fishVersion, PersistentDataType.INTEGER) || !data.has(fishSpecies, PersistentDataType.STRING) ||
            !data.has(fishLength, PersistentDataType.INTEGER)) return null
        if (data.get(fishVersion, PersistentDataType.INTEGER) != 1 ||
            data.get(fishSpecies, PersistentDataType.STRING) != kind.id || meta.itemModel != kind.itemModel) return null
        val mm = data.get(fishLength, PersistentDataType.INTEGER) ?: return null
        if (mm !in kind.cm.first * 10..kind.cm.last * 10) return null
        return DomesticCatch(kind.title, kind.model, mm, kind.itemModel)
    }

    return runCatching {
        NBT.get<DomesticCatch?>(stack) { legacyDomesticCatch(it, number) }
    }.getOrNull()
}

internal fun legacyDomesticCatch(root: ReadableNBT, model: Float): DomesticCatch? {
    val data = root.getCompound(LEGACY_CATCH_TAG) ?: return null
    if (data.getType("id") != NBTType.NBTTagString) return null
    val size = when (data.getType("size")) {
        NBTType.NBTTagFloat -> data.getFloat("size")
        NBTType.NBTTagDouble -> data.getDouble("size").toFloat()
        NBTType.NBTTagInt -> data.getInteger("size").toFloat()
        NBTType.NBTTagLong -> data.getLong("size").toFloat()
        NBTType.NBTTagShort -> data.getShort("size").toFloat()
        NBTType.NBTTagByte -> data.getByte("size").toFloat()
        else -> return null
    }
    return domesticCatch(data.getString("id"), model, size)
}

internal data class DomesticRecords(val best: Int = 0, val previous: Int = 0) {
    fun withLength(mm: Int) = if (mm in 20..2500 && mm > best) DomesticRecords(mm, best) else this
    fun mark(mm: Int?) = if (best == mm) previous else best

    companion object {
        fun read(value: String?): DomesticRecords {
            val fields = value?.split('/', limit = 3) ?: return DomesticRecords()
            val best = fields.getOrNull(0)?.toIntOrNull() ?: return DomesticRecords()
            val previous = fields.getOrNull(1)?.toIntOrNull() ?: return DomesticRecords()
            if (fields.size != 2 || best !in 20..2500 || previous != 0 && previous !in 20 until best) return DomesticRecords()
            return DomesticRecords(best, previous)
        }
    }
}

internal class DomesticTrophy : Exhibit() {
    override val publicUse = true
    override val hint = "Shift + ПКМ · Положи улов в ящик. ЛКМ · Сменить рыбу"
    private var selected = 0
    private var catch: DomesticCatch? = null
    private var model: ItemStack? = null
    private var exhibitedBy: String? = null
    private var records = DomesticRecords()
    private var started: Long? = null
    private var tilt = 0.0

    override fun load(c: ExhibitContext) {
        records = DomesticRecords.read(c.read("fish_record"))
        exhibitedBy = c.read("fish_name")?.takeIf(::safeName)
        selected = c.read("fish_slot")?.toIntOrNull()?.takeIf { it in 0..26 } ?: 0
        refresh(c, next = false, save = false)
    }

    override fun inventory(c: ExhibitContext) {
        refresh(c, next = false, save = true)
    }

    private fun safeName(name: String) = name.length in 1..16 && name.all { it.isLetterOrDigit() || it in "_-." }

    private fun refresh(c: ExhibitContext, next: Boolean, save: Boolean) {
        val inv = c.barrel.inventory
        val first = selected + if (next) 1 else 0
        val found = (0 until 27).firstNotNullOfOrNull { offset ->
            val slot = (first + offset) % 27
            catchIn(inv.getItem(slot))?.let { slot to it }
        }
        val fish = found?.second
        if (fish != catch) {
            // Keep only the public sprite. No PDC, player lore or other carried data reaches the display.
            model = fish?.let { result ->
                ItemStack(COD).apply {
                    editMeta { meta ->
                        val data = meta.customModelDataComponent
                        data.floats = listOf(result.model.toFloat())
                        meta.setCustomModelDataComponent(data)
                        meta.itemModel = result.itemModel
                    }
                }
            }
            if (save && fish != null) started = c.now
            tilt = 0.0
        }
        catch = fish
        if (found == null) return
        val changedSlot = selected != found.first
        selected = found.first
        if (!save) return
        val owner = Bukkit.getPlayer(c.owner)?.name?.takeIf(::safeName)
        if (owner != null && owner != exhibitedBy) {
            exhibitedBy = owner
            c.write("fish_name", owner)
        }
        if (changedSlot) c.write("fish_slot", selected.toString())
        val updated = records.withLength(found.second.millimetres)
        if (updated != records) {
            records = updated
            c.write("fish_record", "${updated.best}/${updated.previous}")
        }
    }

    override fun click(c: ExhibitContext, a: ExhibitClick) {
        val owner = a.player.uniqueId == c.owner
        if (owner && c.allows(a.player, c.base)) refresh(c, a.left, save = true)
        val fish = catch ?: return c.tell(a.player, if (owner) "Shift + ПКМ · Положи в ящик улов с длиной в см" else "Витрина пока пуста")
        c.tell(a.player, "${fish.title} · ${fish.length} · Игровой вес ${fish.weight}")
        if (owner && a.left) c.sound(Sound.BLOCK_NOTE_BLOCK_CHIME, 1.3f, .35f)
    }

    override fun tick(c: ExhibitContext): Boolean {
        val start = started ?: return false
        val t = ((c.now - start) / 20.0).coerceIn(0.0, 1.0)
        tilt = sin(t * PI * 2) * (1 - t) * .28
        if (t >= 1) started = null
        return true
    }

    override fun draw(f: ExhibitFrame) = with(f) {
        // A carved wave at each end supports the stepped oval and the brass ruler.
        box("base", DARK_OAK_PLANKS, 0, 1.052, 0, 2.67, .132, 1.04)
        box("base-rail", CUT_COPPER, 0, 1.149, 0, 2.544, .063, .95)
        box("velvet", DARK_PRISMARINE, 0, 1.201, 0, 2.38, .052, .82)
        box("fish-back", STRIPPED_DARK_OAK_WOOD, 0, 2.12, -.256, 2.11, 1.34, .174)
        box("back-wide", DARK_OAK_PLANKS, 0, 2.112, -.266, 2.54, .93, .185)
        box("crest", STRIPPED_SPRUCE_WOOD, 0, 2.148, -.25, 1.61, 1.598, .17)
        box("field", WARPED_PLANKS, 0, 2.145, -.134, 1.935, 1.127, .092)
        box("bay", DARK_PRISMARINE, 0, 2.15, -.123, 2.328, .814, .096)
        box("crown", DARK_PRISMARINE, 0, 2.175, -.135, 1.498, 1.305, .092)
        box("streak", DARK_PRISMARINE, 0, 2.141, -.083, 1.859, 1.067, .055)
        box("keystone", GOLD_BLOCK, 0, 2.836, -.10, .171, .171, .115, roll = PI / 4)
        for (s in listOf(-1, 1)) {
            box("pedestal-$s", DARK_OAK_PLANKS, s * .987, .1145, .008, .444, .229, .815)
            box("ankle-$s", CUT_COPPER, s * .987, .266, .008, .33, .079, .672)
            beam("leg-$s", STRIPPED_SPRUCE_WOOD, s * .987, .292, 0, s * .78, 1.001, 0, .254)
            beam("brace-$s", DARK_OAK_PLANKS, s * .89, .619, 0, s * 1.2, .991, 0, .179)
            beam("wave-$s", PRISMARINE_BRICKS, s * .82, 1.194, .113, s * 1.296, 1.738, .113, .155)
            beam("foam-$s", SEA_LANTERN, s * 1.295, 1.73, .119, s * 1.215, 1.912, .119, .108)
            box("pearl-$s", SMOOTH_QUARTZ, s * 1.104, 1.873, .115, .121, .121, .156, roll = PI / 4)
            box("pin-$s", GOLD_BLOCK, s * 1.178, 2.465, -.101, .089, .089, .171, roll = PI / 4)
            for (i in 0..2) box("carving-$s-$i", CUT_COPPER, s * (.809 + i * .17), 2.761 - i * .103,
                -.098, .175, .071, .099, roll = s * -.54)
        }

        val sprite = model
        if (sprite != null) {
            item("trophy", sprite, 0, 2.173, .128, 1.245, roll = tilt, lit = true, ticks = 4)
        } else {
            // A permanent carved fish motif is visible on the empty mount.
            box("fish-body", OXIDIZED_COPPER, .077, 2.192, .043, 1.16, .40, .149)
            box("fish-belly", SMOOTH_SANDSTONE, .094, 2.003, .064, .92, .125, .143)
            box("fish-spine", PRISMARINE_BRICKS, .123, 2.404, .034, .826, .125, .16)
            box("fish-fin", WAXED_EXPOSED_COPPER, -.05, 2.505, .011, .303, .157, .087, roll = -.39)
            box("fish-nose", OXIDIZED_COPPER, .692, 2.157, .034, .185, .253, .147)
            box("fish-eye", GOLD_BLOCK, .498, 2.247, .134, .117, .117, .061)
            box("pupil", POLISHED_BLACKSTONE, .515, 2.246, .176, .052, .052, .035)
            for (s in listOf(-1, 1)) {
                box("tail-$s", EXPOSED_COPPER, -.663, 2.187 + .132 * s, .065 + .006 * s, .479, .179, .143, roll = s * -.685)
            }
            for (i in 0..2) box("scale-$i", WEATHERED_COPPER, -.336 + i * .214, 2.167, .142, .116, .121, .057, roll = PI / 4)
        }
        box("ruler", STRIPPED_OAK_WOOD, 0, 1.663, .278, 2.105, .086, .091)
        for (i in -10..10) {
            val h = if (i % 5 == 0) .106 else .052
            box("tick-$i", DARK_OAK_PLANKS, i * .1, 1.61 + h / 2, .331, .017, h, .023)
        }
        val current = catch
        val record = records.mark(current?.millimetres)
        if (record > 0) {
            val x = record / 1250.0 - 1
            box("highwater", GOLD_BLOCK, x, 1.722, .358, .087, .087, .034, roll = PI / 4, lit = true)
            text("record", (if (records.best == current?.millimetres) "Прежний · " else "Рекорд · ") +
                domesticLength(record), 0, 1.748, .371, .4, 0xFFE6A5)
        }
        box("brass", GOLD_BLOCK, 0, 1.414, .344, 2.237, .374, .111)
        box("plate", STRIPPED_DARK_OAK_WOOD, 0, 1.414, .416, 2.16, .304, .061)
        if (current != null) {
            text("size", "${current.title} · ${current.length}", 0, 1.49, .456, .484, 0xFFE4AE)
            text("by", listOfNotNull(exhibitedBy, current.weight).joinToString(" · "), 0, 1.335, .456, .421, 0xAEEADD)
        } else text("empty", "Личный рекорд", 0, 1.41, .456, .547)
    }
}
