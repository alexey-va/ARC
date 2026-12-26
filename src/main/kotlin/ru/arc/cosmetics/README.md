# Native wardrobe

`HelpCenterCosmeticsController` is a child of the existing HelpCenter flow.
Core owns native history, dispatch and the single footer. The production
gateways are created by `HelpCenterModule` and closed with its controller.

Open the wardrobe from the main menu, `/menu гардероб` or `/arc help cosmetics`.
The collection counts visible cosmetics, standard public previews and distinct
particle presets. Backpack designs have their own chooser and require a worn
pack. A preview never gives the player a copy of the item.

`arc.wardrobe.starter` is a Bukkit default with twelve exact child permissions
(visibility and wear for six accessories). The six ARC starter effects use the same permission. No wildcard, inventory
wing, rank, certificate or editor permissions are included. A theme uses
the available accessories, a single preset and, when worn, the pack design and
position. Switching themes replaces starter accessories. The confirmation shows
which other items will come off. Real inventory items stay in their slots.

Three LuckPerms metadata values, `arc-wardrobe-look-1` through `-3`, store
versioned recipes. Each includes the selected cosmetic IDs, the canonical
particle preset and optional pack settings. Only an exact, loadable preset or
empty effect selection can be saved. Applying a slot rechecks access, the
individual pack and current selection around asynchronous provider writes.
The slots travel with the account. CosmeticsCore still owns per-server equipped
state. Confirming one provider cannot guarantee an atomic cross-provider write.

`arc-wardrobe-visibility` controls the viewer's own and other players' worn
packs, including the rope and passenger views. The default hides the owner's
own model. Both /arc backpack → Settings and Wardrobe → Visibility write the
same verified pair: own, both, others or shown. Existing explicit values still
work. Large wings suppress the back mount. The inventory, hotkeys and placed
models stay available. Retired cosmetic backpacks can only be removed. Their
definitions stay installed so old profiles still load and can be cleaned up.

CosmeticsCore 1.3.17 uses its documented permissions, commands and PlaceholderAPI
contract. ARC has no paid-JAR dependency and does not inspect private classes.

- [Permissions](https://cosmeticscore.devs.beer/permissions): actor menu permission,
  per-ID visibility and wear entitlement.
- [Commands](https://cosmeticscore.devs.beer/commands): console
  `cosmetics <player> add|remove <id>`. This version has been verified without
  the optional `silent` argument.
- [PAPI](https://cosmeticscore.devs.beer/compatibility-with-other-plugins/compatible/placeholderapi):
  strict Boolean equipped state for every configured ID and category.
- [World configuration](https://cosmeticscore.devs.beer/settings): public world
  patterns. The installed public YAML also supplies names, types and category limits.

The catalog is captured at HelpCenter initialization/reload. When changing the
vendor's cosmetic definitions or limits, reload both owning configurations
together; a menu refresh rereads player state, not files. Unsupported definitions,
duplicate IDs or unresolved PAPI disable mutation. A category flag inconsistent
with the known equipped IDs also disables mutation. This does not claim discovery
of arbitrary additions through a private vendor API.

Before an add, ARC checks fresh actor entitlement, world and capacity. The three
item-backed wings additionally require their original item in storage inventory;
the gateway consumes no item and grants no permission. Removal remains possible after wear
entitlement is lost. The exact desired operation is captured by the card, so a
stale equip action cannot become a remove. Success requires a complete matching
post-action equipped set, including unchanged other cosmetics.
Selecting a hat replaces the previous hat in one click. On a failed addition
ARC attempts to restore the previous hat only if the expected slot is still
empty and the player still owns it. CosmeticsCore hides local helmet overrides
in Creative to protect inventory integrity. ARC mirrors the selected public
head model for its wearer as a private display passenger while standing or
crouching in Creative. It never writes to the helmet slot. The public model
does not include a provider-specific custom dye. In Survival, CosmeticsCore
continues to render the equipped hat. Personal looks and themes use the same
verified swap. A look containing only obsolete decorative packs cannot clear
the current selection.
Selecting one of ARC's three item-backed wings first removes only the other
members of that same enum, checking each removal before adding the selection.
Freed wing slots count toward capacity; other body cosmetics remain equipped.
An unconfirmed partial operation is shown from actual state, without a promised rollback.

ARC renders the nine wardrobe effects. A rank's existing effect and style
permissions or a certificate's permanent grant unlock each premium effect.
`arc-wardrobe-effect` and `arc-wardrobe-particles` hold the selection and
viewer switch independently. Existing rank permissions grant one, two,
three or five simultaneous effects in selection order. A lost permission
suppresses the effect without changing the saved list. Individual edits keep
temporarily unavailable effects. Saved looks still encode at most one effect.
The renderer rechecks entitlement, tracking,
vanish and audience limits. The legacy SQLite file is opened read-only once
off-thread on module start. Hidden viewers and recognized active groups are
fallbacks only until that preference is changed. The three historical custom
styles cannot be selected as new effects or copied to another account. Fixed
world decorations render separately and never enter the wardrobe collection. Keep the legacy directory and its
database for fallback and rollback.

Focused tests cover the gateway guards and actual Core native-history cycles.
`HelpCenterCosmeticsControllerTest` exports compiled screens under
`build/reports/cosmetics-dialog/` for offline rendering. These are source/layout
checks; live client appearance and provider behavior require separate acceptance.
