# Claim block guidance

`OnboardingModule` owns the transient `ClaimBlockGuide`. It runs when
`claim-guide.enabled` is enabled, in the configured onboarding worlds, and
with the Lands plugin enabled. The general onboarding `enabled` flag controls
outcome hints independently. All visible guide text lives in
`modules/onboarding.yml` under `claim-guide.text`.

Holding a native Lands claim block in either hand starts a personal guide:

On owned or member land, the independent Lands UI tool now provides a six-action personal
world menu and suppresses the old placement label. This menu also works when
onboarding is disabled; its lifecycle and settings are documented in
[Lands UI](lands-ui.md). Outside eligible land the placement guidance below
remains active. Looking at the close panel suppresses grid and post glow and pauses sparks.
The boundary stays visible. A member land uses the
protected-area hint rather than «Здесь уже занято».

- The ray-traced placement block (including the clicked face and replaceable
  blocks) determines the claim target when available; otherwise the player's
  current chunk determines it. The thin chunk highlight is independent of this target.
- The hologram appears four blocks ahead of the eyes immediately, follows the
  gaze every tick with two-tick client interpolation, and names the selected
  land when expanding. Land names are inserted as literal text.
- The default `claim-guide.grid-mode: NEARBY_GRID` shows a 3 × 3 lattice.
  The four edges of the chunk under the player are brighter and wider. The
  remaining twenty edges are thin and have no glow. `CURRENT_CHUNK` keeps
  only the centre. Both modes support personal colour, height and snapping.
- Only a real perimeter replaces a grid line. A shared edge with a stranger
  is red. Within a settlement the neutral grid remains visible. Setting
  `claim-guide.land-walls-enabled: false` keeps coloured ground strokes only.
- Walls cover the chunks Paper has sent to this player. The item radius
  controls the placement footprint independently. Changing it cannot expand
  the lattice or truncate a nearby land.
- Own and trusted land uses a translucent mint wall with a pulsing diamond
  and occasional rising sparks. Other land uses coral hatching and a minus
  sign. Only real turns get a jewel, including when viewed from within.
  At a distance the tinted wall retains two heavier rails and simpler corners.
- If Lands is enabled but `LandsIntegration.getWorld(world)` returns `null`,
  the guide remains visible and displays `В этом мире приват недоступен` ahead
  of the player. It skips claim/selected-land queries in that world; the neutral
  chunk highlight never implies that claiming is allowed. The existing Lands
  UI menu hint remains available. A missing/disabled Lands plugin still prevents
  the guide from being attached at all.
- Only `ChunkPostClaimEvent` produces successful protection feedback. A batch
  of radius claims shares a confirmation; separate targets reset confirmations.
  The final consumed block retains the result for five seconds.
- Removing the held item, death, world change, quit, reload and shutdown clean
  up displays. Grid and text changes add no titles, action bars or chat messages.
- Grid and text cleanup runs even if the optional HUD provider fails. A failed
  provider is reported once and skipped until replacement; the guide uses its
  native text fallback. Replacing a provider releases the previous instance.

The guide is read-only: Lands remains responsible for permissions, placement,
claims, region selection, limits and all monetary effects. A chunk highlight
does not bypass other placement restrictions. `/unclaim`
removes the current chunk, not the whole settlement.

## Compatibility evidence, 2026-09-09

The active survival artifact was read and inspected without mutation:

- Lands 8.4.3, `/home/freedeeml/McFine/classic_survival/plugins/Lands-8.4.3.jar`
- SHA-256 `fd8811180222302dd9f384e9443974ed0b3573496e6342c03e9a1ffee3afc16a`
- Native PDC: `lands:type` STRING `CLAIM_BLOCK`, `lands:radius` INTEGER.
- `getLandByUnloadedChunk`, `getLandPlayer`, `getEditLand(false)` and the
  post-claim event are available. No world/chunk loads are requested for borders.
- The artifact descriptor registers `/unclaim` directly.
- The tracked CMI starter kit grants radius-zero claim blocks explicitly;
  radius one is supported too and covers 3 × 3 chunks.

## Rendering and lifetime

The grid, optional posts and walls use viewer-private `PaperPacketDisplays`
handles. New wall sections share the native work queue. A height change moves
existing handles without rebuilding their transforms. Each span or bend has stable keys. Wall panels are vanilla fixed
TextDisplay backgrounds with one blank space. Their anchors sit inside a
received land chunk, with the transformation preserving the exact edge.
The placement label retains its native fallback when the HUD is unavailable.

Item radii 0–4 are recognized (at most 81 target chunks). The personal lattice
radius defaults to one chunk and can range from one to five. While the guide
is active the placement state refreshes every five ticks. The land map refreshes
every ten ticks, on chunk crossings and after successful claims. Unsent neighbours along
a perimeter are checked in Lands' index to avoid drawing a false wall across a
larger settlement. The guide never asks for a chunk load or samples terrain height.

The wall is 3.10 blocks high. Details are visible within 24 blocks of the
corresponding edge or corner. The diamond expands and contracts by 7% over
two seconds using client interpolation. At most one nearby friendly corner
emits a spark per twelve ticks. The full guide is removed when its session ends.

Legacy material-only claim items and special radii above four do not activate
this preview. Ordinary renamed blocks never activate it. This avoids presenting
an incorrect area for items without a supported native radius contract.

Focused checks: `ClaimBlockGuideTest` covers the scheduled unavailable-world
guide and item-removal cleanup; `ClaimGuideGeometryTest` covers both grid modes,
negative and positive coordinates, shared boundaries and distant claims.
`ClaimWallArtTest` verifies orientation, dimensions and pulse geometry.
`ClaimBlockIdentityTest`, `ClaimGuideDisplayTest` and `OnboardingConfigTest`
cover item identity, display movement and configuration. A package check does not establish actual
client appearance; an in-game visual check must be reported separately.
