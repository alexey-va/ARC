# ArcAurora

First-party biome ambience for RusCrafting. The standalone Paper plugin sends
native particles and client-only item displays to individual viewers through
ArcCore. Bundled defaults use vanilla materials and need no resource pack or terrain
changes. Runtime profiles can reuse an existing custom item model.
The [build](build.gradle.kts) targets Java 25 and pins the Paper and ArcCore
dependencies. The standalone plugin requires ArcCore and PacketEvents at runtime.
The PacketEvents compile version comes from the repository's dependency catalog.

## Visual direction

The bundled configuration contains **25 ordinary particle profiles**, **three surface scenes**, and **37 sky variants**
sampled into up to **two retained world cells** on automatic nights and **nine** for explicit `treasure-hunt` events. The sky
preserves the accepted soft-lines palette: one familiar white wave, blue and
orange waves/curls, a green spark wave, three frequent meteor variants and one
rare held crystal. Three bubble-chamber-inspired tracks add an inward spiral,
a two-branch V and an incoming track that scatters into three different curves.
Six further finite effects add a converging magnetic lens, a travelling knot,
a two-colour opposing flyby, a weaving flock, a distinct kink and successive
light ripples. Three more gestures add a split-and-rejoin eye, a smooth slingshot
hairpin and one skipping head with three decreasing arches. These are artistic
interpretations, not a particle-physics simulation. No cube,
star or TOTEM ring is selected by the bundled night catalogue; those supported
shapes remain available to custom profiles.

The living-sky catalogue includes twelve particle scenes and a display pentagram.

| Profile | Shape | Signature action |
| --- | --- | --- |
| `light_knot` | `LIGHT_KNOT` | Two coloured ribbons weave, tighten and unravel |
| `reverse_lightning` | `REVERSE_LIGHTNING` | Branches converge, then one escaping drop carries the exit |
| `sky_coral` | `SKY_CORAL` | A branching crown grows, pulses and retracts |
| `moon_fan` | `MOON_FAN` | Curved ribs open, turn edge-on and reopen on the other side |
| `sky_stitch` | `SKY_STITCH` | An amber needle draws three stitches between silver edges and leaves a loose thread |
| `aurora_curtain` | `AURORA_CURTAIN` | A single fold travels across hanging mint threads and reveals a lilac lining |
| `sky_hourglass` | `SKY_HOURGLASS` | Sand drains through a bright glass waist and piles into the lower bulb |
| `dandelion_gust` | `DANDELION_GUST` | A bent stem releases parachute seeds into a gust |
| `kingfisher_dive` | `KINGFISHER_DIVE` | A blue bird folds its wings, dives and carries a mint-green fish |
| `stellar_prism` | `STELLAR_PRISM` | A white beam enters a triangular prism and splits into coloured rays |
| `ember_volcano` | `EMBER_VOLCANO` | An ember cone erupts and throws hot fragments overhead |
| `hatching_star` | `HATCHING_STAR` | A cool shell cracks open and releases a gold star |
| `infernal_pentagram` | `INFERNAL_PENTAGRAM` | A forged inverted star with glowing inlays and five seals assembles inside a segmented rim of vanilla item displays |

The twelve particle scenes deform over their complete lifetime. The worker caches at most 33 unit-size poses per shape/sample count,
shared across viewers within one runtime generation. Each scene has its own fixed
world pose. Main interpolates the current age and scans at most its configured
sample count, emitting at most twelve currently visible samples per visit under the
existing shared 36-request cap. By default at most two celestial scenes are retained
per viewer, leaving room for the existing sky catalogue. Sparse phases can emit one active tip every visit;
they do not duplicate that tip to fill the cap. Missed poses are never replayed.
Density fades control new emissions; already-sent particles keep native lifetimes.
Swept admission includes every interpolated pose and its depth, roll and scale.
Simultaneous legacy strokes and two celestial scenes still share the same cap;
rotating scene order can reduce an individual scene's effective refresh rate at
busy moments. An isolated preview does not establish maximum-concurrency density.

The `sky_lanterns` profile adds six slowly rising lanterns to `treasure-hunt`.
The separate `lanterns` preset previews that same procession with
`/arcaurora preview self lanterns`. At the bundled size they rise nine blocks and
follow three blocks of common wind over 600 ticks, starting at staggered times.
Their anchors remain world-fixed; their gentle sway does not follow the camera.
Initial height is 8–14 blocks above loaded terrain, admission distance is 12–72,
and item poses update every four ticks. The bundled limit is four display groups
(up to six parts per lantern group or 75 per pentagram), while celestial scenes retain their separate limit of two.
Automatic nights use two slots. Each rests for half a scene's duration after a
complete appearance. This gives one third of the previous four-slot rate for
equal lifetimes. Explicit events use nine slots without these pauses. Both
allow 36 requests per visit.
Admission distance only controls new groups. Approaching or flying through an
existing lantern group preserves its item identities and remaining flight;
terrain, unloaded chunks, viewer eligibility and normal expiry still retire it.

Lanterns have two world-cell selection shares among 36 other sky variants,
about 5.3% of cell assignments before distance, terrain and scene-budget checks.
A cell retains its base profile across lifecycles. Its anchor jitter and motion seed vary.

During automatic nights only, `night-sky.rare-one-in` gives each eligible non-model
cell a 1 in 96 chance per lifecycle to show a procession from `night-sky.rare-shapes`.
The nine configured choices are equally likely. The cell seed fixes the result
until the next lifecycle, so turning around or replanning cannot reroll it.
At most one rare scene can occupy a viewer's existing night slots. It grows
into view and recedes over a single 16–20 second cycle. Lantern cells, explicit
events, previews and showcases keep their normal selection. The loader fills missing
settings from the bundle. Set `rare-shapes: []` to disable these appearances.
Both settings support reload.

An optional `night-sky.festival` section names one exact `world`, an
`interval-ticks` of 400–72000 (default 640) and an ordered `shapes` list
of sky processions. In that world, automatic night selection uses each
player's visible clock. An optional `festival.time-start` (0–23999) lets
only that world start at dusk. If omitted it inherits `night-sky.time-start`.
The shared end time still applies. The programme keeps its own cadence within
the original night limit. It takes one available particle slot and rotates
through the list instead of rolling the usual rare chance.
A new figure favours an existing cell in front of the viewer, then keeps
its world anchor. Only a submitted, visible pose advances the programme.
The next figure waits for a vacant slot, normal visibility checks and the
same model and packet budgets. Personal opt-out, previews and events retain
priority. Remove the section to restore world time and ordinary rare rolls.

