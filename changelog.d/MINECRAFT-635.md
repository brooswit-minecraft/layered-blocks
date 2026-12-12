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
  out of scope here. Support/falling reaction and pathfindability are unchanged, inherited from
  the existing `GravityLayeredBlock` mechanic.

### Fixed
- Self-review follow-up (comments 58565/58566): conversion previously fired unconditionally on
  every `ChunkEvent.Load`, which also converted a brand-new chunk's own worldgen snow
  (MINECRAFT-381's territory) and any vanilla snow accumulated after installation, once that
  chunk's next load came around -- exceeding the "existing saved snow only" scope. A chunk's
  migration eligibility is now decided exactly once, durably (a new
  `vanilla_snow_migration_pending` chunk attachment, surviving save/reload/restart): a chunk that
  is new the first time this handler observes it is permanently excluded, everything it
  accumulates afterward included; a chunk that already existed is converted once and then also
  permanently sealed. This GameTest-extending fix was required because the property (durable
  exclusion across a real `ChunkEvent.Load`/attachment round trip) is not expressible no-boot.

### Testing
- Fast no-boot unit tests cover the thickness mapping (`LayerMath.fromVanillaSnowLayers`), the
  collision-lag math (`LayerMath.snowCollisionHeight`) against John's confirmed 1/4/8 -> 0/6/14
  numbers, the melt-light threshold (`LayerMath.shouldMeltInLight`), and the new-chunk-exclusion
  decision (`VanillaSnowConversion.isEligibleForMigration`).
- The Minecraft-boot GameTest suite grew from 9 to 11 this round specifically for the
  new-chunk-exclusion fix above (exclusion on first load, and durable exclusion across a later
  non-new reload) -- the prior round's collision/melt behavior deliberately stayed no-boot-only,
  per John's instruction, and that choice is unchanged; this is a different, newly surfaced
  correctness property that a boot test is the only way to actually prove. See
  `docs/MINECRAFT-635-playtest-fixture.md` for the disposable save/reopen fixture Tayne can use
  for in-game collision/melt/persistence verification.
