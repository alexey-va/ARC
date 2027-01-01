# ItemsAdder item catalog

`ItemsCatalogModule` owns the interactive `/arc items` catalog on Paper nodes
that enable `plugins/ARC/modules/items-catalog.yml` and run ItemsAdder.
When `modules/reward-catalog.yml` is enabled, its player-facing catalogue is
available through the `/arc items rewards` direct shortcut, separate from the
`/arc items` root menu. The shortcut stays available while the ItemsAdder index
is loading; backend case reward issuance continues to use the same catalogue.

`/arcitems` and `/arcitems rewards` use the same player handlers. Staff can
use `/arcitems give <namespace:id>` for one item from the live all-items
index. Both the index and grant permissions are required. The command checks
recipe access and never accepts a recipient, amount or arbitrary item data.

## Ammunition

ArcEvents owns the three shapeless workbench recipes. For the matching box
cards, the catalog reads the registered iron ingredients on each visit.
The recipe fits on the card. Clicking that preview does not grant anything
or dispatch an ItemsAdder command. Staff grants and existing category actions
keep their usual priority. No new recipe is registered by the catalog.

## Furniture and weaving

`/arc furniture recipes` and the help article open the book for inspection and discussion.
`/arc furniture bench` opens it remotely for `arc.furniture.admin` only. Remote access
does not start assembly or grant items by itself. A right click in Creative with
`arc.items.catalog.give` follows the same audited issue path as the physical bench.
The configured home and garden namespaces select the recipes shown in each tab.
ARC reads `assembly.blueprints` and `weaving` from ItemsAdder configs. Keep furniture
plans outside `recipes.crafting_table`, so neither the vanilla table nor the automated
crafter can issue these results. Hidden items and missing components are omitted.
The small book turns pages with left and right clicks. Hovering over a piece shows
the materials. Only a visit to a physical assembly bench can start an order.
The maker sees one gold target, its action and the step number. Right-clicking the
target fits one part. Tightening the clamp on the right completes the order.
The upholsterer marks the next loose corner, button and press for its owner.
Players can still fit the corners in any order.
Creative players can try all levels without supplies. Both standard ItemsAdder
collections (home and garden) open in Creative even without their recipe nodes.
Private plans keep their permissions. The output must still fit.
On the physical bench, left-click starts manual assembly. Creative players with
the catalog give permission can also right-click an eligible plan to receive
one item immediately. This uses the same inventory check and audit as the
catalog, without awarding crafting experience or changing the player's level.

### Viewing and discussing furniture

The tooltip shows the available gesture. Left-click to inspect a plan when assembly
is unavailable. At the bench use right-click when left-click starts assembly, or
Shift + left-click when right-click already issues a kit. Viewing a locked plan is
allowed only when the recipe is visible. The paper dialog opens a private packet
model for up to 20 seconds. Sneak to return. A preview never places a block,
reserves a bench, spends materials or grants progress.

A model has one editable review per account with a score of 1–5, a comment,
or both. Zero leaves the score unset. The average excludes unscored comments.
The book and quill opens a separate idea board. Select a proposal to discuss it.
Authors can edit and remove their posts. Staff with `arc.furniture.admin` can
remove another post after confirmation. The server verifies the observed revision,
the topic replies and the writer identity before deletion. Writes are limited to
one submission per account every three seconds. Text is plain and limited to 240
UTF-16 units.

Spawn and Survival share the existing private SQL connection settings from
`modules/reward-redemption.yml`. Tables `arc_furniture_posts` and
`arc_furniture_writers` use the independent `arc_furniture_forum` migration.
Standalone nodes with this connection disabled use local SQLite. Connection
failure on a network node leaves the preview available without forking the board.
Recipe IDs and player UUIDs are the durable identities.

The native kits appear in `/arc items → Мебель → Авторская мебель` and in
the all-items view. A regular click gives an empty kit to authorized staff or
opens the matching read-only plan for other viewers. The catalog resolves the
current design directly, without registering an ItemsAdder recipe or copying
inventory contents or preview lore.

Nine native `arc:*_cabinet` plans join the home tab when the physical bench and
their required components are available. They use vanilla item models and packet
block displays. The placed barrel owns its inventory, owner and facing. The chunk
index contains positions only. Never copy contents to the kit, claim a nearby
ordinary barrel, or withdraw from these protected cells in automated construction.
Only the placer may open or dismantle an empty unit. An occupied throne uses one
temporary invisible passenger carrier. A native, packet-only skeleton yields
the throne until the rider steps off the cushion. Its crown and armour follow
the same visibility rules as the skeleton. No skin, account lookup, new
resource-pack entries or database are needed.

