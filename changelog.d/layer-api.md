bump: minor

### Added
- For other mods: `LayeredCells` takes, adds or moves one layer of any layered material in the world, on the floor or the ceiling, and says whether it did. A move changes both cells or neither. `LayeredMaterials` and the block data map `layeredslopes:layered_form` pair every ordinary block with its layered block, and other mods can add their own pairs. See `docs/layer-api.md`. Nothing changes in existing worlds.
