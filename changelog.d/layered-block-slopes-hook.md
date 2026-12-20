bump: minor

### Added
- Layered Block Slopes activation API (`LayeredBlockSlopes.registerActivation`) so the optional
  Layered Block Slopes add-on can turn on the existing slanted reshaping by being installed. No
  new blocks, IDs, config keys or world data; geometry, collision and rendering stay in this mod.
- The server tells each connecting client whether it is activated (optional
  `layeredslopes:slopes_activation` channel), so clients follow the server and the add-on is only
  needed where the server runs. Client chunk meshes rebuild if the effective state changes while
  in a world.

### Changed
- Slopes are on when the legacy `enableSlantedSlopes` key is `true` (unchanged, still default
  `false`) OR an activation is registered on the server. Updating Layered Blocks alone changes no
  existing world.
