# Direct enchantment books

ARC gives EliteMobs books the same book-on-equipment gesture as AdvancedEnchantments,
without a confirmation inventory. Books stay provider-owned: EM books only apply
to compatible EM gear, and AE retains its native enchantments, dust, scrolls and
application validation. There is no conversion between the two providers.

`EquipmentEnchantmentPresentation` groups enchantments on unstackable vanilla
equipment and repaints anvil/grindstone/smithing results before they are taken.
Native attributes stay visible. AE rows retain their native prefix so its apply,
upgrade and removal operations still recognize them; counters and authored gaps
remain in the original body. ARC records only its own rows and separators and
removes that record and its owned flags/frame after all enchantments are removed.
EliteMobs calls the same AE owner after rebuilding its lore, through
`ArcDungeonItems.presentEquipmentEnchantments`; only real current AE PDC is shown.
Deliver ARC 1.4.530 and ArcDungeons 0.1.63 together for that presentation method.
An older host retains native EliteMobs lore and logs the missing method once.
Focused checks: `:test --tests ru.arc.enchanting.EquipmentEnchantmentPresentationTest`
and `:arc-dungeons:test --tests ru.arc.eliteloot.EliteLootPresentationTest`.
The pinned MockBukkit cannot verify over-level native display names or persistence
of `ItemMeta.tooltipStyle`; those two observations require real Paper/client QA.

New ordinary books have 40–80% success and 1% destruction **conditional on failure**.
EM rolls and persists these values once in INTEGER PDC keys `arc:elite_book_success`
and `arc:elite_book_destroy`. The exact persisted chances appear on the book.
Existing AE success chances are preserved, while destruction is capped at 1%;
zero risk stays zero. AE uses its own configured factory and apply engine. The
ARC adapter checks risk only on validated application. Any necessary conversion
is transient. Moving a book, rejecting a target or consuming one book from a
stack leaves the stored copies unchanged. ARC 1.4.689 and ArcDungeons 0.1.89 use
`ArcDungeonsService.presentEliteEnchantmentResult` for the newly enchanted result. ARC cancels its `EnchantApplyEvent` after native
validation and settles its own independent rolls via the shared inventory helper.
AE 9.24.15 otherwise ignores stored success for application and reverses the
conditional destruction comparison. Native `AEAPI.applyEnchant` still handles the
enchantment and slot accounting; white scrolls and destruction-event vetoes protect
the target on a destructive roll. Native admin/explicit-rate books can retain success
outside the ordinary generation range. A separate EM application fee is removed;
book acquisition prices are unchanged. See the ops economy assessment dated
2026-10-09 for the non-neutral crystal-sink and book-consumption changes.

Existing AE Magic Dust also boosts a single EM book directly in inventory. The
adapter reads the native STRING PDC `advancedenchantments:magic` and `grouptype`
markers from the verified provider. Any dust group can boost EM books, which have
no AE rarity; native AE books retain their group restriction. One dust adds its
positive percentage points, capped at 100, and follows AE's configured
`settings.lower-destroy-with-magic-dust` setting. Currently it is true, so any
positive dust also lowers the 1% conditional destruction rate to zero. Dust on a
stack of books or a book already at 100% is preserved. The same source custody and
deferred revalidation apply to dust in creative and survival. No dust source, drop
rate or acquisition price is added or changed.

For EM, `UpgradeSystem.preview` and `upgrade` retain native enchantment validation
and application. ARC also checks Bukkit enchantment applicability and authored
material restrictions. Provider work completes on clones before any consumption.
One target and one book are settled in place only if source inputs still match.
Failure consumes a book and preserves the target; the separate destruction roll
can remove the target. Repeated/stale clicks cannot settle the same inputs twice.

Survival uses the server cursor. Creative uses Paper's `InventoryCreativeEvent`:
the packet proposes a replacement item, so ARC first admits the proposed book to
inventory before deferring application. This protects the stack when Paper clears
the denied creative cursor, including incompatible targets. A legacy book without
persisted odds is refreshed on first contact and requires another gesture so the
player can see the odds before it is consumed.