`SKY_LANTERNS` uses 1–6 stable item identities (`sky-points`, default profile: 6).
`sky-model` configures `material`, optional `custom-model-data`, `scale` and
`pivot-x`, `pivot-y`, `pivot-z`. The pivot is in the item's `NONE` context after
standard model centering; the renderer compensates it after rotation and scale.
The parser's portable fallback is `LANTERN`, scale 1, zero pivot. The bundled
profile uses `arc:aurora_sky_lantern` from the server pack: `PAPER`, model data
`180001`, pivot `(0, 0.53125, 0.5)`, scale 1. This ARC variant retains the existing
Chinese lantern's geometry and UVs, with lighter warm red paper. The original
furniture model and texture remain unchanged (`PAPER`, model data `12014`).
Its full hull is 1 × 1.9375 × 1 blocks, including its mounting stem and tassel.

Lanterns are private packet displays, never server entities. Core owns received-
chunk tracking, asynchronous packet delivery and drainable cleanup. Items are
full-bright with no ground shadow, glow outline or added flame: the red model's
opaque paper would hide an internal flame. Birth and departure use a smooth
scale envelope, not unsupported item-texture alpha. The model's brightness does
not illuminate terrain or imply shader bloom. A source-driven model/motion
preview is separate evidence from native Minecraft rendering and pack loading.

The `FEATHER_GLIDER` has a diamond body and two feather wings. They open, bank and fold for a dive. All four full-bright vanilla items keep their display identities throughout the flight.

The `INFERNAL_PENTAGRAM` in the treasure-hunt sky and its showcase share one display model. Older particle-profile configurations keep the same effect name and placement settings when upgraded to 0.1.20.

### Sky showcase

Stand outdoors, face open sky and run `/arcaurora showcase DISPLAY_CLOUD_FOX` with `arcaurora.admin`. The selected effect plays for three minutes. Large figures appear once at the center. Small effects usually play in nine copies at different phases. Everyone within 64 blocks of the starting point in the same world can watch, including spectators who arrive during the show. Run another effect to switch, or use `/arcaurora showcase stop` to end the show.

Type a prefix and press Tab to browse the effects in that family. Existing command names and config shape values still work for the effects listed below.

| Prefix | Effect names after the prefix |
| --- | --- |
| `TRACK_` | `EYE`, `FLYBY`, `FLOCK`, `KINK`, `KNOT`, `LENS`, `PAIR`, `RIPPLE`, `SCATTER`, `SKIP`, `SLINGSHOT`, `SPIRAL` |
| `PARTICLE_` | `ARC`, `AURORA_CURTAIN`, `CIRCLE`, `CRYSTAL`, `CUBE`, `DANDELION_GUST`, `EMBER_VOLCANO`, `HATCHING_STAR`, `HELIX`, `INVISIBLE_HARE`, `KINGFISHER_DIVE`, `LIGHT_KNOT`, `LINE`, `METEOR`, `MOON_FAN`, `PAPER_FLOTILLA`, `POINT`, `REVERSE_LIGHTNING`, `RING`, `SKY_CORAL`, `SKY_HOURGLASS`, `SKY_STITCH`, `SPHERE`, `STAR`, `STELLAR_PRISM`, `TUMBLEWEED`, `WAVE` |

| Model showcase | Action |
| --- | --- |
| `DISPLAY_SKY_KOI` | Three koi swim in formation. The golden fish breaches and scatters blue droplets. |
| `DISPLAY_NIGHT_EXPRESS` | A steam locomotive pulls two lit carriages along a track that breaks into sparks. |
| `DISPLAY_PAPER_CRANES` | Seven origami cranes form a chevron behind a golden leader and fan out again. |
| `DISPLAY_STAR_WHALES` | A starry whale and calf swim overhead. The adult spouts a fountain of stars. |
| `DISPLAY_HOT_AIR_BALLOONS` | Six balloons drift up together, their burners flaring in turn above woven baskets. |
| `DISPLAY_SKY_JELLIES` | Three luminous jellyfish pulse under translucent bells, trailing long tentacles. |
| `DISPLAY_FESTIVAL_KITES` | Bright kites dip and climb, streaming their ribbons and bows. |
| `DISPLAY_FLYING_UMBRELLAS` | A gust turns one of the drifting umbrellas inside out in the rain. |
| `DISPLAY_STAR_SEEDS` | Golden dandelion seeds rise on silvery tufts and whirl in a gust. |
| `DISPLAY_SKY_HARBOR` | Two escorts sail beside a lantern-lit flagship under billowing sails. |
| `DISPLAY_FESTIVAL_DRAGON` | A long red and gold dragon winds through the clouds. |
| `DISPLAY_ORBITAL_STATION` | The solar wings turn as a shuttle leaves the station and docks again. |
| `DISPLAY_GREAT_TURTLE` | An ancient turtle carries a tiny village and a working windmill. |
| `DISPLAY_LAMPLIGHTER` | A lamplighter climbs a ladder, lights the stars and carries the ladder away. |
| `DISPLAY_NIGHT_MAIL` | A snowy owl dives after a dropped envelope and rejoins the flock. |
| `DISPLAY_STAR_FISHER` | An angler casts from a little wooden boat and reels in a star. |
| `DISPLAY_MOON_MOTHS` | Patterned wings flutter in the moonlight and shed golden pollen. |
| `DISPLAY_SANTA_SLEIGH` | Santa waves from a golden-runner sleigh as two reindeer gallop through the stars. |
| `DISPLAY_CHRISTMAS_TREE` | A star lights four rows of bulbs on a snow-covered fir before settling at the top. |
| `DISPLAY_CLOUD_FOX` | A fox dives into a cloud and comes out carrying berries. |
| `DISPLAY_FEATHER_GLIDER` | A winged diamond opens its feathers, banks and dives. |
| `DISPLAY_FROG_RAIN` | Frogs fall all around the player. Turn around to see the full shower. |
| `DISPLAY_INFERNAL_PENTAGRAM` | A forged star opens to reveal a ring of illuminated relics. |
| `DISPLAY_SKY_LANTERNS` | Glowing paper lanterns rise together and drift away. |
| `LOVECRAFT_AZATHOTH` | A jagged maw opens in a heaving mass of blind eyes and suckered tentacles. |
| `LOVECRAFT_BLINKING_EYE` | A giant eye sweeps its gaze across the sky, snaps its lids shut and opens again. |
| `LOVECRAFT_CTHULHU` | Cthulhu spreads his bat wings while the tentacles of his face uncoil. |
| `LOVECRAFT_DAGON` | A deep-sea giant opens its toothed jaws and reaches out with webbed claws. |
| `LOVECRAFT_ENDLESS_TENTACLES` | Seven groups of tentacles reach inward from the horizon, coil overhead and recede in overlapping waves. Look around and above. |
| `LOVECRAFT_HASTUR` | The King in Yellow opens his tattered mantle to reveal watching eyes and black tendrils. |
| `LOVECRAFT_NYARLATHOTEP` | A pharaoh reveals a crimson head tendril and a rib cage full of watching eyes. |
| `LOVECRAFT_SHUB_NIGGURATH` | Spiral horns crown a knotted mass of eyes, hooves and writhing tentacles. |
| `LOVECRAFT_WATCHING_EYES` | Eighteen eyes watch each observer from around the sky and blink at different times. |
| `LOVECRAFT_YOG_SOTHOTH` | A cluster of opalescent eyes turns within a tangle of living veins. |
| `WH40_IMPERIAL_AQUILA` | A gold double-headed eagle unfolds its layered wings and tail. |
| `WH40_MECHANICUS_SIGIL` | A toothed cog turns around a half-mechanical skull as its red lens lights up. |
| `WH40_ORK_KROOZER` | A patchwork armoured kroozer lurches forward behind its jaw of tusks. |
| `WH40_SOLAR_CORSAIR` | An ivory corsair with a scarlet solar sail heels into a turn. |
| `WH40_VOID_CATHEDRAL` | A gothic voidship banks past the viewer, exposing its cathedral spires and glowing engines. |
| `STAR_WARS_DEATH_STAR` | Green tributaries converge above the dish, then a long superlaser fires. |
| `STAR_WARS_IMPERIAL_STAR_DESTROYER` | An Imperial Star Destroyer banks past, revealing its wedge-shaped hull and engines. |
The bare `/arcaurora showcase` opens a 60-second overview. The stitch and curtain appear above the hare tracks, paper flotilla and tumbleweed.

