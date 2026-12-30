# Real Paper command tests

Use Java 25 with the adjacent arc-core checkout pinned by the CI workflow.
Set up the profile command in Bash at the repository root. The default profile
and the crash profile use disposable containers in CI.

```bash
runner=(bash ../arc-core/.github/actions/paper-e2e/run.sh build/plugwright
        --shared-client --profile plugwrightTest -Pe2eMinecraftVersion=26.3)
```

Gradle downloads Paper 26.3 build 277,
Node 22.14.0 and Plugwright 2.0.4. The disposable server binds only to
127.0.0.1:25565; do not run another Paper test suite on that port concurrently.
Fixtures live under `build/plugwright` and are recreated for each run. The
official Vault 1.7.3 plugin supplies the API required during ARC bootstrap.
The default E2E profile starts an isolated `RedisTestService` container with a random
mapped port and copies the resolved RedisEconomy 4.5.12 JAR (SHA-256
`7ccd1c5fbc43ab1a3345f4c9705b71aa39fbbbd457647c1808629bc86884e51f`) into the
disposable server. No production Redis or credentials are used.

Contract and crash checks read the provider's `e2e-rediseco:balances_vault`
score for the UUID returned at login. The amount must stay at the expected
value for 250 ms. A missing account fails even when the expected balance is
zero. The regular profile also checks that a non-OP client receives the
`balance` command. These checks do not verify its chat rendering. On Paper
26.3 the server logged `/balance` without the bot receiving the English reply.

The loopback-only fixture explicitly accepts Plugwright's randomly named bots.
On a clean Paper 26.3 server the default allowlist blocks them. Keep the
loopback binding with this fixture. The Parkour profile runs ArcOrigin without Citizens. The other full profiles include Citizens.
The locked Mineflayer client speaks native Minecraft 26.3 (protocol 777)
and sends its own movement ticks, including on reconnect. npm postinstall
prepares the pinned Minecraft data files using the shared Paper action.

These tests exercise blocked commands, namespaced aliases, OP bypass and the
Brigadier command tree actually sent to a Minecraft client, plus a real
Parkour 7.2.8 course created in the synthetic flat world. The Parkour test
verifies ARC HUD packets across join, checkpoint, death recovery and finish.
Two non-OP clients track both Citizens buyers, one player NPC and one
villager. Only the player holding a matching item sees the outline. Selecting
an empty slot must clear it while the buyer stays visible to both players.
The villager scenario uses Survival and Creative clients. Clicking that same
villager opens the real order with its price. After staging one stone, the
client clicks «Забрать всё» and immediately closes the window. Reopening must
show an empty tray and the original stone, with no payment or ledger change.

The contract profile checks the Origin GUI against disposable RedisEconomy
storage. The buyer rejects dirt. Quick fill stages only stone, and «Забрать
всё» returns it while the window stays open. Two manual sales and a Shift-click
immediately followed by Escape pay 24,992, 24,962 and 24,932 minor units.
The first sale sends two clicks to the same button. The last sends only the
stack transfer and close packets, then checks the chat receipt and the next
server inventory. The test compares Redis keys, journal entries, immutable
receipts, quantities, total spend and provider balance. The seller's name and
an unrelated name matching the currency must retain their original UUIDs.
Failure diagnostics omit item payloads.

The disabled submit command, inventory estimate, book and board must leave
items and balances intact. Outside Origin, the test waits for the actual
client dimension, opens the card twice via Back and checks that neither visit
offers submission. Network and AI modules may log missing optional providers.