The organ plays a bounded phrase in a 12-block radius. The library previews a
copy of the first signed book without a withdrawal. The clock samples local
world time, starting at 06:00. Its moving hands are a separate display scene,
so a minute change does not rebuild the case or touch the inventory.

A finished order awards the worker 1 skill point per base material or 2 for
one assembled item. The book orders plans by skill and previews locked recipes.
The bench rechecks skill and permission on selection and completion. The rate
at the start applies to the whole batch. Store leftover hundredths separately
for each material, never count bonus items as experience, and never multiply
an assembled item. Spawn and Survival register `arc:furniture_skill` as custom
HuskSync data. Local inventories such as Parkour use the player PDC. A locked
profile or an unknown payload blocks the order until the profile can be read.
The furniture article in server highlights links to the same book.

On Spawn, `furniture-recipes.vendor-npc` opens EconomyShopGUI's Furniture shop as
the player. A separate `loom-vendor-npc` opens seven workshop offers and their floor
plans. The two IDs must be distinct when enabled. Each purchase rechecks the
nearby vendor, empty inventory slot and ItemsAdder block before an ItemPayments
debit. Ambiguous payments stay in `data/weaving/purchases` for manual review.

On every node with `home-loom` and furniture namespaces, ARC builds a display
around the real ItemsAdder anchor. A permitted right-click on an old, unregistered
anchor restores the model facing the player. ItemsAdder owns placement and drops.
ARC stores the model and facing
in chunk data (old records mean HOME), reserves the full volume and rechecks
the recipe, site and inventory before issuing the whole batch. A right-click
always shows a recipe or a choice of fabrics, independent of the held item.
The dialog lists exact vanilla inputs, totals and deficits. No inputs are
reserved while browsing or working. After Start, private spatial controls
select parts of the public animated machine. Sneak-right-click on the base
cancels the run. Only the final operation triggers a single inventory swap.
The book and the six component machines use `LoomType.forBatch` for eight fabrics,
one wooden panel and one hinge. Each machine multiplies costs and output together. The book splits
large counts into ordinary stacks, and switching models never grants an item.

## Contract

- `ItemsCatalogService` rebuilds an immutable snapshot off the Paper main
  thread at startup, ARC reload, and `ItemsAdderLoadDataEvent`.
- `ItemsAdderCategoryScanner` discovers enabled `categories` sections below
  the fixed ItemsAdder `contents/` root. It bounds file count, file size,
  category count, item-pattern count, and enabled recipe-result count, and never
  follows directory symlinks.
- `ItemsCatalogPlanner` merges repeated ItemsAdder category IDs, expands the
  exact/glob/regex item syntax supported by ItemsAdder, assigns the first
  ordered matching ARC group, and leaves every unmatched category visible at
  the catalog root.
- `ItemsCatalogGuiController` renders only one 45-entry page at a time. Every
  inventory click and drag path is cancelled. An item click grants one fresh
  clone only to players with `arc.items.catalog.give` (default: op). A full
  inventory fails without dropping the item.
- For ordinary players an indexed enabled recipe opens through ItemsAdder's
  supported player command `/iarecipe <item>`. If no recipe exists, ARC uses
  the category `item-action` override or its group's `item-action`. Only a
  bounded static `player-command` grammar is accepted; ARC never dispatches a
  catalog action as console.
- Category names from third-party YAML are normalized and inserted as literal
  Adventure text. MiniMessage is used only for ARC-owned configuration.

## Lootbox reward catalogue

`RewardCatalogModuleConfig` reads the separate portable
`modules/reward-catalog.yml`. Its bundled default is disabled and has no
operator entries. Missing presentation settings use bounded code defaults without
rewriting operator-owned categories or packages. Unknown presentation
extensions are ignored, while reward-source, probability, hierarchy and delivery
invariants remain strict. If the reward catalogue is invalid, only the direct
reward catalogue route is disabled: the main ItemsAdder catalogue still starts.

```yaml
enabled: false
title: '<gold><bold>Сокровищница наград'
root-icon: { material: CHEST, custom-model-data: 0 }
categories:
  common:
    name: 'Обычные награды'
    description: ['Предметы из лутбоксов.']
    icon: { material: CHEST, custom-model-data: 0 }
    entries:
      voucher:
        name: '<white>Ваучер'
        description: ['Описание награды.']
        rarity: 'Обычная'
        requires: [ItemsAdder]
        treasure: { pool: common, id: voucher }
        icon: { material: PAPER, custom-model-data: 0 }
        preview-itemsadder: iageneric:coin # optional display model; icon/source is the fallback
```