In ordinary ambience, hare tracks cross a snowy clearing on clear mornings. The paper flotilla sails on river water in rain and can pass under a bridge with hull clearance. One hull catches a lily and turns stern-first. A tumbleweed rolls over desert sand in clear daylight, catches on a cactus and quivers. The branch, lily, sand ridge and cactus are shapes made of particles. The three scenes use 16-block cells. The hare tolerates up to two snow layers of height difference. The tumbleweed rolls across level sand, and the flotilla checks the waterline up to ten blocks under the deck at its anchor.

The separate `particle-gallery` preset contains ready-to-use material studies.
It is available through private admin preview and is not mixed into automatic
night mode. Native colour, brightness, drift and lifetime differ by material:
fireflies are long-lived, electric sparks are very short, and RGB dust/effect
particles still sample world lighting. No arbitrary recolouring of flame or
glow sprites, shader bloom, terrain lighting or native-client acceptance is claimed.

| Environment | Bundled treatment | Main condition |
| --- | --- | --- |
| Unknown vanilla/custom biomes | Small neutral motes | Clear open air, or a quieter shaded fallback |
| Meadows and plains | Pollen patches by day; firefly constellations at dusk | Clear weather |
| Forests and taiga | Small spherical firefly groups | Dusk/night, some sky exposure |
| Birch / cherry / pale garden | Cream threads / native petals / pearl motes | Birch by day; pale garden at night |
| Snow, ice and frozen water | Native drifting snow; tiny frost constellations | Brighter constellations only on clear nights |
| Exposed highlands | Short blue-grey waves | Y ≥ 90, clear weather |
| Desert / badlands / savanna | Sand-coloured waves / ember clusters / isolated warm motes | Badlands clusters at night |
| Jungle / wetlands | Native spores under the canopy / small green-gold clusters | Wetland clusters on clear evenings/nights |
| Coasts, oceans and rivers | Short turquoise wisps above the surroundings | Clear night, exposed sky |
| Mushroom fields | Small violet-to-teal halos | Any time |
| Lush / dripstone / deep-dark caves | Spores / warm specks / quiet blue wavelets | Low skylight, actual 3D cave biome |
| Nether / End | Embers, red threads, teal wisps, soul lights / violet clusters | Dimension-specific biome keys |
| Night sky / treasure hunt | Soft coloured traces, meteors, chamber tracks and a rare crystal | Automatic configured night window or explicit temporary event lease |

Ordinary particle patches pick fresh nearby anchors each pass. The three surface scenes retain a footprint over snow, water or sand through their animation. Sky positions instead come
from a deterministic jittered world lattice. World UUID, cell coordinates,
profile and lifecycle epoch choose the geometry, orientation and variation.
The observer's position selects nearby cells; yaw and player altitude never
choose or rebase their anchors. Main resolves each anchor's loaded terrain
height once, then checks the full swept silhouette before starting it. Nearby
viewers using the same cell key receive the same world geometry; their admission
and emission phases may differ. There is no shared global scene registry.

Active cells remain selected while they are eligible, including across a new
field epoch. Admission delay does not shorten their own lifetime. Moving through
a cell boundary does not replace the nearest slots. Crossing the outer cull
radius stops the whole figure before consuming its next point; already emitted
particles expire naturally. A culled cell waits for both its lifecycle expiry
and a configurable cooldown before reuse. It never resumes a frozen partial
head or replays a backlog. A bounded retirement-map overflow conservatively
pauses new admission while existing eligible scenes continue.

Main releases one new point per advancing tip per eligible visit. The bundled
waves have no duplicate repair, halving their previous repeated-particle density
without deleting any path samples. Their unique paths and travel remain intact.
A configurable one-time fresh-head repair remains available for custom profiles.
Two separated tips gradually draw the crystal's twelve edges and refresh its
closed contour briefly before exit. Blue and orange flame traces keep finite
native tails. Each meteor flies rapidly, then splits into four diverging trails.
The chamber spiral emits four adjacent points of one head per visit; the pair
emits two samples from each of two opposite-curvature heads; scattering emits
its incoming path before three independently advancing branches. Curves are
sampled at even arc-length intervals. Spatial reversal mirrors these paths and
never reverses branch birth or assembles a decay backwards. No persistent
entities are used.

The exact 1.21.11 client gives END_ROD and FIREWORK full-bright light value
`15728880`, lifetimes of 60..71 and 48..59 ticks, and native gravity even at zero
packet speed. END_ROD starts white and changes toward purple; FIREWORK uses its
spark sprite. FLAME and SOUL_FIRE_FLAME share the same native provider with
12..44 tick lifetimes, no gravity, friction 0.96, small randomized spawn/motion,
and size shrinking to half its initial value. Their light increases with age
and is not unconditional full brightness. Blue and warm sprites provide colour
variation without arbitrary recolouring. Dust retains ordinary world lighting.
Full brightness does not illuminate blocks, create reflections or promise bloom.
These are client-source facts, not a native recording of the scene.

