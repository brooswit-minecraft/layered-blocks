bump: minor

### Added
- 21 natural and weathered full-block layered materials: Moss Block,
  Calcite, Dripstone Block, Basalt, Smooth Basalt, Soul Sand, Soul Soil,
  Obsidian, Crying Obsidian, Magma Block, Stone Bricks, Cracked Stone
  Bricks, Mossy Stone Bricks, Mossy Cobblestone, Deepslate Bricks, Cracked
  Deepslate Bricks, Deepslate Tiles, Cracked Deepslate Tiles, Nether
  Bricks, Red Nether Bricks, and Cracked Nether Bricks -- including
  several that commonly appear on generated structures (nether brick
  variants, cracked/mossy masonry, basalt). All additive, under the
  existing `dynamicterrain` namespace; no existing layer IDs, saves, or
  Smooth Slopes behavior changed.
- `scripts/check_layered_resources.py`: a fast, no-boot CI check that every
  registered layered material has its full generated resource set
  (blockstate, 32 block models, item model, lang key) and a declared
  mineable tool tag.

### Notes
- Two differences from vanilla are deliberate and pre-existing across the
  whole registry, not new to this change: `LayeredBlock#getDrops` always
  drops the block itself regardless of tool (so Obsidian/Crying Obsidian
  don't enforce the diamond-pickaxe-to-drop rule here, same as every other
  tool-gated material already registered), and layered Magma Block does
  not replicate vanilla's fire-damage-on-stand behavior (Properties alone
  cannot carry that override, and a terrain/decoration block silently
  hurting players is not something to add here).
- Audited other 1.21.1 vanilla full blocks and left out: Bone Block,
  Bedrock, amethyst/budding amethyst, chiseled variants (directional/
  growth-stateful or visually pattern-dependent in a way layering would
  distort), and "weathered blackstone" (not a real vanilla block --
  likely confused with Blackstone, already registered as `layered_blackstone`
  since MINECRAFT-499). Carpets, plants, technical and portal blocks were
  out of scope per the ticket regardless of where they appear.
