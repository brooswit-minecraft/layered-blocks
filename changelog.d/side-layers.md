bump: minor

### Added
- Layers on walls, for dirt, glowstone and slime: use the layered block on the side of a full block to place one, and on the layers themselves to add more, up to sixteen. They drop one item per layer, keep fluids out, and turn into floor or ceiling layers if their wall goes. They are always flat; slopes beside them keep their shape. The thin top edge of slime on a wall bounces and slows like slime.
- For other mods: `LayeredCells` adds and moves layers on walls too, and any mod can register a wall form of its own material. See `docs/layer-api.md`.

### Changed
- Update clients and servers together: NeoForge refuses a client whose Layered Blocks release doesn't have the new blocks. Existing layers stay as they are.
