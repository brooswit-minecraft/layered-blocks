bump: minor

### Added
- `LayeredBlockSlopes.enableSlopesByDefault(modId)` API, so the optional Layered Block Slopes
  add-on can turn slopes on for new worlds with no setup step. It only changes the default that
  NeoForge writes for `enableSlantedSlopes` when it creates a world's server config (`true` with
  the add-on, `false` without). No new blocks, IDs, config keys, network channels or world data.

### Changed
- `enableSlantedSlopes` stays the one synchronized SERVER switch for slopes, so every client,
  including older Layered Blocks clients, follows the server. An existing world keeps the value
  already in its file: adding the add-on to a world whose file says `false` needs
  `enableSlantedSlopes = true`, and removing the add-on later keeps a `true` world sloped.