Each entry has exactly one source: `treasure` (`pool` + `id`), `preset`,
`pouch`, `seal`, `itemsadder`, `mount`, `package`, `dungeon-case`,
`travel-anchors`, `drawer-backpack`, `kit`, `particle-preset`, `veinminer-access`, `choice`, `personal-map`, or inert `planned`.
Categories are capped at 64, entries at 512 per category and 2,000 in total.
Names, descriptions and rarity retain authored MiniMessage colors. Stories and
native equipment metadata are preserved on actual prizes, including seal choices.
An optional `preview-itemsadder: namespace:item` selects a catalogue-only model;
missing models use the authored icon. It never changes the reward source or the
inert icon embedded in a physical voucher or its archived materialization.

`veinminer-access: 1` creates a transferable pass; the allowed durations are 1,
3 and 7 days. Redemption durably grants only `veinminer.veinmine.*` with
`server=survival`, covering every Survival world. Spawn may issue the pass
through LuckPerms without installing VeinMiner locally; activation requires the
configured Survival backend so extensions share one redemption owner. The timer
starts at redemption and extends from the later of now and an existing exact
temporary grant's expiry. Permanent access rejects redemption and preserves
the pass; an unknown save outcome retains the existing one-time claim for
administrative recovery.

An optional `tooltip-style: namespace:tooltip/tier` sets the resource-pack frame
on the catalogue preview and the issued native item or voucher. It only changes
that component: source names/lore, enchantments, model and bearer identity stay
intact. Missing settings preserve the native frame. Archived rewards retain the
frame captured when prepared; visual changes never invalidate a bearer claim.
Focused frame checks use `RewardItemPresentationTest` and the native AE preparation
test. MockBukkit 4.116.3 drops its modern component map on `ItemStack.clone()`;
those tests prove the adapter assignment and preserved native metadata, not the
Paper serialized-frame round trip or client rendering.

`drawer-backpack: {pool: lootbox_drawers, id: starter_pack}` reads one fixed
brown bundle with one ArcDrawers controller and one drawer of each size (1/2/4).
The preview uses only the model. A grant freezes one functional tier-I backpack
with those four items. Missing providers, an unavailable model or malformed
contents leave preparation unavailable. Keep the previous bundle entry at
weight zero under its original ID for pending crate deliveries.

`kit` selects one fixed outcome. `disk_storage` uses the registered ArcDrawers
recipes for an empty disk, rack and controller. `gardener` uses ItemsAdder for
a copper watering can, four beds and two tomato and two corn seeds. CustomCrops
handles planting on Survival. `backpack_hiker`, `backpack_mimic` and
`backpack_harvest` issue usable tier-I backpacks with a freely changeable
design. Missing parts fail the entire preparation. The crate journal retains
all prepared stacks together until the whole delivery fits.

`parent` forms folders up to four levels deep. A case has `rolls: 1` and nonnegative
entry `weight`, with at least one positive outcome. Weight zero retires an outcome
from the displayed pool and coverage while retaining its ID for pending reward
delivery. Displayed odds use only positive weights. These
are future case compositions, not automatic daily/rank acquisition. With
`require-case-coverage: true`, every non-planned base reward (source plus
explicit enchantments) must occur in a case or the configuration is rejected.

`native-crate-key: key_id` describes an existing ArcExcellentCrates key
outcome in a case. Include its actual weight so all displayed odds match the
native pool. ARC checks the registered `CrateLocationService` for the preview and
never grants, freezes or materializes this preview, even for operators; the
native crate engine remains the sole issuer of that outcome.

Furniture uses root `packages: {id: {name, items, min-rolls, max-rolls, weights}}`
and entry `package: id`. Each package lists 1–216 distinct ItemsAdder IDs;
`min-rolls` and `max-rolls` bound the independent draws to 8–12, and optional
positive `weights` override the default weight of 1 for listed IDs. Repeated
items can appear. New vouchers deliver the drawn items directly and require
space for `max-rolls` items before drawing; failed capacity preflight releases
the claim and preserves the voucher. Missing native items also preserve it. Existing frozen furniture
vouchers keep their archived shulker-box recipe.

Browsing requires `arc.items.catalog.use`; the final click rechecks
`clicks.give-permission` (`arc.items.catalog.give` by default). Every click
produces only physical inventory items. Equipment, potions, books,
presets and pouches retain native factories; currency, mount, package and
opaque native item sources become unique physical vouchers. Rendering never
mints a redeemable voucher. Right click in the main hand redeems it without an
operator permission. Currency names and nominal amounts remain explicit.

