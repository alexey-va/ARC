# ArcDungeons

ArcDungeons is the separate plugin for dungeon gameplay, native EliteMobs
integration, staff spells and lost loot. EliteMobs remains an optional external
plugin. The Gradle subproject produces `ArcDungeons-0.1.89.jar`. ARC is the host.

`/dungeon admin` reports dungeon and lost-loot readiness to players with
`arc.dungeon.admin` and the local console. `/dungeon debug` is local-console
only and includes module, transfer and synchronization state.
Both packages embed NBT-API 2.16.2 for item data on 1.21.11 and 26.3.

## Ownership

ArcDungeons owns dungeon parties, quests, checkpoints, saves, bestiary,
scoreboard content, portals, class progression, shop and reward integration;
EliteMobs enchantment books, decorative and lost loot; and staff spell execution.
It owns `/dungeon`, its existing aliases, and `/loot`. Existing `/arc` adapters,
reward catalog and generic AdvancedEnchantments integration remain in ARC.
The contract ledger is owned by ArcContracts through a typed host adapter; see
[the independent domain plugins](arc-domain-plugins.md).

ARC exports `arc-dungeons-api` and `arc-staff-spells-api`. ArcDungeons compiles
against those contracts without packaging another copy. It obtains SQL, Redis
and metrics through arc-core 2.7.93 services registered by ArcCore. It does not own
another connection pool, Redis client group, Prometheus registry or exporter.
Distinct connection identities still require distinct host-owned pools.

The existing particle queue, staff cooldown timer and periodic player-save
round-robin remain in ARC. The child registers an owner-scoped save callback;
unregistering prevents delayed callbacks from calling a disabled plugin. It
retains the Redis lease until accepted EmSync writes settle on child shutdown.
This does not introduce a new whole-process crash durability guarantee.

## Compatibility and configuration

The host supplies the existing `plugins/ARC` data directory and server name.
File paths, `arc:*` item keys, Redis keys and payloads, SQL tables, lost-loot
receipts and reward fingerprints remain unchanged. No data migration is needed.
Each plugin parses only its own menu layouts while retaining operator settings
in the shared `guis/menus.yml`. `/arc reload` reloads host modules and then the
registered ArcDungeons service.

ArcDungeons requires ARC's `full` runtime profile. An absent host configuration
service disables the child before opening its resources. With EliteMobs absent,
the child retains staff functionality and exposes native dungeon features as
unavailable. ArcDuels 0.11.9 soft-depends on ArcDungeons so its staff service is
registered before duel integration starts. Load order is ARC, ArcDungeons,
ArcDuels; ARC has no dependency on ArcDungeons.

## Blade test command

ARC handles permission, targeting and inventory space for `/arc bladetest`.
ArcDungeons prepares the requested set of soulbound EliteMobs swords without
touching the inventory or rolling loot. The ARC-hosted `arc-dungeons-api` 0.1.5
provides default empty results for older providers. A full command requires
both the updated host and ArcDungeons 0.1.80. Skill and combat checks still apply.

## Supplies navigation

The dungeon main menu exposes **Припасы** both outside and inside a dungeon;
the current-run panel retains the same entry. Both open the existing supplies,
cases and skill XP boost catalog. Back and Escape follow the shared dialog
history, returning to the actual entry screen.

The shop captures the current dungeon context when rendering, including no
active dungeon, and rechecks it before a supply purchase. Entering, leaving or
changing a dungeon invalidates the displayed offer. Prices, quantities,
case reward rules and boost duration/stacking are unchanged. This broadens access
to the existing crystal sink; it does not add free items or XP.

## Enchantment book descriptions

Verified 2026-10-16: `eliteloot/EliteEnchantmentBookPresentation.kt` owns the
EliteMobs book tooltip. Effect descriptions come from
`book.effect-descriptions` in `modules/enchanting.yml`, loaded by
`EliteEnchantingConfig`. Runtime overrides remain in
`plugins/ARC/modules/enchanting.yml` on Spawn and Survival. Keep MagmaCore's
generated enchantment-name block contiguous: its native refresh identifies
that block using the recorded line count and position.

AdvancedEnchantments 9.24.15 and 9.25.1 use the native `BookMaker` through ARC's
`enchanting/AdvancedBookPresentation.kt`. Their effect text belongs to
`plugins/AdvancedEnchantments/enchantments.yml`; the native book layout belongs
to `enchantment-book.lore` in AE's `config.yml`. Do not add a second AE effect
catalog to ArcDungeons.

