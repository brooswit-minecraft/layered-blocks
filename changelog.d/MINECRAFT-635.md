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

### Fixed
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
- Fast no-boot unit tests cover the thickness mapping (`LayerMath.fromVanillaSnowLayers`), the
  collision-lag math (`LayerMath.snowCollisionHeight`) against John's confirmed 1/4/8 -> 0/6/14
  numbers, the melt-light threshold (`LayerMath.shouldMeltInLight`), the new-chunk-exclusion
  decision (`VanillaSnowConversion.isEligibleForMigration`, including the durable "excluded as new,
  then reloaded non-new" case), and the per-tick budget/resume scheduler
  (`SectionScanBudget`/`SectionScanBudgetTest`, the exact shared algorithm `onLevelTick` runs) --
  including the "queue multiple chunks, first tick yields, later ticks finish" regression and a
  mixed stale-and-real-job case proving stale inspections are bounded by the budget too.
- The Minecraft-boot GameTest suite stays at the original 9 required cases (John, comment 58570):
  there is no annotation in this test harness that runs a test while excluding it from
  `runGameTestServer`'s own count (`required = false` and `manualOnly = true` were both tried and
  confirmed, against the real decompiled sources, to have no effect on this dedicated server's own
  test selection or its "N required tests passed" summary), so the new-chunk-exclusion coverage
  lives in the no-boot test above instead, with the real event-wiring/persistence proof left to the
  one disposable save/reopen playtest. See `docs/MINECRAFT-635-playtest-fixture.md` for that
  fixture, covering collision/melt/persistence AND fresh-chunk exclusion in-game.
