bump: minor

### Added
- Existing vanilla thin snow (`minecraft:snow`, the layer block) already sitting in a saved
  chunk converts in place to this mod's own `layered_snow_block` material as that chunk loads,
  server-side, with no dependency on Smooth Slopes/Slanted/FreeTerraForged. Vanilla's 1-8 layer
  count maps 2x onto this block's 1-16 layer granularity (FLOOR-anchored); a full `snow_block`
  and every other material are left untouched. Bounded to the one loading chunk -- no neighbor
  chunk is read or force-loaded, and the whole save is never scanned. Safe to run again: a
  converted cell is no longer `minecraft:snow`, so a repeat load is always a no-op.

### Changed
- Known, documented behavior differences from vanilla snow: converted snow does not melt on its
  own (this mod has no light-driven melt mechanic for any layered block yet, for any material);
  a single converted layer is a thin solid collision box rather than vanilla's specifically
  non-colliding first layer; drops are `layered_snow_block` items (one per layer), not vanilla
  snowballs. Atmosphere's flyover snow-accumulation rule targets `minecraft:snow` specifically --
  once a cell converts, that rule no longer recognizes it; verifying/adjusting that interaction is
  Atmosphere's own follow-up, out of scope here.
