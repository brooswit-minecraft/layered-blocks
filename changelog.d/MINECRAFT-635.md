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

### Testing
- Fast no-boot unit tests cover the thickness mapping (`LayerMath.fromVanillaSnowLayers`), the
  collision-lag math (`LayerMath.snowCollisionHeight`) against John's confirmed 1/4/8 -> 0/6/14
  numbers, and the melt-light threshold (`LayerMath.shouldMeltInLight`).
- The existing 9-test Minecraft-boot GameTest suite (exclusion, repeat-safety, bounded
  processing) is left exactly as the prior round landed it -- this round deliberately does not
  extend the boot suite; see `docs/MINECRAFT-635-playtest-fixture.md` for the disposable
  save/reopen fixture Tayne can use for in-game collision/melt/persistence verification instead.
