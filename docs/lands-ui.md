# Lands settlement dialogs

`/mm` → «Приваты», `/privat` and `/arc lands` open the same native Paper dialog.
The home screen uses two 202-pixel columns. «Мои поселения» and «Действия»
each have two adjacent click targets that toggle the same section. Odd rows end
in a decorative night village with no action. Without a settlement, the player
sees creation and the other available actions immediately. A settlement's tooltip
includes the full name and owner when the owner cannot fit beside the name.
Opening a card preserves the existing edit land. «Выбрать для расширения»
changes it. Only the home screen offers a claim block. Admin actions come last.

Settlement cards use the five existing Lands levels for the skyline. The public
card uses a 288×104 image, the management card uses 144×52. Both sizes use
the same textures in the `arc:lands_panorama` font. Region pages stay compact.
The owner can set or clear a public, 36-character motto under «Управление» →
«Девиз». The admin edit path also requires the ordinary land settings permission.
The entry greeting stays separate. Mottos follow the land ULID across renames
and are updated with a conditional write to the shared Redis hash. The other
backend picks up changes on its next 20-second refresh.

«Все функции Lands» opens the player tools. The first button opens the original
Lands main menu. Other entries cover the directory, preferences, invitations,
settlement settings, claims, members, timed trust, chat, bans, borders, travel,
rentals, nations and wars. Entries depend on the player's permissions and current
state. Native commands run as the player. The plugin retains its own checks,
prompts and charges. Administrator commands are outside this catalog.

The guide compacts adjacent frame glyphs before sending each page. The earlier
400-pixel frame had 81 sibling components for each edge. Only 64 arrived on
the client, losing the right corners. Check both edges on all five pages.

Holding an ARC claim block or a previously issued native Lands block inside a land you own or belong to shows a
personal six-button world menu: add a player, members, rules, territory, settings
and overview. Left and right click select the actual visible control without
Shift; clicks outside the panel keep the existing reusable claim-block behavior.
The menu belongs to `ClaimBlockTool`/`LandsUiModule`, independently of onboarding
and its world list. The old onboarding label is hidden while this menu is visible.
Names are literal components. Each click re-resolves the current land and membership,
then the existing dialog gateway rechecks membership and each native permission;
opening a page does not change Lands' selected edit land or mutate membership.
Text is configured under `text.panel-*` in `modules/lands-ui.yml`.
Shift+F and the global menu’s «Приват под ногами» entry open the same current-land
screen, also used by the panel’s overview action. Members see the same canonical
card as the settlement-list entry for the same land and area, with the same body
and permission-filtered button order. Direct management shortcuts retain native
member permissions. Neither entry selects a different Lands edit land or grants
administrative access. Foreign-land inspection remains read-only.
The close panel uses Builder’s button size, spacing, title scale and hover style.
While aiming at it, the onboarding boundary guide loses its glow; its geometry
remains visible. The glow restores on looking away.

`ClaimLandMenu` owns only the fixed world layout and per-viewer visuals;
`PaperPacketDisplays` owns shared transport, budget, received chunks and cleanup.
Head turns and crouching in place leave the menu stationary for aiming. Movement
uses short interpolation with obstacle checks, bounded upward/sideways detours
and closer placement down to 0.35 blocks when necessary; controls behind blocks
or beyond reach cannot be clicked. Expected blocked placements retry on the next
tick; unexpected renderer failures back off briefly and recover without reconnecting.
Item removal, leaving the land, teleport, world change, death, quit, reload and
shutdown remove the panel. Visual/native-client acceptance is separate from
focused geometry and dialog-routing tests.

`LandsManagementMenus` provides these pages:

- Overview: head, viewer role, selected region, chunks and online member count.
  The balance and chunk limit are shown in member/admin management, not public inspection.
  The settlement card ends with «Управление», followed by the admin entry when permitted.
  Actions without the required permission are omitted. In the two-column layout,
  «Добавить игрока» sits to the right of «Участники» when invitations are allowed.
