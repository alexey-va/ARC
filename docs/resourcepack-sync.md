# ItemsAdder resource pack publication

ARC listens for `ItemsAdderPackCompressedEvent`, extracts
the publisher, Python optimizer and pinned vanilla texture catalogue from the
plugin JAR to `plugins/ARC/scripts/`, and runs the publisher asynchronously.

ItemsAdder emits the event before it replaces `output/generated.zip`. ARC
records the current file attributes and checks every 20 ticks for a changed
file that stays stable for two consecutive checks. Repeated events share one
timer and renew the 120-check limit. A timeout skips publication.

Only one publisher runs at a time. Events during a run request one more check,
even if the script fails. The check compares the latest ZIP with the stable
file that started the previous run. A replacement already on disk can therefore
publish without another compression. If the ZIP being published was already
present at the latest event, ARC keeps a check for the replacement still due.
An unchanged ZIP never triggers a retry.

ARC allows the script 30 minutes, including output capture, uploads, proxy
acknowledgement and mirror reloads. On timeout or interruption it requests
shutdown of the script and its descendants, then force-stops survivors after
15 seconds. Further interruptions leave that cleanup window intact. Check
the publication log, S3 objects and mirror state before a manual retry.
Termination cannot undo completed writes.

All publication settings are read from
`plugins/ARC/modules/resourcepack-sync.yml` and passed to the script as process
environment variables. No external `.env` file is used.

The public bundled default keeps credential fields empty. Real bucket-scoped
credentials belong only in the private server configuration.

The script uploads:

- `RusCraftingResource.zip` — universal pack, retaining compatibility overlays;
- `RusCraftingResource-{1.21.11,26.1,26.2,26.3}.zip` — one current optimized
  pack for each explicitly supported client protocol;
- `RusCraftingResource.zip.sha256` — checksums of the entire current set, used
  to skip unchanged publications. The first line remains the universal checksum.

These are fixed current object keys, not dated archives. A changed variant
invalidates the set even when the universal ZIP is unchanged. All variants are
built and checked before the first upload. All ZIP uploads finish before the
proxy hash-refresh notification; the checksum manifest is committed only after
the acknowledgement. Interrupted publication therefore remains retryable.
Separate S3 objects are not a cross-object atomic transaction: a later failed
upload does not roll back objects already replaced. Retry republishes the whole
set; do not treat the old checksum manifest as proof of object consistency.
An unchanged set skips uploads only after every object passes a size and
SHA-256 metadata check. The CLI may expose the digest as either `Sha256`
or `sha256`. Missing or replaced objects trigger a repair upload.

## Content optimization and client selection

`resourcepack_variants.py` resolves the active overlays in their original
priority order into one effective resource layer for each selected format. It
preserves the effective asset bytes and metadata, and rewrites owned atlas
directory sources to explicit `single` texture references. Exact adjacent
repeated source blocks are collapsed; empty directory results disappear from
the specialized files. Unknown atlas source types are preserved. Texture
resolution and model geometry are not reduced.

After directory expansion, the specialized blocks atlas omits unused vanilla
`gui/` and `entity/` sprites accidentally imported by broad directory sources.
The exact official blocks declarations of all four pinned clients preserve
`entity/conduit/`, `entity/bell/bell_body` and the enchanting-table book
(`entity/enchanting_table_book` in 1.21.11, under `entity/enchantment/` in 26.x).
Other vanilla GUI/entity textures use separate atlases or standalone textures;
for example, the title panorama is loaded directly through a cube-map texture.
The pass additionally retains explicit single sources/aliases, every pack PNG
replacement and IDs referenced by effective non-atlas JSON keys or values
(including unqualified IDs, `textures/` prefixes and `.png` suffixes).
Unsupported atlas sources or an unparseable consumer disable this omission.
A sprite-map check permits only the proved-unused removals. This omission leaves
custom namespaces, image files, models and the items atlas unchanged. The manifest records
`unusedVanillaBlockSourcesRemoved`. The universal archive retains its original
imports in the base pack and every ItemsAdder overlay.
When updating the pinned client catalogue, recheck its official blocks atlas
declaration before extending this rule to that client.

### Minecraft 26.4 and 26.4.1

These clients share resource format **104.0**. The official 26.4 client
(`4c2bf9e253762186ec9d85a4583ace96caa2a82e`) and the 26.4.1 client recorded
in the catalogue have identical lists of 4,010 PNG paths and identical vanilla
block, item and GUI atlas definitions. The latter inventory is used for one
additional layer in the universal ZIP. The five object keys and six Velocity
routes stay the same. Both format bounds are exactly `[104, 0]`.

