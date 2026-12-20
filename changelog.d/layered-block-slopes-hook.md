bump: minor

### Added
- `LayeredBlockSlopes.enableSlopesByDefault(modId)` API, so the optional Layered Block Slopes
  add-on can turn slopes on for a new install with no setup step. It only changes the default
  that NeoForge writes for `enableSlantedSlopes` when it creates `layeredslopes-server.toml`
  (`true` with the add-on, `false` without). No new blocks, IDs, config keys, network channels or world data.

### Changed
- `enableSlantedSlopes` stays the one synchronized SERVER switch for slopes, so every client,
  including older Layered Blocks clients, follows the server. An existing install keeps the value
  already in its file: adding the add-on where the file says `false` needs
  `enableSlantedSlopes = true`, and removing the add-on later keeps a `true` install sloped.