- Members: paginated list, online status, actual regional role, player cards,
  invitations, permitted role assignments and removal confirmation.
  Invite suggestions include the network online-player list and paginate all
  eligible names. Candidate buttons show just the nickname. `limits.max-listed-players` is the page size (12 by default).
  Self, existing area members and duplicate UUIDs are filtered before paging.
  Manual nickname entry remains available on every page.
- Rules: the viewer's permissions; role-specific flags for building, containers,
  doors, trapdoors, mechanisms, animals and villagers; natural flags for
  TNT, fire spread and creature spawning.
- Territory covers home placement, current-chunk claim/unclaim and the
  claim-block expansion guide. The separate «Чанки и выделение» page handles
  selection, height, radius, expansion, fill, automatic modes and merge.
- «Роли» offers creation in the native Lands role list. Choose «Создать роль»
  there to enter a name. Assign roles either from the list or a member card.
  Assignment checks the original role, destination role and exact area ID again.
- «Регионы» opens the area list. «Создать регион» selects that land and equips
  the region tool. Left and right clicks set opposite corners in either order.
  Hold Shift to target air. Create or reset the selection from the personal panel.
  Opening a subarea preserves its own history entry and membership scope.
- Settings: rename, Lands' entry/title message,
  leaving, ownership-transfer proposal and deletion.
- Admin: explicit mode for a settlement, with search by land name or
  head/member nickname. It requires `lands.admin.command.edit`; each operation
  still requires its specific native authority.

Role and natural rules are scoped to the resolved area. Current-land entries
preserve the actual area under the viewer when resolving member access; the
settlement-list entry starts with the main area. Losing membership makes the
member lookup fail rather than falling back to broader authority. The explicit
admin button remains available to authorized viewers; simply opening a card never
enters admin mode.

The root's «Получить блок привата» reports duplicate items, full inventory and
unavailable issuance. The expansion guide links back to the root. Opening a
card or guide never gives the player an item.
Native boundary rendering and the held-block grid/wall guide remain unchanged.

The menu, `/arc claimblock give` and kits using that command share `ClaimBlockItem`.
New grass-block tools carry only `arc:claim_block`, `arc:claim_block_radius` and
`arc:claim_block_owner` metadata, so Lands does not recognize them as consumable
claim items. `ClaimBlockIdentity` still accepts the previously supported native
`lands:type=CLAIM_BLOCK` plus radius format. Claims retain the public Lands
`Selection.claim` path and its permission and limit checks. Item name and lore
use `text.claim-block-*` in `modules/lands-ui.yml`.

The plot review records the selected land, world, chunk, selection and native
mode. Radius and selection operations snapshot up to 1024 chunks per review.
Unclaim refuses mixed ownership. Native auto-unclaim can affect every eligible
settlement along the path and its confirmation warns about that scope.
Unknown native toggle states hide the affected controls. The contextual GUI
bridge accepts Lands 8.9.6 and 9.4.0. The standard Lands menu remains
accessible through «Все функции Lands».

Targets use Lands ULIDs, not rendered names. The gateway re-resolves land, area,
role, membership and permissions for every mutation. Current-location inspection
expires when the viewer leaves the land. Natural-flag clicks compare the displayed state
before toggling; stale clicks refresh the screen instead. Unclaim confirmation
binds the exact world/chunk, rejects an active selection and checks the location
again. Deletion and transfer bind the owner snapshot and require typed land-name
confirmation in the dialog. Lands ownership transfer remains an offer that the
recipient must accept.

Lands still validates native commands, limits, fees and membership. ARC waits for
the result before reporting a completed action. The role editor uses the native
flag allowlist, holder checks, role priority, owner and tenant rules, and the
cancellable event. Unknown versions and mismatched signatures disable the
affected controls. Missing price information also blocks expansion confirmation.
Natural-flag edits preserve native actor permission, toggle permission, display,
subarea/war restrictions and persistence rules.
No console command or administrator impersonation is used.

Visible text lives in `modules/lands-ui.yml`. Player/land/role names are inserted
as plain Adventure components, not parsed as MiniMessage. Kotlin owns typed
actions; configuration cannot execute arbitrary commands. The module starts
only when Lands is enabled and closes through ARC's normal module lifecycle.