White scrolls use native AE validation and application in ordinary inventory clicks.
`CreativeWhiteScrollGuard` vetoes only AE's `ItemApplyEvent` during a correlated
`InventoryCreativeEvent`, before AE writes or consumes anything. The outer creative
event remains unchanged, so Paper completes its ordinary slot replacement instead
of retaining the original sword alongside the client's displaced copy. The player
is directed to apply the scroll in survival. Cancelling the outer creative click or
admitting its proposed cursor as an extra stack would violate this boundary.
The guard binds the verified 9.24.15 event once because the compile-time 8.7.4 API
does not contain it; reload/shutdown unregisters both event handlers.

On Survival, AE 9.25.1 rolls a mining soul and updates BlockTrak in the same
normal-priority listener. Iris 4.3.8 (release 4.3.9) checks the entire tool before
each log. Counting the routed break again changes the expected tool and stops
the run. `IrisTreeBreakGuard` uses Bukkit's handler registry to filter just that
listener. The original hit keeps its native roll. Both the Iris drop router and
the current tree service must identify an internal break. All other listeners
still receive it, including protection checks. Closing the guard restores the
original registration if its provider is still active. Check `arc debug items`
in the local console before and after a tree, then retest the native bindings
when either provider changes.

The old native `/em enchant` command remains a provider entry point; the guild NPC
and player guide route are retired. The direct flow does not consume lucky tickets
or invoke the native purchase/menu/challenge API. Provider updates require a new
compatibility check against the active artifacts.

Inspected artifacts: EliteMobs 10.9.8 SHA-256
`7c01d9fc2375d7f23d3a875f6e63f905672bbb73ab735c2672f747f4d79b2b24`
and AdvancedEnchantments 9.24.15 SHA-256
`110ff13c95c46fb1bbd1604f88ad7cecb19294cb658e0a5f5072b2164e6382e6`.
AE's public book-factory signature differs from compile-time 8.7.4, so its isolated
reflection adapter binds the verified public methods once at module startup.

AE books show the enchantment, compatibility and stored odds before the effect
and the application hint. A brief gameplay tip follows the action. The AE
templates supply white mouse glyphs for native previews. ARC binds the same
glyphs to `ControlIcons` translations on inventory items, so clients without the
pack see the button name. Both book styles retain non-italic roots.

Inventory migration is complete. `ItemPresentationListener` handles equipment
results, generated loot and fresh fishing catches. A delayed enchanting table
update must still match the exact expected item in the original view. Joining,
opening a chest, moving a stack or switching hotbar slots never schedules a
presentation pass. Do not infer creation from a slot changing from empty to full.
Direct grants and split chest loot both prepare the `Treasure.Item` prototype
without mutating the configured template. Backpack transfers and staff actions
also preserve the stored presentation. A personal map receives its description at
initial activation and keeps it across routine cursor updates and view changes.

`presentFreshAdvancedItem` formats new native books, dust and scrolls at their
factory boundary. The original roll, provider fields and unrelated frames survive.
Commands owned by AE that return no stack use the provider's own templates.
ARC updates a changed target when an enchantment succeeds or consumes protection.
Test these paths with `FreshAdvancedItemTest`, `AdvancedBookSafetyListenerTest`
and `ItemPresentationListenerTest`. Verify display and consumption on Paper.

The EM presentation rebuilds canonical book lore without equipment price, binding,
source or retired enchanter instructions. Unrelated provider metadata is preserved.
Focused tests cover custody, stale inputs, probability boundaries, persistent rates
and presentation ownership. Protocol QA plus authoritative server inventory readback
is required for the actual creative and survival gestures; tests alone do not prove it.

AE 9.24.15 also keeps an anvil prior-work penalty in INTEGER PDC
`advancedenchantments:repaircost`. The native grindstone resets only Minecraft's
repair-cost component, so ARC synchronizes the AE mirror with the native result,
including the cost retained by curses. An already-disenchanted single equipment
item with no native penalty or enchantments may clear its orphan AE penalty by
passing through the grindstone again. Other providers retain result validation;
ARC changes no inputs, enchantments, experience or ordinary anvil limits.
