bump: minor

### Added
- Layered Block Slopes activation API (`LayeredBlockSlopes.registerActivation`), so the optional
  Layered Block Slopes add-on turns on the existing slanted reshaping by being installed on the
  server, in new and existing worlds. No new blocks, IDs, config keys or world data, and no config
  file is written; geometry, collision and rendering stay in this mod.
- The server tells each connecting client whether it is activated (optional
  `layeredslopes:slopes_activation` channel), so the add-on is only needed where the server runs.
  Client chunk meshes rebuild if the effective state changes while in a world.

### Changed
- Slopes are on when `enableSlantedSlopes` is `true` (unchanged, still default `false`) OR the
  add-on is installed on the server. Updating Layered Blocks alone changes no existing world, and
  removing the add-on returns a world to whatever `enableSlantedSlopes` says.
- A Layered Blocks client older than this release can't hear the activation. Where the add-on
  alone turns slopes on, the server disconnects such a client with a message asking it to update;
  elsewhere older clients still join.