The layer `arc_format_104` overrides only `minecraft:atlases/blocks.json`.
Resolve the original layers first. Preserve native block resources, explicit
references, pack replacements and directly used textures. Omit unused vanilla
GUI and entity directory imports, proven item-only aliases and identical
ItemsAdder scroll sprites used by generated item models in the items atlas.
References from block models, conflicting aliases or unknown atlas source
types prevent the corresponding removal. The manifest records the counts
under `stats.format104`. This atlas override affects only format 104.0.

When checking a release, read the *effective* atlas through the client's
ResourceManager. Compare retained sprite IDs, frame data, animation and pixels
and test the scroll controls in GUI context, including fast and standard
offsets and the previous, next, back, get and search buttons. Check one older
format as well. A smaller download alone does not demonstrate lower atlas use.

### Universal pack from format 63

After preparing the 104.0 atlas, the publisher checks the first four ItemsAdder
overlays in order. With the known ranges and disjoint assets it copies
`ia_overlay_1_21_2_plus` and `ia_overlay_1_21_4_plus` into
`ia_overlay_1_21_6_plus`. The two source layers now end at format 62 in both
`formats` and `max_format`. Their original files stay in the ZIP. Clients from
format 63 open two fewer resource layers, while older clients see the same
assets and layer order. The intervening 1.21.4–5 layer ends at format 55.
Pack filters, changed layouts or colliding paths prevent this step.

The combined layer can also supply grouped `minecraft:default` and
`minecraft:uniform` fonts and their new sheets. The publisher checks all
overlays for font or bitmap overrides and every atlas source for possible
imports of those sheets. Unknown definitions, overrides and sheet conflicts
skip the font copy independently. Already grouped fonts need no extra files.
The base fonts, original PNGs and other layers are retained byte-for-byte.
`stats.format63Plus` reports the number of assets copied and any font
optimization counts. The universal layer totals count declared directories,
including those retained for legacy clients.

### Specialized packs

The four specialized packs start from the original input, independently of
the universal optimizations. The publisher calls bundled `resourcepack_fonts.py`
for each catalogued client variant. It groups compatible single-glyph bitmap
providers in `minecraft:default` and `minecraft:uniform` into content-addressed
sheets. The transformation runs **after** overlay resolution and atlas-directory
expansion, so the new font sheets are not accidentally included in block or item
atlases. No operator command or post-generation patch is required: every
subsequent ItemsAdder generation runs the font transformation again.

The optimizer copies each complete original RGBA cell, including transparent
margins and hidden RGB, without resampling, alpha blending or drawing. It keeps
codepoints, cell dimensions, height, ascent, filters and provider precedence.
References, space providers, external textures and unsupported definitions remain
unchanged barriers. Generated sheets are reused between identical fonts.
For catalogued clients, the publisher omits a Warhammer sticker PNG once its
cell has been copied into a sheet, all atlas directories have been resolved,
and no remaining resource declaration or texture metadata needs the original
path. It records the count in `warhammerOriginalTexturesRemoved`.
When Warhammer is paused, neither the originals nor the sticker sheet should be present.
The four resolved variants can also drop source PNGs from a reviewed list of
font directories after both default and uniform sheets pass the cell checks.
The optimizer keeps PNGs with animation metadata or other JSON references,
including atlas registrations and references to their merged paths.
It reports `fontSourceCopiesRemoved` and `fontSourceBytesRemoved`.
The latter is the total source PNG byte count before ZIP compression.
The universal archive retains the base definitions and PNGs alongside the
format 63+ copies described above.

After font processing, the publisher consolidates reviewed private model and
texture namespaces under `arc` in the four client variants. This reduces the
number of resource namespaces the client must scan. The universal ZIP keeps
its original paths. The original namespace is a directory in each new path,
for example `heads:item/one` becomes `arc:merged/heads/item/one` for a model.
PNG bytes and animation metadata travel together. The pass updates model
references, bitmap font paths and atlas resources, retaining sprite IDs and
checking the resolved sprite map. It records `mergedNamespaces` in variant
statistics. Public item IDs and the paths used by ArcEvents validators remain
stable.

Only add a namespace to `MERGEABLE_NAMESPACES` after checking external
consumers as well as pack references. A new asset type, an unknown reference
or a destination collision keeps that namespace in place. Pack filters,
unreadable JSON or an unsupported atlas disable consolidation for the variant.

