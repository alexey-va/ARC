package ru.arc.dungeons.api;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
/** Optional feature provider owned by ArcDungeons. Resolve at the point of use. */
public interface ArcDungeonsService {
    enum GrantStatus { APPLIED, ALREADY_GRANTED, DISABLED, NOT_READY, UNKNOWN_FORM, RUN_LOCKED, FAILED }
    record SkillIncrease(String name, int previousLevel, int newLevel) {}
    record ClassGrant(GrantStatus status, String formId, String formName, List<SkillIncrease> skillIncreases) {}
    String caseDefinition(String id);
    ItemStack createCase(Player player, String id);
    ItemStack createLuckyTicket(Player player);
    /** Main thread only. A fresh, natively unbound stock item, or null for unsupported offers/providers. */
    default ItemStack createTradeItem(String filename) { return null; }
    List<String> classFormIds();
    ClassGrant grantClass(Player player, String formId);
    List<String> staffSpellIds();
    boolean giveStaffSpells(Player player, List<String> ids);
    boolean staffSpellsReady();

    /** Test blades are prepared as a complete batch. Older providers cannot issue them. */
    int MIN_TEST_BLADE_LEVEL = 20;
    default int maxTestBladeLevel() { return 0; }
    default List<String> bladeStyleIds() { return List.of(); }
    default List<ItemStack> createTestBlades(Player player, List<String> styles, int level) { return List.of(); }

    void openDecorLoot(Player player);
    String decorType(ItemStack item);
    boolean addDecor(String type, org.bukkit.Material material, double weight, int modelId,
                     org.bukkit.Color color, String itemsAdderNamespace, String itemsAdderId);
    boolean nativeReady();
    void resetShop();
    void openShop(Player player, boolean gear);
    boolean canLaunchSeasonDungeon(Player player, String world);
    void launchSeasonDungeon(Player player, String world);
    void dungeonAction(Player player, String action, List<String> arguments);
    boolean usesMenuShortcut(Player player);
    String scoreboardValue(UUID player, String key);
    boolean isEliteTreasureChest(Location location);
    boolean isEliteItem(ItemStack item);
    /** Finalize a freshly enchanted native item without changing the source or rolling new loot. */
    default ItemStack presentEliteEnchantmentResult(ItemStack item) { return item; }
    boolean isEliteMob(org.bukkit.entity.Entity entity);
    void reload();
}