### Gifts and personal treasure maps

A `choice` source contains an ordered list of 3–32 `{id, category, entry}`
references to concrete physical rewards. At startup, provider-backed child
recipes and the whole pool are captured on the Paper thread and archived off
thread before the source becomes available. A voucher always presents three
unique offers, derived from its UUID and frozen pool fingerprint. Closing the
native dialog does not reserve or consume anything. Confirming one offer
rechecks the held voucher and offered index, then records that index in the
existing one-use claim scope before granting the frozen child reward. Reload,
transfer and repeated opening preserve the same offers. Unknown native outcomes
retain the ordinary journal recovery ownership.

A `personal-map` source contains `reward: {category, entry, rolls}` and a
bounded expedition search. The current weekly map uses
`search: {server: survival, world: survival, additional-worlds: [vanilla],
bounds: {min-x: -9650, max-x: 9650, min-z: -9650, max-z: 9650},
min-distance: 3000}`. The same bounds and minimum distance apply in both worlds.
Omitting `additional-worlds` preserves the single-world search behavior. The map
icon must be `FILLED_MAP`. On the first right-click in an allowed world, the
voucher binds to its activator and begins checking at most 64 candidate chunks
in sequence. Paper is explicitly asked not to generate chunks; only terrain
already generated within these bounds and the current Bukkit world border can
qualify. The bounded search expires after 30 seconds and leaves the voucher
usable if it cannot find a safe point. The map does not claim a prize on
activation. Before activation it is transferable. The selected target,
target-policy version and owner are stored in the map PDC. Later, only that
owner within three blocks can claim the prize. The controller checks loaded
surface, headroom and hazards, then requires Lands to confirm the column is
unclaimed. If WorldGuard is installed, it must also be enabled and answer; any
local WorldGuard region rejects the point. These checks run before selection and
again after the durable claim. If protection changes, the search chooses
another safe point and the in-flight claim does not grant a prize.
`reward.rolls` defaults to one for older recipes; the active weekly map uses
three rolls of its frozen treasure prize. The map lore stays short: activate it
in a survival world, then find the marked treasure.

Issued `weekly_personal_map` radius recipes on `survival/world/96` and
`survival/survival/96` retain their existing migration: they use the current
prize and policy, and a validated old target is cleared on first use. A previously
issued bounded `survival/survival` recipe with these same bounds and minimum
distance receives the additional-world policy while retaining its archived
prize, roll count, voucher address and definition fingerprint. Its existing
target remains valid while its world is still allowed by the expanded policy.
Both paths preserve the voucher UUID, owner and shared one-use claim identity.

The map uses a contextual Paper renderer and an owner-only packet cache scene
within 64 blocks while its map is held. `PersonalTreasureMapScene.kt` owns the
full-size chest and up to six terrain-checked stone, plank and lantern props.
The scene has no drops, native entities or world-block mutations; the existing
map right-click within three blocks still enters the shared one-use claim.
It does not generate chunks or place blocks. Holding a bound map restores its
renderer after reload or backend transfer. Historical recipes are shared by
their exact content address; provider integrations must still be available
where a reward is redeemed. Historical archive files are retained. Older destination-only map
vouchers keep their UUID, fingerprint and shared claim scope when resolving the
current policy and configured prize. The runtime retries pending provider
captures every 60 seconds without delaying already-published rewards. Map rendering and real backend transfer
require a native-client check; unit tests cover identity, bounded selection,
archive and claim rules only.

### Cosmetic certificates and direct AE consumables

`particle-preset` accepts only `arc_raincloud`, `arc_rainbow`, and `arc_angel`.
`ParticlePresetRewards` checks that the wardrobe effect and LuckPerms are
available. It grants the permanent, context-free `arc.cosmetics.particles.<id>`
node through `modifyUser` and waits for the save before the shared voucher journal
commits. A player with that permission can transfer the unused certificate.
Rank access through the legacy effect and style permissions still allows
redeeming a certificate for permanent access. The journal keeps uncertain saves
available for recovery.

Stable `particle-preset:<id>` keys and fingerprints let either configured
backend redeem the certificate, even if it has never issued that preset.
The catalogue ignores the old `PlayerParticles` requirement on these entries
and on choice or map rewards that contain a certificate. ARC checks effect
readiness. Players select or remove the effect in `/menu гардероб`.