After consolidation, the four specialized packs can omit duplicate block
sprites under `freeminecraftmodels:entity/` and `elitemobs:items/`. The PNG
must exist in the pack and resolve through an `ia:*` sprite in the items atlas.
An item definition must select a model that uses the alias in its texture
table. The check follows direct models, conditions, select cases, range
entries and fallbacks. An unused model alone cannot qualify a texture.

The optimizer keeps the block sprite if its original ID appears in a key or
value of any non-atlas JSON or metadata document. It checks texture paths
with and without `textures/` and `.png`. Conflicting declarations, pack filters,
unreadable consumers and unresolved atlases prevent unsafe removals.
Only identity registrations in `assets/minecraft/atlases/blocks.json` are
removed. This pass verifies every remaining block sprite mapping and leaves
the PNGs, animation metadata and universal pack intact.
`unusedItemAliasBlockSpritesRemoved` counts distinct sprites and
`unusedItemAliasBlockSourcesRemoved` counts their source entries, including
repeats. Recheck external consumers before extending either prefix.

The items atlas also receives a narrow filter for the nine animated
`arc:item/merged/origin_gate_portals/portal_{astral,origin,void}_{big,middle,small}`
textures. Vanilla discovers these PNGs through its `item/` directory.
The filter runs before the pack's explicit sources, keeping all nine
model-selected `ia:*` aliases and their original animation metadata.
The whole group stays unchanged if any PNG, animation or active alias is
missing, a model or another consumer uses an original ID, the pack declares
that sprite explicitly, or the items atlas has filters or conflicting entries.
The optimizer checks the remaining item map and records either nine or zero
in `unusedPortalItemSpritesRemoved`. Recheck vanilla's item directory when
adding a client to the catalogue.

Pillow is the image-decoder dependency, declared in the bundled
`resourcepack-requirements.txt` (`>=9.0.1,<13`, tested with production 9.0.1 and
local 12.3.0). A missing or unsupported runtime fails variant generation before
uploads. Install the declared requirements when provisioning a new publisher.
The variant manifest records provider counts, merged groups, new sheets and
skip reasons. An undecodable source provider is retained; a generated-cell
validation mismatch aborts the publication. Two fresh builds and a repeated
optimization must reproduce their contents.

The equivalence boundary is the effective vanilla-plus-RusCrafting stack. A
higher-priority third-party pack that overrides only an original bitmap resource
cannot automatically override its copied cell in a generated sheet. Such a pack
must target the generated font definition or sheet. External vanilla references
are deliberately not copied, so each supported client retains its own fallback
assets and glyphs.

`resourcepack_clients.json` records the four separate protocols 774/775/776/777
and resource formats 75.0/84.0/88.0/97.1, plus the 779 inventory used for
the 104.0 overlay only. Its texture IDs come from the corresponding official
client JARs; each entry retains the download URL and verified client SHA-1.
Updating a client requires regenerating its inventory from that exact client,
checking the version/protocol/format in `version.json`, and updating the proxy
thresholds together. The publisher needs no Minecraft download at runtime.

Each atlas rewrite verifies its resulting sprite-ID-to-resource mapping for
the selected vanilla client plus the effective server pack. Lower vanilla atlas
definitions remain active. Client-added textures that relied on our broad
directory sources are outside this explicit inventory; packs supplying their
own atlas declarations still use the normal resource-pack priority rules.
Keep unknown clients on the universal fallback instead of reusing a frozen
catalogue for a newer protocol.

VelocityResourcepacks build 667 natively supports a flat ordered `variants`
list under `packs.global`, with the shared permission gate on that parent.
The parent must not also have `url`/`hash`. Child entries have individual URLs,
SHA-1 hashes and stable UUIDs; numeric `version` is a minimum protocol, not a
Minecraft version string. Selection order is:

| Minimum protocol | ZIP |
|---|---|
| 778 | universal (future clients) |
| 777 | 26.3 |
| 776 | 26.2 |
| 775 | 26.1 |
| 774 | 1.21.11 |
| 0 | universal (older clients) |

`vrp reload` activates configuration for normal subsequent selection without
resending to online players. `vrp reload resend` additionally forces current
players to reconsider their pack. The existing `generatehashes` notification
updates and persists hashes for each direct variant; do not nest variants.

For an isolated publisher diagnostic, `RP_VARIANTS_ENABLED=0` retains the
single-ZIP path. Production defaults to building the full set. Run the focused
checks with `python3 -m unittest discover -s src/test/python -v` and the existing
`ItemsAdderHookTest` Gradle test.

