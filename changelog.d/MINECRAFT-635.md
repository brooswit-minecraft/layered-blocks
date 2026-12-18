bump: minor

### Added
- Existing vanilla thin snow (`minecraft:snow`, the layer block) already sitting in a saved
  chunk converts in place to this mod's own `layered_snow_block` material as that chunk loads,
  server-side, with no dependency on Smooth Slopes/Slanted/FreeTerraForged. Vanilla's 1-8 layer
  count maps 2x onto this block's 1-16 layer granularity (FLOOR-anchored); a full `snow_block`
  and every other material are left untouched. Bounded to the one loading chunk -- no neighbor
  chunk is read or force-loaded, and the whole save is never scanned. Safe to run again: a
  converted cell is no longer `minecraft:snow`, so a repeat load is always a no-op.
- A migrated cell carries a new `migrated` state property on `layered_snow_block` and gains two
  vanilla-matching physical quirks: collision always lags the visual height by one vanilla layer
  (a single migrated layer is fully non-colliding, like vanilla's), and the whole stack melts
  away in one tick once block light exceeds vanilla's own threshold -- both pulled from the real
  decompiled `SnowLayerBlock`. A hand-placed/crafted `layered_snow_block` stack of the same
  thickness is unaffected (`migrated` stays `false`), so existing custom layers keep their
  current behavior exactly as before this ticket.

### Changed
- Drops from migrated snow are `layered_snow_block` items (one per layer), not vanilla
  snowballs -- this reuses the existing registered material's own item. Atmosphere's flyover
  snow-accumulation rule targets `minecraft:snow` specifically -- once a cell converts, that rule
  no longer recognizes it; verifying/adjusting that interaction is Atmosphere's own follow-up,
  out of scope here. Pathfindability is unchanged, inherited from the existing
  `GravityLayeredBlock` mechanic.
- A migrated cell's support/removal now also matches vanilla exactly (John, comment 58572): it
  never falls, merges into a stack below, or re-anchors under a ceiling -- it is removed outright,
  with no drop, the instant it loses support below, same as real vanilla `SnowLayerBlock`. A
  hand-crafted `layered_snow_block` stack keeps today's existing `GravityLayeredBlock`
  fall/merge/re-anchor mechanic completely unchanged. (An earlier version of this fix tried to
  preserve the `migrated` flag through the generic fall path instead -- wrong fix: vanilla thin
  snow has no falling concept at all to preserve it through.)
- Self-review follow-up (comment 58578): that support check initially treated any non-air block
  below as valid support, but real vanilla `SnowLayerBlock#canSurvive` is stricter -- it rejects
  some solid blocks outright (`BlockTags.SNOW_LAYER_CANNOT_SURVIVE_ON`: ice, packed ice, barrier)
  and accepts some non-face-full ones regardless of shape (`BlockTags.SNOW_LAYER_CAN_SURVIVE_ON`:
  honey block, soul sand, mud), otherwise falling back to an upward face-full collision check (or
  another snow-layer stack at its own max height, since even a full vanilla snow stack's own
  collision isn't face-full). `LayeredSnowBlock`'s migrated support check now uses that exact
  predicate; a hand-crafted stack is unaffected.

### Fixed
- PR review on head `7282b2c`: a chunk that unloaded and loaded again before its queued
  conversion ran kept the old queued job, which then wrote into and sealed the detached chunk
  instance while the loaded chunk stayed unmigrated. A queued job now checks that the chunk
  loaded at its position is the exact instance it holds (a non-loading lookup), and a reload
  replaces the queued job with one built from the new instance, which resumes from the same
  durable capture.
- A deferred write now also re-checks support below each captured snow cell, using the same
  vanilla rule as migrated snow, and skips cells at the very bottom of the world. Snow whose
  support turned to air, water or lava while it waited stays vanilla instead of converting and
  then breaking.
- Wroosbit (PR review on head `d4b8e93`): the durable `vanilla_snow_frozen_capture` attachment's
  own default -- the empty list -- is also the genuine, correct capture result for an ordinary
  pre-existing chunk with no vanilla snow at all. The previous fix used that list's own emptiness
  to decide whether a chunk's capture had already been taken, which could not tell "already
  captured, nothing there" apart from "never captured" -- a snow-free chunk's job, queued but
  dropped as stale (chunk unloaded) before it was ever sealed, left both durable values reading
  exactly as they would for a never-seen chunk, so a later reload took a brand-new LIVE capture
  instead of trusting the legitimately-empty original, picking up whatever snow had landed there
  in the meantime. A new durable boolean attachment, `vanilla_snow_capture_taken`, records whether
  THIS chunk's capture step has run at all, independent of what it found; a `ChunkScanJob` checks
  this attachment, never the capture list's own emptiness, and sets it `true` in the same
  synchronous step that persists a fresh capture, empty or not. Cleared back to `false` alongside
  the capture list on seal and on the new-chunk-exclusion path.
- John (comment 58683), Wroosbit (comments 58686/58687): the in-memory frozen-section capture a
  `ChunkScanJob` takes at construction was not itself durable -- only the `vanilla_snow_migration_
  pending` boolean attachment survived a chunk unload/server restart. A job interrupted mid-scan
  (some sections already converted, others not) whose chunk saved/unloaded before it finished
  would, on reload, reconstruct a brand-new job with no memory of the original capture --
  re-deriving it from the live chunk instead, which by then could include fresh snow a player or
  weather placed into a not-yet-visited section during the gap, reopening the exact "future
  snowfall must stay out of scope" violation already closed for ordinary tick-scheduling delay. A
  new durable attachment, `vanilla_snow_frozen_capture`, now persists the actual frozen section
  content itself (each entry a section index paired with its real `PalettedContainer` copy,
  serialized via vanilla's own ready-made `PalettedContainer#codecRW` -- confirmed by direct
  experiment to round-trip correctly through NBT with no mod bootstrap required). A `ChunkScanJob`
  checks this attachment first: a non-empty value means it is resuming, and the durably-persisted
  capture is used verbatim; only when empty does it take (and immediately, synchronously persist)
  a fresh live capture. The attachment is cleared back to empty once a chunk's migration is
  finally sealed, and defensively cleared on the new-chunk-exclusion path too, so no chunk ever
  carries stale captured section data in its save file forever for no reason.
- Self-review/Wroosbit (comments 58674/58676): the deferred per-position write fired unconditionally
  off the FROZEN captured state alone, never re-checking the LIVE cell. If a player replaced that
  exact position (or its vanilla snow height legitimately changed) between capture and that
  section's budgeted turn, the write would have silently overwritten/destroyed whatever is there
  now with the stale captured conversion -- real data loss, not merely a scope leak. Each write is
  now gated on the live cell still exactly matching the captured state (same block, same layer
  count); a mismatch skips that position permanently (it is never reconsidered, since each frozen
  position is only ever examined once).
- John's source review (comment 58660): the budgeted multi-tick scan read a section's LIVE block
  state only when that section's own turn in the shared per-tick budget finally came up -- not at
  the moment the chunk's job was first queued. When many chunks compete for the same budget, one
  chunk's own scan can be spread across several ticks while the chunk sits fully loaded and
  interactive, so any `minecraft:snow` placed into a not-yet-visited part of that same chunk
  during that window got swept up too, once the scan finally got there -- the same "future
  snowfall must stay out of this task" violation as the new-chunk-exclusion fix below, just at
  finer, within-one-chunk's-own-multi-tick-scan granularity.
- John's follow-up (comment 58663) on the fix above: taking a one-time, whole-chunk snapshot on a
  job's FIRST service was still too late (a job could sit queued behind others, unserviced even
  once, for however long they took -- snow placed during that whole wait was still live, and still
  wrongly captured, whenever the snapshot finally happened), and charging that whole-chunk read as
  a single budget unit was itself unbounded per tick (up to `SECTIONS_PER_TICK` simultaneously
  queued chunks could each pay a full multi-section read in the same tick). A first attempt fixed
  only WHICH SECTIONS a job would ever examine, eagerly at construction, via a cheap palette-only
  check -- correctly closing the race for a section that was snow-free at construction, but NOT
  for one that already had other pre-existing snow (a fresh stack added next to it, before that
  section's real per-position visit, was still picked up). John's further correction (comment
  58665): scheduling fairness (a round-robin `SectionScanBudget.runTick` was tried for the "queued
  behind another job" half of this) only reduces how long a job waits, it cannot establish WHAT
  gets captured as pre-existing -- "use a saved-state source ... not an assumption about how soon
  weather or players can place snow". The actual, complete fix: the EXACT set of positions a
  chunk's job will EVER examine is captured once, synchronously, at construction time (i.e. inside
  the `ChunkEvent.Load` handler itself, before the job is even queued) -- not just which sections
  might be worth visiting. The palette-only check still skips an entire section's 16x16x16 read
  when its palette can't contain snow at all, so this eager, whole-chunk, exact-position capture
  stays bounded by a fixed world constant (max build height), not by queue depth. Any position not
  already in that captured list -- same section as other pre-existing snow, or a section with none
  at all -- is therefore NEVER examined by this job, no matter what gets placed into it afterward,
  how long the job waits queued, or how the scheduler happens to divide its budget. `SectionScanBudget.runTick`
  itself is unchanged -- still drains the front job first; it was never the right place to fix this.
- John's final correction on the fix above (comment 58671): capturing the EXACT set of positions
  eagerly, at construction, closed the race completely but reintroduced an unbounded-per-tick cost
  of its own -- many `ChunkEvent.Load` firings can land in the same real tick (mass chunk loading),
  and each one's full 4096-position-per-section enumeration happened synchronously, outside the
  per-tick budget entirely. The actual, final fix: take a cheap, independent COPY of each candidate
  section's own block storage (`LevelChunkSection#getStates().copy()` -- a real method, a compact
  data-structure clone, not a position-by-position read) at construction, instead of eagerly
  enumerating exact positions. A copy, once taken, cannot reflect anything placed into the live
  chunk afterward, in that section or any other -- still a true saved-state source, closing the
  race regardless of timing. The real, expensive per-position EXPANSION (iterating a frozen
  section's 4096 local entries and converting whichever are snow) stays fully deferred and
  budgeted, one frozen section per tick-budget unit, exactly the per-tick cost model this ticket
  has had since comment 58570.
- Tayne's disposable playtest (comment 58648): melt previously dropped `layered_snow_block` items
  (8, for a 4-layer migrated stack that melted). Real vanilla snow melts with no drop at all --
  `SnowLayerBlock#randomTick` also calls `dropResources` unconditionally, but vanilla snow's own
  loot table requires a tool, which a tick-driven removal never has, so nothing actually drops in
  practice. `LayeredSnowBlock`'s `getDrops()` override has no such gate, so calling
  `dropResources` from the melt path unconditionally dropped. `randomTick` no longer calls
  `dropResources` -- melt is now silent, matching vanilla's actual observed behavior. A deliberate
  player harvest/break (the normal destroy flow, a separate code path from melt) is unaffected and
  still drops `layered_snow_block` items exactly as before.
- Self-review follow-up (comments 58565/58566): conversion previously fired unconditionally on
  every `ChunkEvent.Load`, which also converted a brand-new chunk's own worldgen snow
  (MINECRAFT-381's territory) and any vanilla snow accumulated after installation, once that
  chunk's next load came around -- exceeding the "existing saved snow only" scope. A chunk's
  migration eligibility is now decided exactly once, durably (a new
  `vanilla_snow_migration_pending` chunk attachment, surviving save/reload/restart): a chunk that
  is new the first time this handler observes it is permanently excluded, everything it
  accumulates afterward included; a chunk that already existed is converted once and then also
  permanently sealed.
- John's follow-up (comment 58570): the deferred conversion no longer drains its whole pending
  queue in a single tick, and no longer scans every Y in every section regardless of content. Work
  is now bounded to a fixed number of sections per `LevelTickEvent.Post` across the whole queue (a
  "deep chunk" can no longer monopolize a tick), a section whose own palette cannot contain
  `minecraft:snow` is skipped entirely at the cost of one cheap palette check instead of a full
  16x16x16 scan, and a chunk's migration decision is only durably sealed once every one of its
  sections has actually been visited -- a scan interrupted mid-chunk by the tick's budget resumes
  exactly where it left off on a later tick, never re-scanning finished sections or skipping
  unfinished ones.

- John's follow-up (comment 58572): the disposable playtest fixture previously created its
  "positive" pre-existing-snow test chunk under the candidate build itself, which made that chunk
  brand-new under this PR's own new-chunk-exclusion attachment and could never actually convert --
  self-defeating. The fixture now has that chunk created/saved under the last shipped release,
  with the candidate build swapped in afterward, and keeps the new-chunk negative control as a
  clearly separate chunk/scenario. State-reading steps now use `/execute if block`/F3 explicitly,
  and the melt step specifies block light 11 (no melt) vs. 12 (melts), not sunlight.
- The per-tick scheduler (`SectionScanBudget`) is now the single implementation
  `VanillaSnowConversion.onLevelTick` actually runs, driven directly by its own no-boot test
  rather than a separate reimplementation that could drift from production (John, comment 58572:
  "drive the real scheduler"). A job whose chunk already unloaded before its turn now also costs
  one budget unit per inspection ("count stale-job inspections too"), so a queue full of stale
  entries can no longer be drained unboundedly in one tick. A level's own pending/queued-chunk
  bookkeeping is now cleared on `LevelEvent.Unload`, so a long-running or multi-world server does
  not accumulate an entry per level that has ever unloaded.

### Testing
- `VanillaSnowResumeTest` (its own test JVM, `snowResumeTest`) covers resuming a half-finished
  chunk from the saved capture, replaying without extra writes, and a reload before service:
  two chunk instances at one position, where only the loaded instance is written and a job
  holding the detached instance is dropped without writes.
- New no-boot regression for the empty-capture ambiguity fix (Wroosbit's PR review):
  `VanillaSnowConversionCaptureTest.anEmptyDurableCaptureThatWasAlreadyTakenIsHonoredVerbatimAndNeverRederivedFromLiveStateOnResume`
  captures a genuinely snow-free chunk (confirms the real capture is empty), round-trips that
  empty capture through its real `FrozenSection#CODEC` and real NBT -- simulating "save while
  pending, with the capture already marked taken" -- then adds fresh snow strictly after capture
  but before resume, and confirms the resumed (still-empty) capture correctly stays empty. A
  sanity assertion proves this is a real regression test: a naive re-derivation keyed off the
  capture list's own emptiness (the exact bug) would wrongly re-capture the fresh snow from live
  state. No new Minecraft-boot GameTest; required count stays at **9**.
- New no-boot regression (John, comment 58683: "process one of two original snow sections, add
  fresh snow next to the unvisited original, save while pending, discard the job and resume"):
  `VanillaSnowConversionCaptureTest.aChunkUnloadMidJobDoesNotReintroduceFreshSnowOnResume_
  viaDurableAttachmentRoundTrip` captures two distinct candidate sections, round-trips that
  capture through its real `FrozenSection#CODEC` and real NBT (the production save/restore
  mechanism itself, not an in-memory stand-in), adds fresh snow into the same section as the
  still-unvisited original strictly after capture but before "resume", then decodes the
  durably-persisted capture back. Confirms the original snow is still present and the fresh snow
  is not -- and, as a sanity check proving this is a real regression test, confirms a NAIVE live
  re-capture at "resume" time (what a durable-boolean-only design would be forced to fall back on)
  DOES wrongly pick up the fresh snow. No new Minecraft-boot GameTest added; the required count
  stays at **9**.
- Two new no-boot cases in `VanillaSnowConversionCaptureTest` for the live-state write-gate fix
  above: a live replacement with a totally different block, and a live vanilla-snow height change,
  both made strictly between capture and the deferred write -- both must be preserved exactly,
  never overwritten. Drives the real `expandAndConvertFrozenSection` (widened to package-private)
  directly; the mismatch branch is checked and skipped before the method ever reaches this mod's
  own registered block, so the negative case is genuinely no-boot-safe. Verified empirically (ran
  it) that disabling the live-state check makes both new tests fail.
- The Minecraft-boot GameTest suite grew from 9 to 10 required cases for two rounds (John,
  comment 58660, then 58663/58665) and is back to **9** this round (John, comment 58667; self-
  review 58669: "do not add another boot test" / "retain the 9-case boot gate"). This is
  correctness-sound, not merely compliant: the dedicated GameTest existed because the no-boot
  `SectionScanBudgetTest` fake job modeled a flat "captured at construction" list with no section/
  position distinction, which was too coarse to catch the real bug while production captured
  candidate SECTIONS eagerly but deferred per-position reads within them. Once production also
  captured a flat exact-position list at construction, that granularity mismatch was gone, so the
  existing no-boot test already covered the scenario -- the GameTest was genuinely redundant, not
  just trimmed for budget. (Production has since moved on again, to the frozen-section-copy design
  below; see the new `VanillaSnowConversionCaptureTest` for how that specific design is now
  covered no-boot instead.)
- New no-boot regression (John, comment 58663, corrected 58665: "one no-boot regression with the
  real scheduler and production eligibility seam... verify it fails for fairness-only"):
  `SectionScanBudgetTest.aJobsCaptureIsNeverAffectedByDataAddedBeforeItsFirstService` drives the
  real `SectionScanBudget.runTick` with a fake job whose capture of "what to convert" happens
  eagerly at construction (mirroring the real `ChunkScanJob`'s construction-time candidate
  decision) -- queues it behind a large job, mutates its backing data BEFORE any tick runs at all
  (not merely "before its turn under some scheduling policy"), and confirms only what was present
  at construction converts. Verified empirically (not assumed) that a job capturing lazily on its
  first `workOneUnit()` call instead fails this exact assertion regardless of scheduling, proving
  the fix is genuinely about WHEN data is captured, not about scheduling fairness. All pre-existing
  `SectionScanBudgetTest` cases are unchanged -- the scheduler itself was not touched in the end.
- New no-boot regression against the REAL production capture method, not a fake stand-in (John,
  comment 58671: "Have one fast test call the production capture/eligibility seam with the real
  scheduler... it should fail if that seam reads live state"). `VanillaSnowConversionCaptureTest`
  (new) constructs a genuine `ChunkAccess` (a real `ProtoChunk`) no-boot -- confirmed empirically,
  not assumed, that this needs only vanilla's static registry bootstrap plus one manually-built,
  manually-registered fake `minecraft:plains` biome (which `LevelChunkSection`'s own constructor
  needs to resolve) -- and drives `VanillaSnowConversion.frozenCandidateSections` (widened from
  `private` to package-private for this) directly. Proves: pre-existing snow is captured correctly;
  a live mutation made strictly AFTER capture, even in the SAME already-candidate section, is never
  reflected in the frozen copy; a section with no snow at capture time yields zero candidates,
  unaffected by any later mutation. Verified empirically (ran it) that temporarily removing the
  `.copy()` call and reading `section.getStates()` directly -- i.e. the exact bug this guards
  against -- makes this test fail. What this does NOT cover (needs a real `ServerLevel`, or this
  mod's own registered block, neither buildable no-boot -- the latter confirmed in an earlier
  round to throw `IllegalStateException: Registry is already frozen`): the scheduler-driven WRITE
  step and the full `ChunkEvent.Load`-to-`LevelTickEvent.Post` wiring, both still covered by the
  existing required GameTests end-to-end.
- Self-review follow-up (comment 58652): the no-drop-on-melt fix (comment 58648) now has a real
  no-boot regression test after all. The melt/drop decision is extracted to a named,
  production-wired constant (`LayerMath.MELT_DROPS_RESOURCES = false`) that
  `LayeredSnowBlock.randomTick` actually reads before deciding whether to call
  `Block.dropResources` -- not just documentation, a genuine seam a no-boot test
  (`LayerMathTest.meltNeverDropsResources`) can assert against and that would catch a future
  regression immediately. Confirmed empirically (not assumed) that no finer-grained no-boot test
  is possible: constructing any mod `Block` subclass -- needed to exercise `randomTick` directly
  -- throws `IllegalStateException: Registry is already frozen` once vanilla's registries are
  bootstrapped. The other half of the distinction (deliberate harvest/break still drops) is a
  separate, pre-existing, unchanged code path (`LayeredBlock#getDrops`, via vanilla's own destroy
  flow) already covered by the existing GameTest
  `LayeredBlockGameTests#breakingALayeredBlockDropsOneItemPerLayer` -- no new GameTest added
  either way, per John's "no full boot suite". The disposable playtest fixture's own melt section
  still carries the real in-game acceptance evidence (no drop, no item entity on melt; harvest
  still drops normally).
- Fast no-boot unit tests cover the thickness mapping (`LayerMath.fromVanillaSnowLayers`), the
  collision-lag math (`LayerMath.snowCollisionHeight`) against John's confirmed 1/4/8 -> 0/6/14
  numbers, the melt-light threshold (`LayerMath.shouldMeltInLight`), the new-chunk-exclusion
  decision (`VanillaSnowConversion.isEligibleForMigration`, including the durable "excluded as new,
  then reloaded non-new" case), the per-tick budget/resume scheduler
  (`SectionScanBudget`/`SectionScanBudgetTest`, the exact shared algorithm `onLevelTick` runs,
  including "queue multiple chunks, first tick yields, later ticks finish" and a mixed
  stale-and-real-job case), and the non-tag-dependent branches of the migrated support predicate
  (`LayeredSnowBlock.survivesOn`, face-full and no-support cases, via
  `LayeredSnowBlockSupportTest` and this repo's existing no-boot vanilla-registry bootstrap).
- A tenth required GameTest for the tagged-rejection half of the migrated support predicate
  (migrated snow on `minecraft:ice` must break, matching vanilla) was added, then reverted, in
  this same round (self-review 58578, then 58581/58582): John's comment 58570/58572 "no new boot
  gate" instruction is absolute, and this harness has no annotation that lets a test run without
  counting toward that gate (`required = false`/`manualOnly = true` confirmed, against the real
  decompiled sources, to exclude a test from neither this dedicated server's count nor its run).
  The Minecraft-boot GameTest suite therefore stays at **9** required cases, unchanged from before
  this round. `BlockTags.SNOW_LAYER_CANNOT_SURVIVE_ON`/`SNOW_LAYER_CAN_SURVIVE_ON` are
  data-pack-driven and NOT populated by this repo's no-boot vanilla-registry bootstrap (confirmed
  empirically -- it only runs vanilla's static `Bootstrap.bootStrap()`, not real tag-reload), so
  that specific tagged-rejection behavior, the real event-wiring/persistence proof, and the
  migrated-vs-crafted distinction in-game are all left to the one disposable save/reopen playtest
  instead. See `docs/MINECRAFT-635-playtest-fixture.md` for that fixture, covering
  collision/melt/persistence, fresh-chunk exclusion, the migrated-vs-crafted support-pair check,
  and the new tagged-support (ice/honey block) section.
