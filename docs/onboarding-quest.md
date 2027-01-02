# Initial quest

`ru.arc.onboarding` owns the optional initial quest, independently of the Lands
claim-block guide. The previous delayed chat queue and local `onboarding-v2.json`
reader are removed; old files are not imported into the new opt-in state.

- `/quests` opens the ArcRanks journal. Players with access to First Home can
  open it directly with `/arc onboarding`.
- `/arc onboarding test` is available to operators and holders of `arc.admin`
  or `group.admin`. It offers First Home to the sender and preserves inventory.
  `restart` requires operator or `arc.admin`. It backs up the sender's inventory with
  the Core player-state codec, clears all three optional introduction records and
  the tracked story, creates a fresh first-home offer, then replaces inventory
  with the native free CMI `start` kit. Restart never opens a pending or result
  dialog; its completion or failure is reported in chat. CMI owns its two item
  commands scheduled on the next tick.
- `/arc onboarding stop` stops only the sender. Administrator test controls
  stay in commands; the player screen shows only its current goal and action.
- The JAR and both Classic profiles set `quest.public-enabled` to false.
  Ordinary players cannot see, accept or resume First Home. Existing progress
  stays saved. The [first Spawn inventory](#first-spawn-inventory) remains
  available independently. Both Classic profiles keep the legacy `enabled`
  switch off.
- Joining never enrolls the player, opens a dialog or sends the player away.
  When public access is enabled, a new player's first Spawn visit offers one
  20-second bar and personal guide marker. Opening First Home, changing
  worlds or leaving dismisses it.
  NPC 447 otherwise retains its ordinary travel route, except for an explicit
  admin offer or the tracked travel step.
- With public access enabled, the journal offers the first step and a
  separate trip without enrollment.
  A public acceptance requires a missing record. An admin offer must match its
  run. Accepting in a permitted home world confirms arrival in the same write.
  A successful tracking receipt and the same open visit are required for onward
  travel. Closing a pending dialog never reopens it or causes a delayed trip.
- With a single eligible destination the action uses
  `arc rtp <selector> --only-if-first` directly. Multiple home worlds open a
  picker. No eligible world shows an unavailable state. Mining is excluded.
  Returning players with a recorded home get their travel menu.
- The home step opens the existing creation form after loading slots and
  checking permission. At capacity the existing home list supports relocation.
  Submission rechecks access, slot count, duplicates and the open visit.
  Claiming opens the land menu. The book step points at the world panel or
  the saved project as appropriate. Progress never opens another dialog.

Progress is a bounded Redis CAS record in `arc.onboarding.quest.v1`, shared by
Spawn and Survival. A saved home and the player's own claim must share a chunk.
A confirmed creation can precede a claim. A confirmed relocation can repair a
mismatch on the original run. Foreign or unavailable ownership cannot credit
a claim or a construction callback. Existing world presence counts as arrival. Quest controls do not
reset RTP, homes or land; only administrative `restart` replaces inventory as
described above. Async home verification captures the run. HuskHomes 4.9.10
emits `HomeCreateEvent` before starting persistence; ARC confirms the exact named
home with at most 20 serial async reads, 10 ticks between completed reads and a
3-second timeout per read. A newer same-name event replaces the pending attempt;
quit, player replacement and adapter shutdown discard late results. Exhaustion
logs one diagnostic. Legacy home respawn remains independent of quest enrollment.

The Java-shaped `arc-onboarding-api` service is owned and registered by ARC.
ArcBuilder compiles against that API without packaging it and reports book
preview plus durable construction start/completion. Completion must match the
stored construction operation UUID; a restart cannot inherit an old build.
Missing service does not affect building, and failed quest persistence never
rolls back committed construction. Builder callbacks confirm milestones; reward
settlement remains owned by ARC. The administrative native-kit reset does not
change ordinary kit availability, cooldown records, currency or XP.

Run the focused checks from ARC.

```sh
./gradlew :test --tests 'ru.arc.onboarding.*' --tests 'ru.arc.sidebar.*' \
  --tests 'ru.arc.hooks.HuskHomeCreationConfirmationTest' \
  --tests 'ru.arc.hooks.HuskHomePlacementTest' --tests 'ru.arc.hooks.lands.LandsChunkOwnershipTest' \
  --tests 'ru.arc.helpcenter.HelpCenterScreensTest' --tests 'ru.arc.helpcenter.HelpCenterConfigTest'
```

The acceptance fixtures use the real quest controllers, dialog actions and
in-memory persistence. Commands and external providers have test doubles.
An offline dialog render and a live client interaction are separate evidence.

## Persistent guide and rewards

A player tracking First Home sees a four-line guide in the existing base sidebar:
the stage heading, current goal, one instruction and step reward. Only balance
and location sections remain beside it. Player section preferences are preserved;
completion, stopping or timeout restores their normal sidebar. More important
activity panels retain their shared priority. Nothing opens a dialog on progress.

A personal bossbar names the current command or gesture. Home uses HuskHomes
`/sethome`, consistent with the existing HelpCenterCommands route.
Claim and build hints offer `/kit start` only while the appropriate usable item
is absent; modern ArcBuilder books are identified by their BOOK material and
stable PDC ID/schema, never display name. After preview the guide directs the player to the builder's start panel.
A confirmed construction uses its actual state (paused, waiting for materials
or space, cancelled, in recovery, running or confirming). In an ineligible
world, show the way back through `/quests` before local home, claim or book
instructions. Active project status remains visible. Raw world IDs stay out of
player copy.

These two prerequisite messages are configurable under `quest.hud`.
The Runtime owns one bar per player, refreshes it after durable progress and
inside the existing five-second main-thread loop, immediately on world change,
and on the tick after a non-cancelled teleport. It hides it on every guide
exit, quit, timer invalidation and shutdown. It never executes a command or
changes inventory, rewards, sidebar rows, enrollment or expiry.


The First Home run permits three hours of native `PLAY_ONE_MINUTE` ticks
(216000) and up to 15 minutes (18000 ticks) to start construction after the
home and the owned claim match. The separate idle timer only hides guidance.
It never stops a run or changes its eligibility for rewards. A bounded
Redis CAS record in `arc.onboarding.playtime.v1` retains per-backend baseline and
high-water counters per run. Sampling starts after acceptance, repeats every
five seconds, and flushes on quit/shutdown. Offline time never advances native
statistics. Late old-run samples cannot overwrite a new run. Counter rollback
fails closed and is logged rather than resetting the allowance. Expiry stops
only the matching active run, preserving already completed work.

Four confirmed milestones each award **200 Vault and 1 premium token**: arrival
in a home world, a saved home, matching protected land, and completed construction.
The lifetime total is **800 Vault and 4 tokens per UUID**, separate currency units.
`arc_onboarding_rewards` uses Core's shared MySQL one-time-use ledger and the
existing private `reward-redemption.yml` connection settings. Stage/currency
identities exclude the run and backend: administrative restarts and transfers
cannot repeat a payment. Reserve precedes the provider call; ambiguous outcomes
remain held for recovery and are never blindly paid again. Rewards do not send
chat messages. Source, mocked provider checks, disk delivery and actual payment
observations are separate evidence.

## First Spawn inventory

The lifetime starter grant runs independently of the public quest. On Spawn,
leave CMI `Newbie.Kit` empty. The repeatable manual `/kit start` keeps its
original low-tier gear, supplies and cooldown. Never put diamonds, iron armor
or case keys in that CMI kit.

After inventory sync, ARC places the diamond sword, pickaxe and axe in slots
1–3, followed by 16 apples, a white bed, the player's claim block, a starter
build book, personal anchors and a Five-seveN. Keys (3 daily and 2 weekly),
one box of 24 rounds and any extra anchor stacks go into the main inventory.
Four iron pieces equip into free armor slots. Existing gear stays equipped.
The inventory is planned again after the ledger reservation and the offhand
is untouched. If space is short, the entire parcel waits.

ArcBuilder issues its own book synchronously into the reserved slot. A clean
refusal restores both inventory sections and releases the reservation.
Ambiguous writes stay held. The original entitlement ID and fingerprint
continue to recognize saved receipts. Pending pre-upgrade grants and nodes
with CMI auto-grants still enabled skip the basic supplies already issued
by CMI. For rollback, restore the previous ARC and the previous CMI
`Newbie.Kit: start` together before restarting Spawn.

## Optional Spawn introductions

`OptionalOnboardingService` owns three independent opt-in journeys. They do not
replace, reset, or reward the initial home quest. `OptionalQuestJourney` defines
the steps, `OptionalQuestStore` persists append-only Redis CAS records in
`arc.onboarding.optional.v1` under `<player UUID>:<adventure|casino|farm>`, and
`OptionalQuestDialog` / `OptionalQuestHud` render the journal and current goal.
Reaccepting or reopening a completed journey retains its original completion.
The administrator's `/arc onboarding restart` is the explicit exception: it
removes all three ARC introduction records and their local guidance, including
when invoked on a backend where optional introductions are disabled. Old queued
callbacks cannot restore the removed run or credit a new run after reset.
Native EliteMobs quest state, casino free-round receipts, and lifetime reward
ledgers remain owned by their providers; restarting ARC introductions does not
grant a second free round or payment. Reacceptance can recognize those retained
native prerequisites. Daily and weekly ArcRanks contracts are independent.
Join and world-change handling load existing records without enrolling anyone.
Only the selected story owns the guidance. The three optional introductions
last 24 hours from acceptance, with a manual fresh attempt on expiry. An
expired run cannot award progress or take over another quest's guidance.

`optional-quests` in `modules/onboarding.yml` configures the enable switch, guide
NPCs, arrival areas, and text. It defaults to disabled outside the configured
Spawn runtime. Right-click NPC 426 (Garret), 452 (casino guide), or 464 (farm
guide) in `rc_origin_spawn` to see a new or expired offer. Opening the card
does not enroll the player. Confirmation checks the live, visible guide again
within five blocks. After acceptance the same NPC and
`/arc onboarding adventure`, `casino`, or `farm` can reopen the saved quest
on this backend. TAB suggests only active and completed introductions.
Expiry requires another visit to the guide. Administrative `restart` resets
all four introductions for its sender.

Only a player with a loaded, available offer sees the guide's native outline.
There is no extra marker or persistent Citizens change. The shared PacketEvents
hook preserves the underlying flags. A confirmed acceptance, departure, reset
or despawn retires the selection. Re-entering tracking range, a fresh guide
spawn, successful reset or expiry can restore it. Repeated reads of unchanged
state do not send another highlight. The guide remains interactive without
the packet hook. First Home keeps its separate short welcome marker.
Safe native travel stays available before accepting and after completing the
introductions: Garret runs `/ag`, the farm guide runs
`/arcfarms travel farm` and the casino uses `/rccasino` only inside the five-block
Denizen entry radius. A distant player can request a private 20-second marker
without changing the tracked story. Outside Origin, returning to Spawn requires
a separate deliberate click. Inside the casino, hide the entry action. These routes never enroll a player or
grant a trial. Primis travel remains available after the guild step; trial
arming requires an accepted, unfinished casino journey.

- Adventure: visit `em_adventurers_guild` through `/ag`, arrive in `em_primis`,
  and turn in native `primis_main_quest_1.yml`. `PrimisOnboardingListener` in
  ArcDungeons observes `QuestRewardEvent` after native reward/turn-in and can
  recover a missed acknowledgement from EliteMobs' own restored
  `elitequest.primis_main_quest_1.yml` metadata. An operator or wildcard
  permission is not completion evidence. Native Primis rewards are unchanged.
- Casino uses the same `rc_atelier_palace` world as `ServerWarp.CASINO`.
  The foyer at `(55.5, 6, 60.5)` grants no visits. On the first floor, check
  in at the slots on the left `(16.5, 6, 56.5)` and the billiards table on the
  right `(90.5, 6, 56.5)`. Take the stairs to the second-floor poker tables
  `(16.5, 14, 24.5)`. Each aisle covers ±6 blocks in X/Z and floor Y through
  Y+3. Only presence after acceptance credits a visit. The saved ground,
  middle and upper visit IDs still count in that order. The three lanes
  reached through the right gallery are for bowling and grant no quest steps.
  Complete the one-time slots, blackjack, and Plinko trials through their
  physical controls. ArcCasino owns admissions, money, and durable receipts.
- Farm: enter the `sp11` farm footprint, X `109..298`, Y `-64..139`, Z
  `363..575`, and contribute to a completed commercial farm shift.
  `FarmShiftCoordinator` retains the first commercial event ID for each positive
  contributor in nullable `PlayerActivityStats.farmIntroductionEventId`, before
  saving that completion. Historical aggregate completion counts and forced
  administrative finishes never create this receipt. The ordinary save path
  replays the successfully saved receipts of online players through its captured
  lifecycle; a dropped callback, cooldown reset, reload, or temporary Redis failure
  therefore cannot erase completion evidence. Lumbermill
  and mine completion never advances this quest. Native shift rewards are unchanged.

`arc-onboarding-api:0.1.1` is owned and packaged by ARC; ArcDungeons, ArcCasino,
and ArcFarms consume it without embedding its classes. `CasinoIntroService`
arms the next physical trial and reports `AVAILABLE`, `ARMED`, `PLAYING`, or
durable `COMPLETE` (`UNAVAILABLE` when the provider cannot admit it).
`OptionalOnboardingProgressService` acknowledges real Primis, farm, and casino
results after quest persistence. It never enrolls, pays, or resets a player.
Failed acknowledgements receive bounded provider retries. Casino state readback
repairs missed terminal callbacks from the retained casino receipts. Accepted
Redis writes drain at ARC shutdown; stale runtime callbacks cannot reopen UI.

Focused checks: `./gradlew :test --tests 'ru.arc.onboarding.OptionalQuest*Test'`
and `:arc-dungeons:test --tests 'ru.arc.hooks.elitemobs.PrimisOnboardingListenerTest'`.
ArcFarms checks its typed dispatch with
`./gradlew test --tests 'ru.ruscrafting.farms.paper.farm.shift.FarmOnboardingProgressTest'`.


## Shared story journal and guidance (2026-12-28)

ArcRanks `/quests` and `/rank quests` open the unified journal; `/rank daily` and
`/quests daily` retain the recurring board. ARC owns story acceptance/progress and
exports `StoryQuestService` from `arc-onboarding-api:0.1.5`; consumers never shade
that API. First Home is the only introduction shown in the player journal,
including while another story is tracked. ArcRanks opens its real detail without
resetting dialog history. The provider can return active and completed optional
quests to other consumers. Players revisit their guide on Spawn or use the
command for a discovered quest on that backend. No rewards changed.

`StoryQuestJournal` stores one explicit selection in Redis
`arc.onboarding.tracking.v1`, separately from all append-only progress hashes.
Accepting an offer requests tracking. Merely opening the journal never accepts
or tracks a story. A missing selection does not fall back to another active
quest. An explicit hide preserves progress and restores the ordinary sidebar.
The UUID selection and its `<uuid>:guidance` companion are saved together.
The companion contains the story identity, progress and an absolute UTC deadline.
Each new confirmed milestone extends a still-visible guide by three minutes.
Reopening, idling or reconnecting never adds time. After expiry only an explicit
action can show the guide again. A conditional deadline update cannot re-enable
a hidden or replaced selection. Legacy selections receive a bounded first window.
A failed selection write preserves the previous visible selection. Accepted
writes drain independently of Paper callbacks before a fresh generation.

The journal highlights the tracked goal, then an available First Home, then
the player's recurring goal. Details focus on the next action. Sidebar and
bossbar coexist. The experimental hologram is opt-in.

`OptionalQuestGuidance` uses the persisted `origin-spawn.yml` entrance anchors.
`StoryQuestWaypointHud` owns one viewer-only packet label and a bounded particle
cue; distant targets are projected locally with actual distance, without loading
chunks. `PrimisQuestGuidanceService`, provided by ArcDungeons, reads only loaded
native state: captain -> village leader -> first mate. Only EliteMobs' actual
introductory quest turn-in credits completion. Native rewards remain unchanged.
The configured native anchors were read back from Spawn on 2026-10-30.

A backend with `optional-quests.enabled=false` keeps those stories disabled:
its journal does not expose the optional owner there. Shared Redis progress and
selection remain intact and restore on an enabled backend; this change does not
turn on new enrollment, trial admission or travel on disabled backends.

Focused checks: `StoryQuestTrackingStoreTest`, `StoryQuestWaypointHudTest`,
`OptionalQuestDialogTest`, `OnboardingQuestDialogTest`, `QuestHologramHudTest`,
and ArcDungeons `PrimisOnboardingListenerTest`. Runtime activation and native
client appearance remain distinct from source/unit/preview evidence.