`dungeons/ElitePickupListener.kt` presents newly generated physical loot during
the native death handlers. New vote entries, shop purchases and case rewards
are prepared at their own creation points. Joining, opening a container and
moving stored items never run an inventory migration. Applying a book or
grinding an item updates the operation's own result.

Focused presentation coverage is in `EliteEnchantmentBookPresentationTest`
and `AdvancedBookPresentationTest`. Component/render checks establish tooltip
composition; they do not establish native-client appearance or live activation.

## Delivery and verification

`hooks/elitemobs/EMListener.kt` denies vanilla right-click item use for EliteMobs
`ENDER_EYE` charms in either hand. This protects `rapid_mutator_drop_charm.yml`
(Mutated Eye / Мутировавший Глаз) from being launched or inserted into an End
portal frame while preserving block interactions and native continuous night
vision. The guard uses EliteMobs item identity rather than translated names;
ordinary eyes remain usable. Focused coverage: `EMEnderEyeCharmGuardTest`.

The first extraction requires ARC 1.4.391 and ArcDungeons 0.1.0 to be delivered
and activated together, with ArcDuels 0.11.9 where installed. Installing only the
new ARC would leave the extracted features unavailable; installing ArcDungeons
alongside an older ARC could duplicate handlers. Rollback must remove the new
child JAR and restore the matching old host and duel JARs together.

GitHub Actions runs host and child unit tests, persistence integration tests,
the pinned arc-core consumer contract, a two-JAR ownership guard, and real Paper
checks. The artifact guard rejects duplicate shared API/provider classes and
extracted implementations left in the host. CI output does not establish live
activation or ordinary-player acceptance; deployment records track those
separately.

## Economy assessment

This is an ownership change with no new price, payout, probability, quantity,
cooldown or earning multiplier. Per identical accepted operation, the intended
before/after delta is separately **0 vault**, **0 tokens**, **0 EliteMobs
crystals**, **0 XP** and **0 items**. Existing class and permission grants remain
the same. Native lucky-ticket issuance retains item type/PDC validation and
clones the item before applying its existing item model.

Lost-loot SQL reservations, finalization, credit receipts and per-player gates
remain the existing protocol. Contract authorizations continue through the host adapter to ArcContracts. Changed provider availability fails before issuance. These invariants
are covered by the moved tests plus boundary tests; operational acceptance must
still check the activated plugin combination. EconomyShopGUI SELL and the
planned SELL-to-contract transition are unchanged and are not counted as a new
income stream here.

## Shared compass

ARC hosts `CompassStrip` for the dungeon tracker and ArcFarms. Version 0.1.8
keeps both existing render signatures and adds optional range and distance shading. The client translation `arc.ui.compass.strip`
selects the second argument with the `arc:compass` font when the pack is
installed. Clients without that translation see the first argument with
ordinary text. The 239-pixel dial uses three pixels per degree and a fixed
central sight. Dungeon points retain their existing priority. Points beyond
32 blocks are dimmer. The distance follows the visible point nearest the sight,
unless EliteMobs is tracking an objective and only provides its bearing.
A Selin visit shows its own range and marker only in the destination world.
Check a 320-pixel viewport with the pack and with the plain text fallback.

## Publishing the consumer API

Version 0.1.10 adds `createTradeItem` for server-created auction stock. ArcDungeons
0.1.91 prepares eligible, unbound EliteMobs items with their normal skill requirements
or book chances. Older providers return null, leaving that listing untouched.

Version 0.1.9 adds `presentEliteEnchantmentResult` for newly applied AE enchantments.
ArcDungeons completes its own lore and reindexes the native enchantment block on a copy.
Older providers return the unchanged item.

`arc-dungeons-api` is an immutable library coordinate, separate from the runtime
plugin. Stage the Java API, sources, POM and Gradle metadata with JDK25:

```sh
./gradlew :arc-dungeons-api:publishMavenJavaPublicationToApiStagingRepository
./scripts/publish-staged-dungeons-api.sh --dry-run build/api-release-repository \
  ru/ruscrafting/arc/arc-dungeons-api/0.1.10/arc-dungeons-api-0.1.10.{jar,pom,module} \
  ru/ruscrafting/arc/arc-dungeons-api/0.1.10/arc-dungeons-api-0.1.10-sources.jar
```

After checking the exact committed API, repeat the helper without `--dry-run`.
It checks every immutable file before uploading and verifies anonymous download
hashes. It reads the existing publisher credential from the environment or
macOS Keychain without printing it. It does not publish runtime plugins.
