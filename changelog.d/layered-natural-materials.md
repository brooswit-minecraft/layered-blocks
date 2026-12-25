bump: minor

### Added
- Layered Sculk, Warped Nylium, Crimson Nylium, Glowstone and creative-only Bedrock, with floor and ceiling models. Sculk retains charge behavior and Silk Touch/XP; nylium retains its distinct textures, decay and full-floor bonemeal; glowstone emits one to fifteen light levels by amount and retains proportionate vanilla dust/Fortune and Silk Touch. Bedrock layers are unbreakable, have no drops or gravity, and must never replace or thin a full natural bedrock boundary.
- Soul Speed recognizes existing distinct Layered Soul Sand and Layered Soul Soil. Vanilla full Soul Sand remains the bubble-column source.

### Changed
- Multiplayer clients must use a Layered Blocks release with the same block/item registry as the server. Earlier releases lack these five new ids and NeoForge cleanly refuses their login; update client and server together. Existing world data and previous block IDs remain supported; an old-world migration and reconnect are tested.
