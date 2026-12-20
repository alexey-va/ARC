# AGENTS.md — ARC (Paper plugin)

**Architecture canon:** [`~/RusCrafting/arc-core/AGENTS.md`](../arc-core/AGENTS.md) or [github.com/alexey-va/arc-core](https://github.com/alexey-va/arc-core/blob/main/AGENTS.md) — read before structural changes.

## Paper-only (stays in this repo)

- **Bootstrap:** `PaperArcRuntime.installScheduling(this)` in `ARC.kt` **before** `ModuleRegistry.initAll()`
- **Event DSL** — `EventDsl.kt`, Bukkit listeners, gameplay modules
- **GuiDsl** — [`src/main/kotlin/ru/arc/gui/GUI.md`](src/main/kotlin/ru/arc/gui/GUI.md)
- **ItemsAdder catalog** — [`src/main/kotlin/ru/arc/itemcatalog/README.md`](src/main/kotlin/ru/arc/itemcatalog/README.md)
- **Commands** — [`src/main/kotlin/ru/arc/commands/arc/COMMANDS.md`](src/main/kotlin/ru/arc/commands/arc/COMMANDS.md)
- Keep `admin` useful for the online administrator and local console. Restrict
  `debug` to the local console before resolving services. Apply the same gate
  to aliases, completion and help. Follow the [shared command contract](../ruscrafting-ops/.agents/skills/develop-minecraft-plugins/references/implementation.md#admin-and-console-debug).
- **Staff help** — when changing a staff command, its syntax, permissions or worlds,
  update `src/main/kotlin/ru/arc/helpcenter/HelpCenterStaffGuide.kt` and check its role
  and search paths in `HelpCenterScreensTest`. Keep the instructions read-only.
- **Ops HTTP** — [`src/main/kotlin/ru/arc/ops/AGENTS.md`](src/main/kotlin/ru/arc/ops/AGENTS.md)

Chat mode commands and shared state exist in ARC. Register its chat
shortcuts through `ChatModeAliasCommand.register`: it reclaims `/g` and `/l`
as primary ARC commands before clients receive the command tree. justTeams
2.6.8 registers `/g` as a primary guild command (not an alias), so merely
setting ARC's namespaced executor leaves the bare label routed to clans.
Keep this ownership explicit and preserve the unrelated `/guild` and `/clan`
routes when changing registration.

ARC adds CMI's `!` routing
prefix at `LOWEST` on Paper's `AsyncChatDecorateEvent`, which is emitted before
CMI's `AsyncChatEvent` shout handler. Do not move the prefix back to
`AsyncChatEvent`: CMI also listens at `LOWEST`, so registration order can make
the change too late. ProxyARC may derive the same prefixed text logically for
routing and Discord/Telegram bridges, but must never replace the Velocity
`PlayerChatEvent`: changing signed chat disconnects modern clients.

CMI 9.8.9.8 builds its channel prefix and the `{name}`/message as sibling
Adventure components, so color cannot flow reliably between them. ARC wraps
CMI's renderer at `HIGHEST`: it colors the first raw sender-name component and
the final message child by the resolved local/global channel. The message body
may receive a stable nickname-derived hue offset configured in
`modules/chat-mode.yml`; keep that offset subtle and preserve the channel's
base saturation and brightness. Keep the CMI local-body fallback and ARC
`MESSAGE_COLORS` aligned; preserve explicit colors inside a player message when
they differ from the fallback body color.

CMI may also leave its prefix colors as literal legacy `§` codes inside the
rendered component (`§f<glyph> §8| ...`). When checking whether CMI already
rendered the channel prefix, use the local/global glyph before the raw sender
name as the stable identity. Do not match the literal `<glyph> | ` sequence:
that false-negative causes ARC to prepend a duplicate prefix.

Cross-server CMI ChatSpy/CommandSpy is owned by
`src/main/kotlin/ru/arc/spy/` and `modules/cross-server-spy.yml`. Source Paper
nodes publish bounded, versioned command, private-message, and local-chat
observations to `arc.spy.v1`; global chat stays on its normal network route.
Destination nodes deliver only to UUIDs currently present in CMI's local
social-spy or command-spy sets. Keep local spy delivery in CMI, skip same-origin
Redis events, and never relay CMI-blacklisted or authentication commands. The
bridge renders player content as literal Adventure text, not MiniMessage, and
its Redis listener must marshal Bukkit access to the Paper main thread.

## Runtime & deploy

- Production `plugins/ARC/schematics` is a root symlink, not a per-server
  directory. Inspect it with `mc_remote_list(..., follow_symlink=true)`; a
  normal listing can falsely report it as empty. Spawn and survival resolve to
  the shared catalog, while parkour can resolve to a different/empty target.
  Re-list the intended node before issuing a BuildBook.

| Doc | Purpose |
|-----|---------|
| `~/RusCrafting/ruscrafting-ops/TASKS.md` | Current tasks |
| `~/RusCrafting/ruscrafting-ops/AGENTS.md` | Deploy, MCP |
| `~/RusCrafting/ruscrafting-ops/classic/plugins/ARC/AGENTS.md` | Runtime YAML (spawn) |

```bash
export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home
./gradlew test                    # all tests
./gradlew shadowJar               # build/libs/ARC-*.jar
cd ~/RusCrafting/ruscrafting-ops && ./scripts/mc arc classic classic_survival
```

## Dependencies

Use `arcCoreVersion` from [gradle.properties](gradle.properties) for root
dependencies and the integration-test buildscript. The host JAR has its own
`arcCorePluginVersion`. Load each domain's packaged descriptor in tests so
new commands and their permissions are checked during startup.
Use `-ParcCoreDir=/absolute/path/to/arc-core` only when a task intentionally
tests coordinated local core changes through explicit composite substitution.
