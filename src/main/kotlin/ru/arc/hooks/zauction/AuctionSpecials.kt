package ru.arc.hooks.zauction

import dev.lone.itemsadder.api.CustomStack
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.weaving.Cabinet
import kotlin.random.Random

internal enum class Specialty(val group: SupplyGroup) {
    GUN(SupplyGroup.COMBAT), RELIC(SupplyGroup.COMBAT), CABINET(SupplyGroup.DECOR),
    DRAWER(SupplyGroup.WORKSHOP), ANCHORS(SupplyGroup.TRAVEL), PYLON(SupplyGroup.SUPPLIES),
}

/** The ID selects a native product, never a renamed copy of its base material. */
internal enum class SpecialOffer(
    val kind: Specialty,
    val key: String,
    val material: Material,
    val count: Int,
    val price: Int,
    val title: String,
) {
    GOLD_FIVE_SEVEN(Specialty.GUN, "gold_guns:gold_five_seven", Material.PAPER, 1, 4500, "FN Five-seveN · кобальт"),
    GOLD_G36(Specialty.GUN, "gold_guns:gold_g36", Material.PAPER, 1, 6000, "G36 · фарфор и оранжевая эмаль"),
    GOLD_VSS_VINTOREZ(Specialty.GUN, "gold_guns:gold_vss_vintorez", Material.PAPER, 1, 9000, "ВСС «Винторез» · индиго"),
    GOLD_MCMILLAN_NEW(Specialty.GUN, "gold_guns:gold_mcmillan_new", Material.PAPER, 1, 12000, "McMillan · аметист"),
    STORM_BOW(Specialty.RELIC, "lootbox_weapons:storm_bow", Material.BOW, 1, 3000, "Лук «Громоглас»"),
    DAWN_BLADE(Specialty.RELIC, "lootbox_weapons:dawn_blade", Material.DIAMOND_SWORD, 1, 4200, "Меч «Заререз»"),
    EMBER_AXE(Specialty.RELIC, "lootbox_weapons:ember_axe", Material.DIAMOND_AXE, 1, 4800, "Топор «Пепельный приговор»"),
    ECLIPSE_BLADE(Specialty.RELIC, "lootbox_weapons:eclipse_blade", Material.NETHERITE_SWORD, 1, 15000, "Меч «Чёрное солнце»"),
    LIBRARY_CABINET(Specialty.CABINET, "arc:library_cabinet", Material.BARREL, 1, 1900, "Книжный шкаф с витражом"),
    TEA_CABINET(Specialty.CABINET, "arc:tea_cabinet", Material.BARREL, 1, 900, "Чайный комод"),
    HERBALIST_CABINET(Specialty.CABINET, "arc:herbalist_cabinet", Material.BARREL, 1, 1450, "Шкаф травника"),
    RELIQUARY_CABINET(Specialty.CABINET, "arc:reliquary_cabinet", Material.BARREL, 1, 3200, "Шкаф-реликварий"),
    GRAMOPHONE_CABINET(Specialty.CABINET, "arc:gramophone_cabinet", Material.BARREL, 1, 2400, "Тумба с патефоном"),
    CLOCK_CABINET(Specialty.CABINET, "arc:clock_cabinet", Material.BARREL, 1, 2600, "Астрономические часы"),
    DRAWER_4(Specialty.DRAWER, "arcdrawers:drawer_4", Material.BARREL, 1, 56, "Бочка на 4 отделения"),
    DRAWER_2(Specialty.DRAWER, "arcdrawers:drawer_2", Material.BARREL, 1, 32, "Бочка на 2 отделения"),
    DRAWER_1(Specialty.DRAWER, "arcdrawers:drawer_1", Material.BARREL, 1, 20, "Бочка на 1 отделение"),
    CONTROLLER(Specialty.DRAWER, "arcdrawers:controller", Material.BLAST_FURNACE, 1, 120, "Контроллер ящиков"),
    TRAVEL_ANCHOR(Specialty.ANCHORS, "arc:travel_anchor", Material.LODESTONE, 2, 2400, "Путевые якоря"),
    IRON_SHEET(Specialty.PYLON, "pylon:iron_sheet", Material.PAPER, 4, 44, "Железный лист"),
    COPPER_SHEET(Specialty.PYLON, "pylon:copper_sheet", Material.PAPER, 8, 40, "Медный лист"),
    FIBER(Specialty.PYLON, "pylon:fiber", Material.CLAY_BALL, 12, 36, "Волокно"),
    COAL_DUST(Specialty.PYLON, "pylon:coal_dust", Material.CLAY_BALL, 8, 56, "Угольная пыль"),
    COPPER_DUST(Specialty.PYLON, "pylon:copper_dust", Material.CLAY_BALL, 8, 40, "Медная пыль");

    fun lot() = SupplyLot(material, count, price, kind.group, false, this)

    fun create(): ItemStack? {
        val stack = if (kind == Specialty.PYLON) {
            val template = pylon.getItemStack(key.substringAfter(':'))?.clone() ?: return null
            val data = template.persistentDataContainer
            if (data.keys != setOf(rebarKey) || data.get(rebarKey, PersistentDataType.STRING) != key ||
                template.amount != 1 || template.maxStackSize < count
            ) return null
            template.apply { amount = count }.takeIf(AuctionStockItems::isTransferable)
        } else AuctionStockItems.create(key)
        return stack?.takeIf { it.type == material && it.amount == count && identify(it) == this }
    }

    companion object {
        private val byKey = entries.associateBy { it.key }
        private val byKind = entries.groupBy { it.kind }
        private val weaponModels = mapOf(10027 to STORM_BOW, 12019 to DAWN_BLADE, 12030 to EMBER_AXE, 10070 to ECLIPSE_BLADE)
        private val rebarKey = NamespacedKey("rebar", "rebar_item_key")
        private val drawerKey = NamespacedKey("arcdrawers", "item")
        private val anchorKey = NamespacedKey("arc", "travel_anchor_item")
        // Raw factory samples verified on both live Rebar/Pylon pairs. Spawn has no Rebar registry.
        private val pylon by lazy {
            val stream = requireNotNull(SpecialOffer::class.java.getResourceAsStream("/auction/pylon.yml"))
            stream.bufferedReader().use { YamlConfiguration.loadConfiguration(it) }
        }

        fun identify(stack: ItemStack): SpecialOffer? {
            if (!stack.hasItemMeta()) return null
            val tags = stack.persistentDataContainer
            if (tags.has(rebarKey, PersistentDataType.STRING)) return byKey[tags.get(rebarKey, PersistentDataType.STRING)]
            if (tags.has(drawerKey, PersistentDataType.STRING)) return byKey["arcdrawers:" + tags.get(drawerKey, PersistentDataType.STRING)]
            if (tags.has(anchorKey, PersistentDataType.BYTE)) return TRAVEL_ANCHOR
            if (stack.type == Material.BARREL) return byKey[Cabinet.from(stack)?.id]
            if (stack.type == Material.PAPER && Bukkit.getPluginManager().isPluginEnabled("ItemsAdder")) {
                return byKey[CustomStack.byItemStack(stack)?.namespacedID]
            }
            if (byKind.getValue(Specialty.RELIC).none { it.material == stack.type }) return null
            val model = stack.itemMeta.customModelDataComponent.floats.firstOrNull() ?: return null
            return weaponModels[model.toInt()]?.takeIf { it.material == stack.type }
        }

        fun select(stock: MarketStock, locked: Set<Specialty>, random: Random, allowed: (SupplyLot) -> Boolean): SupplyLot? {
            if (stock.listings >= STOCK_TARGET) return null
            for (kind in Specialty.entries.shuffled(random)) {
                if (kind in locked || kind in stock.specialties) continue
                for (offer in byKind.getValue(kind).shuffled(random)) {
                    val lot = offer.lot()
                    if (allowed(lot)) return lot
                }
            }
            return null
        }
    }
}

/** One-off replacement receipt. The seller, original time, exact plain stack and price must still match. */
internal data class StockExchange(val id: Int, val createdAt: Long, val original: SupplyLot, val offer: SpecialOffer) {
    companion object {
        fun read(lines: List<String>): List<StockExchange> {
            require(lines.size <= Specialty.entries.size)
            val requested = lines.map { line ->
                val fields = line.trim().split(' ')
                require(fields.size == 4)
                StockExchange(
                    fields[0].toInt().also { require(it > 0) },
                    fields[1].toLong().also { require(it > 0) },
                    AuctionSupplies.catalog.single { it.type.name == fields[2] },
                    SpecialOffer.valueOf(fields[3]),
                )
            }
            require(requested.distinctBy { it.id }.size == requested.size)
            require(requested.distinctBy { it.offer.kind }.size == requested.size)
            return requested
        }
    }
}

internal fun pylonAuctionTitle(id: String): String? =
    SpecialOffer.entries.firstOrNull { it.kind == Specialty.PYLON && it.key == id }?.title