## Compatibility checks

`LandsNativeVersion` maps each audited runtime to its own role, player lookup,
selection and pricing methods. The two JARs were checked by SHA-256.

| Lands | SHA-256 |
|---|---|
| 8.9.6 | `b0057ed700bda1ed190beb4b7d8e38ead8f2c4221999d8021f1445947ad273ca` |
| 9.4.0 | `0b2346ce172905baeb7839804f3284c64a301d2181f674e2fa2ac242fc48e99d` |

Run `./gradlew :test --tests 'ru.arc.landsui.*' -PlandsJar=/path/to/Lands.jar`
against each original JAR. The compatibility suite reads the embedded version.
Use the normal public API dependency to build the distribution. Test the same
distribution against both servers. The territory overview visits a bounded
window first and uses the claimed home next. Only an unanchored remote view
requires the world's chunk snapshot from `Container.getChunks()`.

AdvancedEnchantments 9.24.15 and 9.25.1 invoke a removed Lands block permission
method. With Lands 9.4.0, ARC registers the replacement in the AE protection
registry for both versions, including a rollback of AE alone. The bridge denies
effects when the installed Lands plugin is disabled. Normal PvP, area and
other plugin checks remain in effect when Lands is enabled. Test the land owner
and an unrelated player on a claimed chunk in both Creative and Survival.
Verify that only the owner can break it.

Stop both backends before switching the shared Lands database to 9.x. Take
a consistent database backup and copies of both Lands directories. Ensure
the two level definitions match. Check the migration, translated messages,
levels, expiry policy and protection checks before admitting players. If
an upgrade has already changed storage, restore data, configs and JARs as
one set with both backends down. A file-only rollback is insufficient.

## Command entrypoints and guidance (2026-10-28)

`ClaimMenuCommandListener` uses `LandsUiCommandRoute` to route `/trust`, `/untrust`,
`/lands`, `/land`, their `lands:` namespace, and incomplete member actions into
ARC dialogs. Menu paths such as `/lands member menu`, `/lands area AREA menu`,
`/lands menu land roles`, `options`, `claims`, and `areas` reuse the same screens.
`/lands invites` and `/lands menu personal invites` use the native dialog inbox. A nonempty inbox also appears in the root utility
controls. Responses revalidate the invitation snapshot and use the native command
preflight for bans, limits and trust-owner policy; a dispatched request is not
reported as completed membership or ownership change.
Explicit action arguments remain Lands commands; unrelated namespaces, storage
inventories, administrative commands and unrelated Lands modules are preserved.

`LandsUiManagementService.commandContext` resolves the configured edit-by-location
policy or the existing edit land, then the exact requested area. Opening a page
never selects another land. A missing/revoked target returns to the root; it cannot
fall back to another settlement. Equipping the region tool explicitly selects
its target land. While a new settlement is being created, the active dialog
waits for a matching new land owned by the viewer. Dismissing it cancels
automatic navigation.

The root and its guides explain the next menu action instead of listing a command
manual. Regular announcement defaults and HelpCenter guidance use verified menu
entrypoints. Runtime copies preserve per-node presentation and the single Spawn
announcement producer; Survival continues receiving the network rotation.

Run the source checks against both unmodified JARs listed above.
Focused checks include `LandsUiCommandRouteTest`, `LandsUiCommandMenusTest`,
`LandsUiInvitationsTest`, the existing Lands UI tests, `DenizenReplacementSubCommandsTest`,
`HelpCenterConfigTest` and `AnnounceManagerReloadTest`. Source tests, config/JAR
delivery, JVM activation and observation in a real Minecraft client remain
separate evidence.


Economic scope: this change preserves native prices, claim limits, membership
limits, fees and rewards. Direct before/after delta is zero Vault, zero premium
tokens, zero EliteMobs crystals and zero new item/XP rewards. Faster access can
change use of existing actions; that usage effect was not measured. The unrelated
EconomyShopGUI SELL-to-contract transition is unchanged. The book-application
help fallback now describes the existing `EliteEnchantingController.applyDirect`
path; no payment logic was changed.