The original author's published documentation describes a separate
`particle.enableLighting` option and warns
that it can leave ghost light after chunk unload; `/aurora fixlighting` refreshes
nearby chunk lighting. Its published `END_ROD_WAVE` preset disables that option,
while `FALLING_NECTAR_WAVE` enables it. Those facts support selecting a luminous
native sprite without reproducing world-light manipulation. Sources:
[author's particle configuration](https://gitlab.com/Zenya4/aurora/-/wikis/Particle-Configuration),
[commands](https://gitlab.com/Zenya4/aurora/-/wikis/Commands),
[END_ROD wave preset](https://gitlab.com/Zenya4/aurora/-/blob/master/core/src/main/resources/particles/END_ROD_WAVE.json),
[nectar wave preset](https://gitlab.com/Zenya4/aurora/-/blob/master/core/src/main/resources/particles/FALLING_NECTAR_WAVE.json).

## Player access and commands

Ordinary ambience requires `arcaurora.view`, whose bundled permission default
is **false**. Grant it to the intended audience through the server's permission
owner. `arcaurora.admin` defaults to operators and controls reload/status.

The bundled `night-sky` mode displays the selected sky preset to everyone in
normal worlds at world time **13000 through 23000**, without a view-permission
grant. Each world's clock is independent; the plugin never changes it. Personal
`/arcaurora off` still disables automatic night figures. Admin preview takes
priority over explicit temporary events, then automatic night mode, then
ordinary ambience. Explicit preview/events retain their existing preference
bypass. At dawn, new submissions stop and native tails finish fading.

| Command | Access | Result |
| --- | --- | --- |
| `/arcaurora`, `/arcaurora toggle` | Player with the view permission, or any player while night mode is enabled | Toggle personal ordinary/night ambience |
| `/arcaurora on`, `/arcaurora off` | Same | Save the explicit preference in the player's PDC |
| `/arcaurora biome` | Player with the configured view permission | Show the exact biome key at the player's block |
| `/arcaurora status` | `arcaurora.admin` | Configured ordinary profile count, active event leases and tracked players |
| `/arcaurora admin` | Online player with `arcaurora.admin` or local server console | Show effect availability, tracked players, events, previews and available commands |
| `/arcaurora debug` | Local server console only | Inspect live packet budget availability, planning and visibility counters, limits and build |
| `/arcaurora reload` | `arcaurora.admin` | Validate a candidate configuration, then replace the active engine |
| `/arcaurora preview [player]` | `arcaurora.admin` | Toggle a private sky preview: 60 seconds of new scenes, then visible lanterns finish; console names an online player |
| `/arcaurora catalog [preset]` | `arcaurora.admin` | List preset IDs, or the profile IDs in one preset |
| `/arcaurora showcase [EFFECT\|stop]` | `arcaurora.admin` to start or stop | Show a sky scene to nearby players. Viewing requires no permission. |
| `/arcaurora preview <player\|self> <preset> [profile]` | `arcaurora.admin` | Replace private preview with a selected preset or one selected profile |

`/aaurora` is an alias. A failed configuration parse retains the previous active
settings. An event preset that is in use cannot be removed during reload.
Existing client particles may finish their lifetime after switching effects off;
the preference stops new ordinary and automatic night emissions.

`night-sky.enabled`, `preset`, `time-start`, `time-end`, `worlds` and
`environments` are reloadable. World names accept `*` globs; environments use
Paper names such as `NORMAL`. A time window crossing midnight is supported.
An enabled night preset must exist and contain profiles; an invalid reload
retains the running engine and settings.

The default admin preview displays the hunt's sky preset only to its target. It does
not start a treasure hunt, change rewards, grant permissions or create a
world-wide event. After 60 seconds, it stops admitting new scenes. Lantern
groups already visible finish their original flight and smooth scale-out before
the preview selection is released; this adds at most one configured lantern
lifetime (30 seconds by default). Queued or unborn groups cannot start during
this drain. Manual stop/replacement, quit, world changes, ping rejection and
reload still remove the displays immediately. Both ping gates remain enforced.
Look above the horizon to inspect the silhouettes.
For example, `/arcaurora preview self treasure-hunt sky_hourglass` selects the
hourglass; `/arcaurora catalog particle-gallery` lists material studies, and
`/arcaurora preview self particle-gallery <profile>` isolates one of them nearby.
An unknown preset/profile is rejected before replacing an existing preview.

Messages are MiniMessage scalars in `locales/ru.yml` and `locales/en.yml`.
Russian client locales receive Russian; other clients receive English; console
uses Russian. The `<prefix>` placeholder inserts the localized prefix once.
Diagnostic values are supplied as literal Adventure components.

## Configuration and custom biomes

Edit `plugins/ArcAurora/config.yml`. Profiles are mappings under `profiles`;
event profiles live under `event-presets.<preset>.<profile-id>`. The loader
accepts at most **128 profiles in total**, including event profiles. Missing
global defaults are merged from the bundled file; profile, event-preset and
alias sections remain administrator-owned. Existing installations can copy the three new surface entries and both new `treasure-hunt` entries from the bundled config to enable ambient playback. A showcase can use bundled definitions for missing entries.

Ordinary profiles must match at both the viewer's current block and each
emission position. Particle patches and terrain scenes each select the highest matching priority in their group. Both groups share the per-viewer budget. World time supplies the
ordinary time filter. Time bounds are inclusive and can wrap midnight, such as
`time-start: 23000` and `time-end: 1000`.

Biome matching uses actual namespaced 3D biome keys. Bare names such as
`forest` normalize to `minecraft:forest`; `*` is the only wildcard.
`minecraft:*ocean` matches vanilla ocean families, while `*` covers any
namespace. Exact aliases are applied once before matching; aliases do not chain
or change the world biome.

Iris namespaces and paths depend on the installed world-generation pack.
No specific Iris key is assumed to exist. First read `/arcaurora biome`, then
either add the observed key to a profile, use an intentional family glob, or
define an exact alias. For example, **after checking real keys**, an
`iris:*forest*` selector could join the woodland profile. The config includes
commented examples; unknown custom keys already receive the restrained
fallback profiles when their environment matches.

```yaml
# Illustrative only: replace the source with an observed key.
biome-aliases:
  'iris:your_verified_woodland': 'minecraft:forest'
```

| Profile field | Meaning and accepted range |
| --- | --- |
| `priority` | Highest matching integer in the ambient or terrain group |
| `biomes`, `worlds` | Nonempty lists of selectors; default `['*']`; world names are case-sensitive |
| `time-start`, `time-end` | Inclusive world-time bounds, each `0..23999`; defaults cover the full day |
| `weather` | `ANY`, `CLEAR`, `RAIN`, `THUNDER`; rain excludes thunder; weather reads world state |
| `min-y`, `max-y` | Absolute Y bounds, each `-2048..2048`; actual world build height is also enforced |
| `min-sky-light`, `max-sky-light` | Raw block skylight, `0..15`; this is exposure, not a second clock |
| `underwater` | `false` by default; `true` also permits water, not other liquids |
| `radius`, `min-distance` | Horizontal admission range; ordinary `2..32`, sky `2..96`. New sky cells must lie in this band and inside `sky-field.view-distance`; active cells use the field's outer cull radius |
| `vertical-min`, `vertical-max` | Ordinary heights relative to feet (`-32..32`); sky heights above the cell anchor's loaded terrain surface (`-32..64`), independent of player Y |
| `shape-size` | Unposed radius/half-extent, ordinary `0.1..8`, sky `0.1..32` blocks |
| `points`, `sky-points` | Ordinary profiles accept 1–24 positions and sky strokes accept 1–192. Lantern groups accept 1–6. Miniatures use their authored part count. Older pentagram profiles automatically use the new 75-part mesh. |
| `sky-scene` | `false` by default; retain a sky anchor and use posed, progressively revealed geometry |
| `scene-duration-ticks` | Sky anchor lifetime after its delayed birth, `40..1200`; default `240`; unfinished strokes expire too |
| `sky-weight` | World-cell selection shares for sky profiles, `1..64`; default `1` preserves the original selection. Ordinary profiles must keep `1` |
| `spawn-delay-ticks` | Random delay before each sky scene starts, `0..400`; default `60`; selection prefers different birth times |
| `sky-tracers` | Samples per eligible visit: celestial `1..12`, legacy `1..4`; default `1`. Ordinary sky outlines divide the path into contiguous heads. `METEOR` uses flight samples then that many fragments; `TRACK_*` preserves its authored head/phase ordering and uses this field only for pacing |
| `sky-head-particles` | Optional ordered pair of no-data native particle keys, only for a sky `TRACK_FLYBY`; empty/omitted retains `particle` and its data. Present palettes use no data payload. Each head keeps its colour through partial budgets and spatial reversal |
| `sky-palette` | Celestial-only ordered mapping of 1..4 named slots. Each slot has `particle` and its own dust/colour fields. Cannot be combined with `sky-head-particles`; omitted uses the profile material |
| `sky-refresh-ticks` | Legacy contours: `0` (default) leaves a finite native tail; `1..200` spreads a refresh of revealed positions across this many eligible visits, within the cap. Celestial scenes always sample their current animated pose |
| `sky-options` | Optional mapping overriding individual fields inherited from top-level `sky-defaults`; see below |
| `motion-period-ticks` | Legacy sky geometric motion period, `40..2400`; default `400`. Celestial animations use `scene-duration-ticks` for their complete finite cycle |
| `update-ticks` | Minimum ticks between sky head emissions, `1..200`; default `4`; no catch-up; ordinary cadence is unchanged |
| `particle` | Namespaced native particle key supported by the running API |
| `count` | Native particles per emission, `0..16`; zero still requests one particle with type-specific semantics |
| `offset-x`, `offset-y`, `offset-z` | Native particle spread/direction inputs, each `0..2`; defaults zero |
| `speed` | Native `extra` value, `0..1`; meaning depends on the particle; default zero |
| `dust-color`, `dust-to-color` | `'#RRGGBB'`; dust requires the first colour; transition's second colour defaults to the first |
| `dust-size` | Native dust size, `0.1..2` |
| `particle-color` | Required `'#RRGGBB'` for `entity_effect` and `flash`, including palette slots. Colour is RGB; opacity is not supplied through this field |

`sky-defaults` provides one shared set of sky controls. An optional `sky-options`
mapping within any ordinary or event profile overrides only the named fields;
these controls affect only `sky-scene: true`. Every setting below is re-read by
`/arcaurora reload`. A successful reload starts a fresh engine generation;
already emitted native particles finish naturally. Invalid values keep the
previous engine and settings active. Admin previews stop on reload; run
`/arcaurora preview` again to view the new settings.

| Sky option | Default; range | Effect |
| --- | --- | --- |
| `yaw-min-degrees`, `yaw-max-degrees` | `0`, `360`; each `-360..360`, min ≤ max | Fixed-world orientation range; never relative to viewer yaw |
| `terrain-clearance` | `1`; `1..32` blocks | Extra surface clearance after native fall and sprite bounds; safety floor remains one block |
| `scale-min`, `scale-max` | `0.8`, `1`; each `0.1..2` | Random size multipliers, min ≤ max; `shape-size × scale-max` must stay ≤ 32 |
| `roll-radians` | `0.45`; `0..π` | Random tilt in either direction; zero disables roll |
| `wave-amplitude` | `0.22`; `0..1` | Vertical wave height as a fraction of randomized shape-size |
| `wave-cycles` | `1`; `0.1..8` | Spatial cycles across the route, before the configured motion phase |
| `wave-slope` | `0.07`; `-1..1` | Vertical slope across the route |
| `wave-depth` | `0.05`; `0..1` | Wave depth component |
| `stroke-drift`, `stroke-lift` | `0.12`, `0.05`; each `-1..1` | Travel and vertical arc added while a figure is first traced |
| `held-drift`, `held-lift` | `0.06`, `0.025`; each `-0.25..0.25` | Coherent translation of refreshed contours; zero leaves that axis still |
| `exit-ticks` | `40`; `0..200` | Staged exit for refreshed contours, capped at one quarter of scene duration; zero stops refresh at expiry |
| `fresh-head-repair` | Bundled `false`; omitted parser fallback `true` for older custom profiles | Optionally repeat the preceding fresh wave head once |
| `fresh-head-max-age-ticks` | `2`; `1..4` | Maximum age of that one-time repair; expired repairs are discarded |
| `helix-turns`, `helix-radius` | `2`, `0.3`; `0.25..8`, `0.05..1` | Coil count and radius fraction for `HELIX` |
| `arc-sweep-degrees` | `240`; `30..330` | Angular span of the open `ARC` |
| `meteor-split` | `0.6`; `0.25..0.85` | Fraction of meteor samples devoted to flight, rounded to a whole tracer group; remaining samples draw the fragments |
| `meteor-spread` | `0.35`; `0.1..1` | Fragment reach relative to meteor shape-size |
| `track-turns` | `1.25`; `0.5..3` | Revolutions of the shrinking spiral and scatter curl |
| `track-tightening` | `0.18`; `0.05..0.8` | Final spiral radius divided by initial radius |
| `track-branch-angle-degrees` | `25`; `10..75` | Initial opening angle of branching tracks |
| `track-bend-degrees` | `70`; `15..180` | Turn of the broad arc; scatter's straighter branch uses one quarter of this curvature |
| `track-split` | `0.25`; `0.1..0.6` | Fraction of scatter/kink samples before the branch or heading change |
| `lens-spread` | `0.5`; `0.15..0.9` | Outer lane offset relative to shape-size before/after the shared waist |
| `knot-radius` | `0.32`; `0.15..0.45` | Knot loop height and depth; the crossing stays connected |
| `flyby-gap` | `0.28`; `0.1..0.7` | Each opposing head's offset from the centre at closest approach |
| `flock-spread` | `0.3`; `0.1..0.4` | Width/depth of the three exchanging lanes |
| `kink-angle-degrees` | `60`; `35..120` | Change in heading at the kink vertex |
| `ripple-spacing` | `0.36`; `0.2..0.45` | Position offset between successive short curved strokes |
| `eye-opening` | `0.32`; `0.15..0.65` | Half-opening of the two eye paths before they rejoin |
| `slingshot-radius` | `0.28`; `0.12..0.45` | Radius of the smooth hairpin relative to shape-size |
| `skip-height` | `0.55`; `0.2..0.8` | First arch height; the following two use 55% and 30% of it |

| `sky-field` option | Default; range | Meaning |
| --- | --- | --- |
| `cell-size` | `40`; `16..128` blocks | Width of each fixed world cell |
| `jitter` | `0.3`; `0..0.4` | Anchor displacement as a fraction of cell width |
| `view-distance` | `96`; `16..192` blocks | Horizontal radius admitting new cells |
| `cull-hysteresis` | `16`; `0..64` blocks | Extra outer radius for retaining active cells |
| `max-scenes` | `9`; `1..16` | Maximum retained scenes per viewer. Automatic nights average a third of the half-field budget (rounded down, minimum one before pacing) |
| `max-celestial-scenes` | `2`; `1..16` | Aggregate celestial scene limit within `max-scenes`; the shared packet cap still applies |
| `max-lantern-scenes` | `2` parser, `4` bundled; `1..16` | Combined lantern and miniature group limit within `max-scenes`. Miniatures also respect `max-per-profile`. |
| `max-per-profile` | `2`; `1..16` | Limit on copies of one non-lantern variant; promotes variety and bounds expensive contours |
| `cull-cooldown-ticks` | `80`; `72..1200` | Minimum whole-cell retirement period after culling, also respecting the old lifecycle expiry |

The 0.1.3 placement options `fan-degrees`, `angular-gap-degrees` and
`anchor-candidates` remain accepted for file compatibility but are obsolete in
the world field. They no longer affect placement. Remove them from a custom file
when convenient; merging missing defaults does not delete old keys. Use the
field controls and fixed-world yaw range instead.

For example, changing the shared wave amplitude and one figure's size variation
requires no copies of the other fields:

```yaml
sky-defaults:
  wave-amplitude: 0.28
  fresh-head-repair: false

event-presets:
  treasure-hunt:
    sky_wave_large:
      # Keep this existing profile's other fields.
      sky-options:
        scale-min: 0.9
        scale-max: 1.1
        roll-radians: 0.2
```

The profile entries define available variants; add/remove a uniquely named entry
to change the catalogue. `sky-weight` controls each variant's relative selection
frequency. `sky-field.max-scenes`, `max-per-profile` and `max-lantern-scenes` control how
many can coexist, subject to eligible loaded cells and the packet cap. Width, sampling,
speed, range, height, birth delay, tracers and refresh already use the profile
fields above. For a shorter wave tail, reduce `shape-size` or increase `sky-points` at the
same width. Increasing `update-ticks` also shortens the visible tail but lowers
its cadence. Keep `scene-duration-ticks` long enough for the resulting travel. Particle lifetime, gravity,
texture animation and native colour are client behaviour, not reloadable plugin
parameters. Native safety margins, loaded-chunk checks and workload caps remain
in force for every option set.

Only no-data particles, `minecraft:dust` and
`minecraft:dust_color_transition` are supported. Block, item, vibration and
other particle payloads are rejected. Profile field values are type-checked;
invalid values reject the candidate configuration.

For ordinary profiles, `POINT` repeats the anchor; `LINE` spans the X axis; `CUBE` distributes samples
along its **twelve wireframe edges**; `RING` samples an XZ perimeter;
`CIRCLE` samples its filled disk;
`SPHERE` samples a surface; `WAVE` spans X with a vertical sinusoid. Geometry
uses world axes. Sky geometry has local X width, Y height and Z depth; the
engine retains a deterministic world orientation. Its ring/disk sits in a
slightly tilted frontal plane, the cube uses a continuous edge walk with three repeated connecting edges, and the wave
has a shallow depth component. `HELIX` winds along its width, while `ARC` traces
an open curve. `CRYSTAL` follows the twelve edges of an elongated octahedron;
`STAR` follows a five-point outline with inner radius 43% of its outer radius.
The star is a fixed world plane and becomes foreshortened when viewed edge-on.
`METEOR` uses its dedicated flight-then-fragments sequence and ignores the generic
stroke drift/lift; shape-size, sky-points, update-ticks, sky-tracers and the two
meteor options control its path and speed. The `TRACK_*` shapes also ignore
generic stroke drift/lift: their head motion is the ordered path itself. Pair
tracks begin at a common vertex, with no visible incoming neutral-particle line;
scatter has one incoming line followed by two unequal arcs and a tightening curl.
Their geometry options are resolved through the same atomic reload as other
sky controls. All twelve bundled track profiles use `sky-refresh-ticks: 0`.
`TRACK_LENS` interleaves three converging/crossing paths; `TRACK_KNOT` has one
continuous 3D loop that crosses its earlier path before escaping. `TRACK_FLYBY`
keeps two mirrored paths apart at closest approach; `TRACK_FLOCK` swaps three
lanes before one head lags and two rise. `TRACK_KINK` retains the turning vertex
between two differently curved sections. `TRACK_RIPPLE` starts four separate
short strokes in sequence; a new stroke is an intentional new head, not a
connector or a jump along a continuous line. `TRACK_EYE` draws two sides from a
shared birth, joins them at one vertex, then continues with one escaping head.
`TRACK_SLINGSHOT` enters a smooth hairpin and leaves on a return diagonal.
`TRACK_SKIP` keeps one head through three connected, successively lower arches;
the apparent bounces are an authored path, not collisions with blocks.
A rotated cube can extend up to `sqrt(3) ×
shape-size` from its anchor. Before a sky figure starts, Main checks its entire swept footprint against
loaded world-surface columns, including sprite padding and native falling
clearance. Validation is sliced across visits under the shared deadline; failed
candidates are rejected whole and replanned. Final per-point checks remain, and
a later terrain obstruction retires the whole figure. Ordinary shape points
retain their individual loaded/passable/profile checks. Native motion is client behaviour; transport rejection after submission belongs to the shared packet path.

## Ping and workload limits

Each viewer samples visible sky figures at full frequency within 48 horizontal
blocks. More distant sky figures use a reduced cadence within the configured
field. ArcCore checks the camera and opaque obstacles per figure. Ordinary
bursts share one sight check per cluster. Scene clocks continue through a
hidden interval. Returning viewers skip past old emissions and see the current
pose. The same personal visibility rules apply to shared showcases.

Both ping checks must pass, including for event effects. Defaults are a current
ping of at most **250 ms** and a rolling average of at most **180 ms**. The
window holds **10 samples**, nominally sampled every **20 ticks** when the
viewer is visited. Busy viewer rotation or a longer emission interval can make
sampling less frequent. The average uses the samples already available; an
empty window or negative sample rejects admission. A negative sample remains
rejecting until it leaves the window. Current and rolling-average ping are
checked on Main before particle submission. A spike after that capture and
before an asynchronous socket write cannot be observed atomically. Already
emitted particles finish their natural client lifetime. The plugin observes
ping and does not change networking settings.

| Global field | Default | Accepted range / purpose |
| --- | --- | --- |
| `interval-ticks` | `10` | `1..1200`; minimum time between ordinary viewer planning passes |
| `viewers-per-tick` | `32` bundled | `1..128`; bounded round-robin audience scan; the Main deadline still applies |
| `attempts-per-viewer` | `8` | `1..64`; nearby anchors attempted per pass |
| `packets-per-viewer` | `12` | `1..128`; particle emission requests per viewer pass |
| `sky-packets-per-viewer` | `36` | `1..128`; per-visit request ceiling for retained sky figures, not a target batch size |
| `native-budget-micros` | `1500` | `1..10000`; cooperative Main-thread deadline per tick |
| `ping.max-current-ms` | `250` | `1..10000`; current-ping ceiling |
| `ping.max-average-ms` | `180` | `1..10000`; rolling-average ceiling |
| `ping.window-samples` | `10` | `1..120`; fixed-size rolling window |
| `ping.sample-interval-ticks` | `20` | `1..1200`; minimum sample spacing |

At 20 TPS, the default ordinary cadence allows at most 24 emission requests per
second per viewer before other caps. The bundled world field has at most two
automatic night scenes or nine event scenes, up to four display groups and two of each profile except lanterns. The shared ceiling stays **36 requests per visit**.
Two held crystals and seven four-sample tracks would use all 36 requests per
visit. Simultaneous crystal growth/refresh can also reach the cap;
per-viewer scene rotation retains fairness and unattempted heads stay pending.
Startup delays, finite tails, expiry, culling and gates reduce the usual load.
Each wave keeps the accepted single-head density. All bundled positions use `count=1` and zero
packet spread/speed. Increasing count does not fill gaps between path positions.

These are ceilings, not throughput or FPS measurements. `viewers-per-tick`
round-robin visitation can reduce each viewer's cadence when the audience is
larger. Native deadlines, ping, loaded terrain and ArcCore's shared byte budget
can reduce it further. A refresh period counts eligible visits: if 40 visits take
longer than END_ROD's 60-tick minimum lifetime, held contours can develop gaps.
A large audience therefore needs native cadence/visibility observation; this
configuration does not promise every viewer 20 Hz. Viewer and profile start order rotate independently so
a small cap cannot permanently prefer the same figure. Mixed sky/ordinary
profiles share the configured per-viewer allocation; ordinary output retains
its own cap.

Main owns bounded player/world capture, per-tip dispatch and final validation.
The lifecycle-owned worker prepares immutable legacy paths of at most 192 positions
per scene, or shared celestial keyframes as described above, and refreshes captured
viewer inputs at the ordinary interval.
ArcCore encodes/transmits through its shared Netty path. One replaceable async
batch is discarded after four ticks; retained sky strokes continue independently
of later worker delays. A late visit advances its current tips and bounded refresh; it never catches up
missed timed frames. A wave's pending fresh repair expires after two ticks. Only
points actually attempted by Main advance the cursor; an unattempted tail is
kept, without replaying old timed frames. An attempt can still be rejected by
terrain, ping or the transport budget and is not a delivery acknowledgement.
Whole-scene admission checks at most 24 terrain columns per scene visit, with
a deadline check between each column. It requires the swept lower edge to be
above `WORLD_SURFACE + terrain-clearance` (default 1), including native fall and
0.22-block sprite padding for END_ROD/FIREWORK; flame uses 0.5 blocks to include
its larger quad, native spawn jitter and small random drift. A flyby palette
uses the largest padding and falling allowance among its two emitted types.
Unloaded initial
surface/footprint columns leave admission pending and resumable. They do not
load chunks or permanently reject a cell. Invalid height/terrain rejects it.
The shared cooperative deadline covers dispatch, validation and capture;
it cannot preempt one native call. Lifecycle, world, revision and exact event
lease checks still fence every retained emission. The old four-block captured-
position guard applies only to ordinary emissions. Sky culling reads the current
observer position and stops whole figures; ordinary walking/flying and
same-world teleports never rebase a sky path. Cross-world changes invalidate it.

No chunk is deliberately loaded for ambience. No entities are spawned, and no
world lighting, blocks or biome data are changed. Closing the runtime removes
pending work and viewer emitters; already-sent native particles dissipate on
the client. These design limits do not replace measurements of server time,
bandwidth or client frame time.

## Temporary event API

Consumers use `ru.ruscrafting.arc:arc-aurora-api:0.1.0` as a compile-only API
and obtain `ru.arc.aurora.api.ArcAuroraService` from Bukkit's ServicesManager.
ArcAurora owns the provider; an unavailable provider means the integration must
continue without ambience.

```kotlin
// On Paper's primary thread; retain the handle for the event's lifetime.
val service = Bukkit.getServicesManager().load(ArcAuroraService::class.java)
val lease: AutoCloseable? = service?.startWorldEvent(world.uid, "treasure-hunt")

// On completion, cancellation, consumer reload or shutdown, on the same thread:
lease?.close()
```

The lease covers every present and later-joining player in that world. It
explicitly bypasses ordinary view permission, personal toggle and ordinary
profile selection. Event presets are used as complete layers; their biome,
time, weather, priority and skylight selectors are not applied. This supports a
hunt that presents night through per-player time while world time stays at
day. Ping checks, loaded/passable terrain, world build height, each profile's
water allowance and packet/work budgets still apply.

The newest open event wins per world; closing it reveals an older still-open
event or ordinary ambience. Closing is idempotent and retires only its own
lease. Start and close must run on Paper's primary thread. Unknown worlds or
presets fail before adding a lease; there can be at most 128 open leases.
Provider shutdown retires all leases. The caller remains responsible for
closing its handle on every terminal path. The source uses the shared
`PaperPluginHotload` prepare/status contract and creates the Main-thread runtime
on startup. A real loader prepare/unload/load cycle has not been tested here.

The treasure-hunt preset supplies ambience above the surrounding terrain. Its sky figures
are not treasure markers and do not change discovery, rewards or gameplay.

| Variant | Particle; size | Active emission at one eligible visit per tick |
| --- | --- | --- |
| Familiar white wave | END_ROD; half-width 9 | 192 points over 9.6 s, no refresh |
| Blue wave / soul helix | SOUL_FIRE_FLAME; half-width 10 / 7 | 144 points over 7.2 s, no refresh |
| Orange wave / arc | FLAME; half-width 9 / radius 5 | 128 / 96 points over 6.4 / 4.8 s, no refresh |
| Large green wave | SCRAPE; half-width 13 | 192 points over 9.6 s, short sparkling native tail |
| Gold / blue / orange meteor | WAX_ON / SOUL_FIRE_FLAME / FLAME; half-length 8 / 7 / 9 | 80 / 64 / 96 points over 1 / 0.8 / 1.2 s, then native tail; nominal cell epochs 104 / 96 / 120 ticks |
| Rare crystal | END_ROD; half-height 5 | 4 s growth, 2 s held outline, 2 s staged exit; birth delay 0..360 ticks |
| Chamber spiral | SOUL_FIRE_FLAME; initial radius 6 | 96 points, four adjacent samples per visit, 1.2 s emission; lifecycle 88 ticks, delay 0..28 |
| Chamber pair | FLAME; branch path length 7 | 96 points, two heads / two samples each per visit, 1.2 s emission; lifecycle 88 ticks, delay 0..32 |
| Chamber scatter | SOUL_FIRE_FLAME; half-extent 7 | 36 incoming points over 0.6 s, then 108 branch points over 1.8 s; lifecycle 112 ticks, delay 0..36 |
| Magnetic lens | SOUL_FIRE_FLAME; half-width 7 | Three converging/crossing heads, 144 points over 2.4 s; lifecycle 112 ticks, delay 0..30 |
| Travelling knot | FLAME; half-width 6 | One head, 72 adjacent samples over 0.9 s; self-crossing occurs while its earlier native trail is alive at normal cadence; lifecycle 80 ticks, delay 0..28 |
| Opposing flyby | SOUL_FIRE_FLAME + FLAME; half-width 7 | Two differently coloured heads, 128 points over 1.6 s; lifecycle 96 ticks, delay 0..28 |
| Flock | SOUL_FIRE_FLAME; half-width 7 | Three heads exchange lanes for 28 visits, then one lags while two rise for 20 visits; lifecycle 112 ticks, delay 0..30 |
| Kink | FLAME; size 7 | One head, 96 points over 1.6 s, with one distinct change of heading; lifecycle 96 ticks, delay 0..30 |
| Light ripple | SOUL_FIRE_FLAME; size 7 | Four short strokes in succession, each 12 visits / 0.6 s; lifecycle 112 ticks, delay 0..24 |
| Eye | SOUL_FIRE_FLAME; size 7 | Two sides over 16 visits, then one exit over eight visits; 96 points in 1.2 s; lifecycle 88 ticks, delay 0..28 |
| Slingshot | FLAME; size 7 | One continuous hairpin, 96 points over 1.6 s; lifecycle 96 ticks, delay 0..30 |
| Skipping head | SOUL_FIRE_FLAME; size 7 | Three decreasing connected arches, 96 points over 1.6 s; lifecycle 96 ticks, delay 0..30 |

Timings assume 20 TPS and one eligible visit each tick. Admission starts a scene's
own lifetime after its birth delay; a field epoch never cuts that lifetime short.
Native flame particles live 12..44 ticks, so chamber tracks show moving segments,
not a permanently illuminated photograph. Old tracks are never refreshed.
The short emission window makes several curved segments visible together; the
client finishes their tails after emission ends. The three new profiles preserve
all nineteen 0.1.7 profiles unchanged, including the familiar white wave. All
earlier chamber profiles remain available. Tracks admit
at 30..96 blocks (scatter 32..96), at Y +32..60 above loaded terrain.
Random scale remains 80..100%; chamber roll is ±0.25..0.35 radians. World orientation
can foreshorten a track when viewed edge-on, as with the existing planar figures.
The knot has modest depth to retain its loop in more views; it is still a thin
finite trail rather than a solid object.

Ranges describe anchors, not every particle. Particle scenes retain a separate
two-block eye clearance: approaching an actual point can retire the entire scene. It never
carves out just that point. No chunks are loaded. Retired cells cool down rather
than reviving an old partial tail. Native clouds, texture rendering and transport
loss still require real-client observation; source playback is not that proof.

## Build and publication

Run from the repository root with JDK 25:

```sh
./gradlew :arc-aurora:test :arc-aurora:shadowJar
```

The expected local runtime artifact is
`arc-aurora/build/libs/ArcAurora-0.1.34.jar`. The public Maven API artifact
`ru.ruscrafting.arc:arc-aurora-api:0.1.0` was verified on 2026-10-29 in the
[RusCrafting repository](https://repo.rus-crafting.ru/grocermc/ru/ruscrafting/arc/arc-aurora-api/0.1.0/arc-aurora-api-0.1.0.pom).
That API publication does not establish a runtime-plugin build, delivery,
activation or a successful hotload cycle. Those results must be recorded
separately when the corresponding operation is performed.

## Reference and verification scope

Aurora's original author documents seven geometric particle families,
per-biome groups, relative/fixed height, configurable intervals and counts in
the [particle wiki](https://gitlab.com/Zenya4/aurora/-/wikis/Particle-Configuration).
The [global config](https://gitlab.com/Zenya4/aurora/-/wikis/General-Configuration)
uses a three-**chunk** radius and an all-day window; those are historical Aurora
defaults, not ArcAurora values. Its [permissions](https://gitlab.com/Zenya4/aurora/-/wikis/Permissions)
and [WorldGuard rules](https://gitlab.com/Zenya4/aurora/-/wikis/WorldGuard-Compatibility)
describe a different access/region model. ArcAurora has no WorldGuard adapter.
Weather, skylight, ping gates and the supplied colours/densities are our choices.

The authenticated [Spigot Aurora page](https://www.spigotmc.org/resources/☄️aurora☄️-ambient-particle-display-customisable-per-biome.89399/)
and publisher's [Aurora listing](https://voxel.shop/p/9484) link the inspected
promotional GIFs: [ice](https://imgur.com/xqjEWXI),
[desert](https://imgur.com/KCWIpGz), [badlands](https://imgur.com/JriJyP3) and
[coast](https://imgur.com/6Z3y7QK). The ice and coast GIFs from the Spigot page
were inspected at four phases across their 6.3-second loops: separated luminous
wire cubes and short curved travelling streaks occupy the sky, with substantial
empty space. They establish the reference composition, not ArcAurora rendering.
Our travelling sine wavelets, helixes and arcs are original interpretations, not exact
copies of the GIF motion. The linked [showcase video](https://www.youtube.com/watch?v=neFruXTTRNc)
was located but its playback was not reviewed. The public Zenya wiki is
historical; it is not proof of the current commercial release's behaviour.

Source checks can establish configuration validity, selectors, particle data,
geometry and lifecycle rules. They do not establish native appearance or cost.
The bundled presets still need a real-client comparison of a forest night and
a coastal night, with turning/movement, clear/rain transitions, toggle, event
end and the user's particle settings. No native-client visual acceptance or
measured performance result is claimed by this README. Publication, artifact
delivery and runtime activation require separate operational evidence.

`sky-points` overrides `points` only for sky scenes. The nightly mode and current shape catalog
require ArcAurora 0.1.10 or newer; the preview drain behavior requires 0.1.11,
and `sky-weight` requires 0.1.12. Lantern groups remain visible during close
approach starting with 0.1.13.
The five decorations and the original showcase command require ArcAurora 0.1.14.
Selection by shape and the three-minute display require ArcAurora 0.1.15.
Nearby players share the showcase starting with ArcAurora 0.1.21.

Version 0.1.16 retires `JELLYFISH` and `MANTA_RAY` and adds ten scenes. Version 0.1.17 adds `INFERNAL_PENTAGRAM`. Version 0.1.18 retires `ASTRAL_PENDULUM`, `TWIN_SAMARAS` and `SKY_PHONOGRAPH`. Existing configurations that reference these shapes continue to load.