On the production spawn node it also treats spawn ItemsAdder as the only
content authority. A completed `iazip` stages and checksum-verifies exact copies
of `contents/` and seven root `storage/*_cache.yml` ID metadata files, publishes
the shared client ZIP, then replaces those paths on each configured sibling
runtime and sends `iareload` to its tmux console. The shared metadata is limited
to `custom_fires_ids_cache.yml`, `font_images_unicode_cache.yml`,
`items_ids_cache.yml`, `real_blocks_ids_cache.yml`,
`real_blocks_note_ids_cache.yml`, `real_transparent_blocks_ids_cache.yml`, and
`real_wire_ids_cache.yml`. Destination-local players, mobs, disposable caches,
and other storage files remain untouched; source-local state is never copied.
The script waits for ItemsAdder's
`Reload completed.` log marker, verifies `contents/` byte-for-byte, and verifies
the active cache mappings semantically because ItemsAdder may reorder YAML
entries while loading them. Empty YAML and an empty mapping both represent no
assigned IDs. A changed key or value still fails the publication. Previous
contents and ID files are retained below the repository-ignored
`.mc-ops/itemsadder-mirror/<target-directory>/` root;
`survival-mirror.backup-keep` controls retention separately for each target.
Replacement failures restore that target's previous paths. Reload failures
retain the backup and stop without rolling back native writes made by ItemsAdder.

The mirror is disabled by default and enabled only in the private spawn
`resourcepack-sync.yml`. Optional `survival-mirror.targets` entries use
`directory=session` strings, for example `classic_survival=survival` and
`parkour=parkour`. The complete list is passed as newline-separated
`IA_MIRROR_TARGETS`. An absent or empty list retains the legacy
`target-server-dir` / `target-tmux-session` pair. Every target is validated and
staged before activating the first one. Directory and session names are
strictly bounded, duplicate directories or sessions are rejected, targets must
remain below the same network root, and a directory lock rejects concurrent
mirror attempts.

For a first consumer installation, the same script supports `IA_MIRROR_ONLY=1`
with `IA_MIRROR_ENABLED=1`, `RP_SOURCE` pointing into the canonical spawn
ItemsAdder `output/` directory, and `IA_MIRROR_TARGETS` limited to the new
consumer. This mode seeds `contents/` and the seven ID files without generating
or reading a ZIP, AWS credentials or uploads, Redis notifications, or `iareload`.
The destination server and its `plugins/` directory must already exist; its
ItemsAdder directory and mirrored paths may be absent. Normal publication
continues to require installed target paths, tmux sessions and server logs.

After the complete ZIP set upload succeeds, the script publishes a versioned event
containing the SHA-256 of the complete checksum manifest and a random request ID to
`arc.resourcepack.published` through the existing Redis connection. ProxyARC
accepts that event only from the Paper server identities and runs the fixed
VelocityResourcePacks `generatehashes` command.
The complete-set fingerprint changes for a variant-only publication even when
the universal archive is unchanged, so ProxyARC's successful-publication
deduplication cannot suppress its refresh. The existing `v1` wire format and
opaque SHA-256/ACK contract remain compatible with the running proxy.
Each request has a random ID; the script waits up to 30 seconds for ProxyARC to
acknowledge successful command dispatch in the fixed Redis field for the
originating Paper server. Only the latest acknowledgement is retained for each
allowed server, so interrupted uploads cannot grow Redis state. The manifest is
written only after that acknowledgement, so a missing proxy listener or
rejected command remains retryable instead of recording a completed publication
with a stale Velocity hash. Set
`publish-notification.enabled: false` only for an intentionally standalone
environment.
Acknowledgement proves command dispatch; after the asynchronous hash generation,
read back every configured variant SHA-1 and compare it with its public ZIP.

Before hashing or uploading, the script validates that the archive has exactly
one root `pack.mcmeta`. It normalizes ItemsAdder 4.0.17 metadata into the exact
Minecraft 1.21.11 layout: `supported_formats` moves from the JSON root into the
`pack` object as the legacy `[min, 64]` segment, while missing `pack.min_format`
and `pack.max_format` retain the complete declared range. It also removes the
single blanket `entity/` directory source that ItemsAdder adds to the modern
blocks atlas; Minecraft already owns those vanilla textures in dedicated entity
atlases, and loading them twice produces hundreds of duplicate-sprite warnings.
These are staging-only compatibility fixes; `output/generated.zip` is not
modified. The ZIP is integrity-checked before publication. Already-correct
metadata and atlas content are left byte-identical.

The hook passes the current ItemsAdder instance's `output/generated.zip` as
`RP_SOURCE`. Production pack generation and publication run on spawn only;
survival consumes the mirrored registry and the same published pack.