`AeNativeItems` materializes magic dust, white/black/holy-white scrolls and
randomizers directly from AdvancedEnchantments' own factories. Case preparation
freezes their complete native stacks; delivery clones that result, never rolls
again and never creates an extra redemption voucher. A dust bundle rolls its
tier once and uses its configured per-item success percentage. Stack splitting
preserves native metadata and respects the actual item stack limit.

The declared AEAPI has no consumable factory. The narrow reflective adapter is
verified against AE **9.24.13** (root-JAR SHA-256
`202ee20ab303623d6ee41ec05a58c9a1c1e8aef18ca16d43b52b78c9a220d0ab`) and
**9.24.15** (spawn JAR SHA-256
`110ff13c95c46fb1bbd1604f88ad7cecb19294cb658e0a5f5072b2164e6382e6`). It
fails closed on other versions or signature drift; review this seam before
adding another version.
Do not replace it with `giveitem magic ... <percent>`: that command does not
implement the configured fixed dust percentage. Unchanged unsupported AE reward
kinds retain the existing native command path for backward compatibility.

Focused checks: `ParticlePresetRewardsTest`, `AeNativeItemsTest`,
`RewardCatalogGuiControllerTest`, `RewardCatalogModuleConfigTest`,
`FrozenPhysicalRewardsTest`, `CatalogPhysicalRewardsTest`, and
`RewardCatalogDeploymentCompatibilityTest`. Test doubles do not prove real
client particle rendering or an actual multi-server player claim.

`PhysicalRewardController` uses the shared `OneTimeUseLedger`, SQL partition
`arc.catalog-reward`, with private `reward-redemption.yml` SQL settings. Enable
it on each catalog backend with the same database; the portable default is
disabled and contains no credentials. It claims before any effect, commits proven success, and releases
only a proven refusal without a value mutation. Unknown outcomes retain the
item and durable recovery ownership; they never automatically retry. The
source key and immutable source fingerprint are bound to the voucher UUID.
Changing a source definition does not change an existing voucher's reward. If
its exact archived record cannot be recovered, the voucher stays unavailable
for manual reconciliation rather than silently changing its reward.
On reload/shutdown, the module lets started claims settle before closing their
SQL pool. A bounded drain timeout preserves unresolved ownership for recovery.

Frozen provider-backed recipes use a separate immutable archive table in that
same database. Startup backfills the node-local journal in bounded batches,
publishing choice and map children before their parents. A node receiving a
voucher with a local cache miss fetches its exact fingerprint graph
asynchronously, validates Bukkit item data on the Paper thread, and only then
continues through the existing one-use journal. A missing fingerprint and a
shared-storage failure are logged separately; neither can substitute the
current catalogue reward. Shared publication retries transient failures with
backoff capped at 60 seconds while the module is active. Later provider captures
publish only newly confirmed fingerprints. Reward health reports archive
readiness, backfill counts and pending provider sources separately without
including recipe payloads.

The finite command adapter accepts only native ArcBuilder books, ArcEcoJobs
booster items, EliteMobs item issuers and the existing AE treasure type. It
checks actual inventory arrival. RedisEconomy token commands are interpreted
as typed currency deposits after claim; they are never dispatched as console
commands. Providers are rechecked at click and redemption. Capacity checks do
not drop overflow items. Collection seal and voucher listeners handle vanilla
pre-cancelled right-click-air events and ignore off-hand duplicates.

The curated hierarchy, per-category overrides, click actions, titles, messages, and portable
vanilla icon fallbacks live in `modules/items-catalog.yml`. A category can be
hidden with `categories.<id>.hidden: true`; the legacy `hidden-categories` list
is accepted only for compatibility. RusCrafting enables the same tracked
profile on spawn and survival. `categories.<id>.item-action` overrides a group
fallback, while `groups.<id>.item-action` configures the default for every item
in that group. A new ItemsAdder category that does not match a
curated group appears automatically as a root category.

The ARC deployment helper runs `RewardCatalogDeploymentCompatibilityTest` against
every selected tracked runtime `reward-catalog.yml` before building the candidate
JAR. This keeps the parser and deployed operator catalogue in one compatibility gate.

## Verification

```bash
./gradlew test --tests 'ru.arc.itemcatalog.RewardCatalogModuleConfigTest' --tests 'ru.arc.itemcatalog.PhysicalRewardControllerTest' --tests 'ru.arc.itemcatalog.CollectionSealControllerTest'
./gradlew shadowJar -x test
```

Official integration contracts:

- <https://github.com/LoneDev6/API-ItemsAdder>
- <https://itemsadder.devs.beer/plugin-usage/plugin-configuration/recipes-menu>