The OP transition is a regression check: pruning with a cached restricted
policy during Paper's async pass removed commands before the fresh permission
check could restore them. Filtering must use the synchronous pass, as allowed
by the [Paper event contract](https://jd.papermc.io/paper/26.1.2/com/destroystokyo/paper/event/brigadier/AsyncPlayerSendCommandsEvent.html).

The GitHub Actions `build` workflow builds ARC and its companion plugins and
resolves the external plugin JARs once for the unit and integration suites and all
seven Paper 26.3 profiles. The unit job also compares its packaged host, ArcDungeons and
companion JARs with the verified Paper inputs. Each profile checks the SHA-256
manifest, the installed ARC and ArcCore JARs, the server build and the selected
specs. With `paperE2eInputs` set, Gradle reuses the supplied ArcCore plugin and
the JAR, POM and Gradle metadata for each published core and plugin API
dependency. These include the buildscript test kit, Dungeons' older core API,
and the Origin, Contracts, Mounts, Crates and Ranks APIs. Local subprojects
still build from source. Explicit local overrides via `originApiRepository`
and `crateApiJar` still apply to the host.
Gradle also reuses the [public Adapt signatures](../../../libs/README.md#adapt)
for compilation and testing. The stub stays out of the server plugins directory.
Missing files fail the job. Local runs without this
property continue to resolve their dependencies from Maven.

The default profile (`"${runner[@]}"`) also loads LuckPerms and ArcMounts.
It grants an ordinary rider a single pig, selects it as a favorite and issues
a whistle. The rider gets a hint on the first Shift. A second client observes
the passenger and the removal after double Shift. On reconnect the rider
uses the same whistle to summon a fresh mount. The fixture disables purchases.

The dialog and entity cleanup tests share a Redis-free full host.
Run `"${runner[@]}" -PcleanupE2e=true -PdialogE2e=true` to check the native
gallery, including each shortcut, text and tooltip fallback, a submitted form
and the return to its defaults. The form uses the actual custom-click packet.

Use `-PstandaloneE2e=true` on a fresh fixture for ArcAurora preference persistence
and ArcDrawers item delivery. Two players place a controller in Survival and
attach a drawer in Creative. They share its inventory, deposit nine diamonds,
split a stack by right-clicking, put one back and empty the drawer. Both
players reconnect to verify the split. The Survival player reopens the empty controller.
This profile starts ARC in isolated mode, so
ordinary players can issue commands without a network glyph catalog.
Rendering still requires a graphical client.
Do not run the container-backed contract fixture on the owner’s local workstation.

For the isolated Parkour acceptance run, use
`TEST_TIMEOUT=60000 "${runner[@]}" -PparkourE2e=true`.
This profile keeps Redis disabled and runs only `parkour-real-paper.spec.js`.
It also checks startup and scheduled tasks without Citizens. ArcOrigin must keep
running and ARC must skip the NPC editor without losing payment recovery.
Course creation already records checkpoint 0. The test adds only two points
ahead, waits for each plate to release after creation, and physically walks onto
it. No administrative checkpoint advancement is used. The native plate state,
player position and ARC HUD packets are observed; generated course JSON is
retained with the CI artifacts.

## Lost loot when the mailbox is unavailable

Use `"${runner[@]}" -PdungeonsE2e=true` to run ArcDungeons without EliteMobs,
Redis or network SQL. One test checks service ownership and the operator's
response to an unavailable dungeon. The other drops a stack marked for
capture next to ordinary emeralds. The player can pick up only the ordinary
drops before and after `/arc reload`. The protected stack must remain intact
in the world, and `/добыча` must explain that the mailbox is unavailable.

## Container preview acceptance

Run `TEST_TIMEOUT=60000 "${runner[@]}" -PcontainerPreviewE2e=true`.
This isolated profile disables Redis and runs only `container-preview.spec.js`.
Two non-OP Mineflayer clients compare real furnace, blast-furnace and smoker slots
with ARC's private item-display and count packets. Another client's ordinary
shulker window must propagate a changed item count to the observer's preview; a closed obstructed lid
must hide it. The dedicated permission fixture grants preview only to non-OPs,
so toggling one client OP checks denial while the other still receives its scene.
Normal window opening exercises native viewer handling, but this fixture does
not directly read Bukkit's `isOpen` or `inventory.viewers` properties and does
not establish native-client visual acceptance.

## Entity cleanup acceptance

To run only `entity-cleanup.spec.js` on Paper 26.3, use
`"${runner[@]}" -PcleanupE2e=true`. Gradle stages `fixtures/entity-cleanup.yml`. The fixture enables only the configured mob
equipment rule with a 40-tick remaining lifetime for vanilla zombie/skeleton drops in
the disposable `rc_origin_spawn` world.
The scenario asserts native item age through server-side scoreboard predicates,
then covers ordinary mob gear, player drops, custom components, pickup-history
trust loss, two same-tick deaths and `/arc reload`. This focused profile disables
Redis and filters to cleanup scenarios; the normal suite retains real Redis
and contract acceptance. Run integration servers in CI, as required by the
operations runtime-delivery policy. Restart provenance invalidation is also
covered by the JVM event tests.

The market retirement scenario verifies that ARC loads while investment command
roots and the invest subcommand are absent from an operator's command tree.

## Resource-contract process crashes

The dedicated CI profile runs on Paper 26.3 with
`ARC_CONTRACT_CRASH_FIXTURE=1 "${runner[@]}" -PcontractCrashE2e=true`
and `TEST_TIMEOUT=900000`. Do not run this container/server profile on the local
workstation. `contractCrashFixtureJar` is a separate test artifact and is never
included in the production shadow JAR.

The fixture decorates the existing coordinator ports, preserving the real
Redis repositories, native inventory persistence and RedisEconomy adapter. It
halts the JVM after recording the intent to remove items, saving the changed
inventory, persisting escrow, recording payment rejection, provider success,
durable PAID and durable contract state. The test starts a
replacement Paper process against the same directory and still-live disposable
Redis, reconnects the same offline UUID, and checks inventory, provider balance,
journal status, held quota and spent budget. After a crash before removal,
reopening returns the saved batch and closing cannot resubmit it. A final
restart must be idempotent.

Plugwright 2.0.4 exposes no restart API. This one-spec profile therefore owns its
replacement child processes, rebinds the public `ServerWrapper` and always stops
the final child. It never re-runs `plugwrightClean` between process generations.
Per-generation logs and synthetic journal snapshots are retained as CI artifacts.
This proves process-crash boundaries; it does not claim power-loss/fsync safety
for Minecraft or the external economy provider.
