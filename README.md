# ARC Minecraft Plugin

McFine **Paper/Purpur** plugin — treasure hunts, board, and cross-server Redis.

**Architecture for agents:** [`AGENTS.md`](AGENTS.md) → [arc-core/AGENTS.md](../arc-core/AGENTS.md)

## Requirements

- **Java 25** (Temurin)
- **Gradle 9.2.1**
- Published `arc-core` artifacts pinned by `arcCoreVersion` in [gradle.properties](gradle.properties)
- The [ArcCore plugin](https://github.com/alexey-va/ArcCorePlugin) installed
  alongside ARC for shared SQL, Redis and metrics. The integration fixture uses
  `arcCorePluginVersion` from `gradle.properties`.

ARC supplies the shared [dungeon API](arc-dungeons-api/build.gradle.kts)
contracts at runtime, including `ArcPvpService` and the compass renderer.
The API and [ArcAurora](arc-aurora/build.gradle.kts) pin their own dependencies.

## Build

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home
./gradlew test shadowJar
```

This repository builds ARC and ArcDungeons. ArcCore is an independently
published runtime dependency from the [ArcCorePlugin repository](https://github.com/alexey-va/ArcCorePlugin);
the build downloads its pinned JAR for ownership checks and Paper fixtures.
Deployable outputs built here include `build/libs/ARC-*.jar` and the
independently versioned `arc-dungeons/build/libs/ArcDungeons-*.jar`. Archives
ending in `-plain.jar` are not deployable. GitHub Actions verifies that shared
APIs have one runtime owner. ArcCore and ArcDungeons versions live in
`gradle.properties`; the build and Paper test fixtures read those same values.

[ArcCore ownership and independent updates](docs/arc-domain-plugins.md#shared-provider-host).

[ArcDungeons extraction and deployment contract](docs/arc-dungeons.md).

Startup and explicit manual reload prepare storage and bind native services sequentially.
Gameplay persistence still uses its existing workers, and native bulk work keeps its
shared tick budget. Shutdown closes admission/native callbacks before waiting for
accepted storage writes. Host-owned visual cleanup is a separate captured tail; an
immediate re-enable waits for that tail without blocking the thread that must run it.

Mounts, Origin and resource contracts now build in their own public repositories.
See [independent domain plugins and rollout contract](docs/arc-domain-plugins.md).

The default build is standalone and does not require an `arc-core` checkout.
For coordinated local development, opt into source substitution explicitly:

```bash
./gradlew test shadowJar -ParcCoreDir=/absolute/path/to/arc-core
```

## Permanent Origin portals

The host renders permanent gate models and particles through ArcCore under
`origin-portals`. Each viewer gets the live pulse through 16 blocks, a pose
every four ticks with client interpolation through 32 blocks, and a neutral
landmark through 128 blocks where the chunk is visible. Occluded and rear
views lose the decoration. These thresholds do not control teleportation,
temporary gates or their owner exclusions.

## Deploy

For a separate mode such as Slimefun, set `plugins/ARC/modules/runtime.yml`
to `profile: isolated` before startup. This composition initializes only
Config, OpsHttp, Restart and ItemInfo, and exposes `/arc help`, `/arc reload` and
`/arc restart`. It does not initialize Redis, synchronization, gameplay hooks,
economy, AI, menus, chunk tickets, telemetry providers or the base sidebar.
ItemInfo retains Slimefun/ItemsAdder block hints using read-only identity APIs
and cached LuckPerms preferences, without registering gameplay listeners.
Ops HTTP still uses its own token and loopback configuration. Server identity
comes from `modules/redis.yml` even though its Redis connection stays inactive.

The default is `profile: full`; existing modes retain their current composition.
Changing the profile requires a server restart. Misspelled values fail startup
instead of falling back to the full composition. Focused verification:

```bash
./gradlew test --tests ru.arc.config.ArcRuntimeProfileTest --tests ru.arc.IsolatedRuntimeProfileTest shadowJar
```

Runtime configs: [ruscrafting-ops](https://github.com/alexey-va/ruscrafting-ops) — `classic/plugins/ARC/`, `classic_survival/...`

```bash
cd ~/RusCrafting/ruscrafting-ops && ./scripts/mc arc classic classic_survival
```

## Features

Treasure hunts, auction (Redis pub/sub), x-server
announcements, and 72 native cross-server mounts with progression, cosmetics,
typed abilities, player tuning, and command-only comic extremes.

Mount configuration and permission-state contract: [`docs/mounts.md`](docs/mounts.md).

Canonical ARC permission namespace and migration map: [`docs/permissions.md`](docs/permissions.md).

## Dependencies

Dependencies are enabled per module. Optional integrations include Citizens,
ItemsAdder, Jobs, BetterStructures, EliteMobs, and PlaceholderAPI. Survival
building assistance is owned by the standalone ArcBuilder repository.

### Selective PlaceholderAPI cache

Expensive player or server placeholders can be cached explicitly without
enabling a global PlaceholderAPI cache:

```text
%arc_cache_<ttl-seconds>_<inner-placeholder-without-percent-signs>%
%arc_cache_30_cmi_user_stats_PlayTime%
%arc_cache_plain_30_cmi_user_stats_PlayTime%
```

The TTL must be an integer from 1 to 300 seconds. Cache entries are isolated by
player UUID (or by a separate server context), TTL, and the exact inner
placeholder. Relational (`rel_...`) and nested `arc_cache_...` placeholders are
intentionally unsupported. A miss is resolved synchronously on the caller's
thread, so this helper does not make an unsafe third-party expansion safe to
call asynchronously. The inner placeholder is limited to 160 characters;
results longer than 2048 characters and unknown results are returned but not
cached. Concurrent misses may resolve the same value more than once so ARC never
blocks one expansion thread on another expansion's threading requirements.

The opt-in `cache_plain` form uses the same cache contract but removes legacy
Minecraft section-sign formatting codes (`§0`–`§f`, `§k`–`§o`, `§r`, and
`§x`) from a resolved value before caching it. It is intended for MiniMessage
surfaces that otherwise truncate multi-part legacy-formatted values. The
ordinary `cache` form continues to preserve the expansion result exactly.

## License

MIT — see [LICENSE](LICENSE).

## Product UI telemetry

`MetricsModule` owns `ProductUiListener` and the persisted `ProductInterestStore`.
The listener consumes UI observations through the typed `ArcTelemetryProvider` service contract from the shared renderer in
ARC and sibling Arc plugins discovered at runtime. Dialog screens declare stable `id` values.
`ProductZMenuAdapter` observes the native public `ruscrafting_test` catalog;
its physical presses remain attempts because zMenu's callback precedes requirements.
New configured menus are observed automatically; legacy standalone GUIs are outside this hook.

`ProductUiTracker` deduplicates rendered impressions per visit and distinguishes
user closes from replacements/disconnects. Reports expose counts, unique players,
versions, temporal destination/result associations, truncation and producer coverage.
Menu IDs and semantic button IDs are used instead of player names, item text or inputs.
The bounded Redis codec and the existing atomic product store own transport validation,
retention and saves; no second persistence lifecycle is introduced.

Check with `./gradlew test --tests 'ru.arc.metrics.Product*'` and `./gradlew test shadowJar`.
Dashboard definitions and interpretation are in the ops [product-interest runbook](../ruscrafting-ops/docs/runbooks/product-interest.md).

## External economy attribution

Successful resource submissions emit the public Bukkit
`ru.arc.contracts.api.ResourceContractCommittedEvent` after the durable
contract commit. It exposes `submissionId`, `playerId`, `contractId`, and
`quantity`; committed retries expose the same receipt ID and are safe for
consumer-side durable deduplication.

ARC is the sole owner of economy audit persistence. Optional Paper plugins resolve
`ru.arc.paper.api.ArcTelemetryProvider` through Bukkit's service registry and call
`markExternalReward` immediately before a known Vault or RedisEconomy reward, using only the bounded source/action
pairs `voting/vote_reward`, `ranks/contract_reward`, and `farms/farm_reward`, the actual currency name,
and their durable reward identity. Keep the returned marker until the provider
event arrives; call `cancelAudit` only when the provider rejects or throws. ARC
matches player, amount, source, and currency. Unknown provider events never
consume a marker, and historical records remain unchanged.
