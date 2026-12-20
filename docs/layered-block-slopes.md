# Layered Block Slopes

Layered Block Slopes is the slanted reshaping of existing layered blocks: neighboring cells share
corner heights and render and collide as slopes instead of flat steps. The implementation lives
in this mod, in `io.github.brooswitminecraft.layeredslopes.slanted` (geometry, collision,
rendering). Blocks, block IDs and world data don't change, with slopes on or off.

## One switch: `enableSlantedSlopes`

Slopes are on exactly when the SERVER config key `enableSlantedSlopes` in
`<world>/serverconfig/layeredslopes-server.toml` is `true`. There is no other switch and no extra
network channel.

It is a SERVER config on purpose. Collision is resolved by the server and predicted by the client,
and rendering happens only on the client, so both sides must read the same value. NeoForge syncs
SERVER configs from the server to every connecting client and overlays the server's value on the
client. COMMON configs are never synced. An earlier version registered this key as COMMON, which
let a dedicated server collide against slopes while its clients rendered flat (or the reverse).
That was found in review of PR #7 and fixed in commit `64b1009` ("register enableSlantedSlopes as
a SERVER config, not COMMON"), first released in v0.5.0. See `SlantedSlopesConfig`'s class doc.

Because the key is synced, every client follows the server: current Layered Blocks clients, older
ones (they already have the same key), and clients with or without the add-on.

## What the add-on does

The optional Layered Block Slopes add-on (`layeredblockslopes`, repo
`brooswit-minecraft/layered-block-slopes`) changes only the key's **default**: with the add-on
installed, the default is `true`; without it, `false`. NeoForge uses the default only when it
creates a world's server config file, or fills in a missing or invalid key while correcting it.
Layered Blocks never writes or rewrites a value that is already in the file.

So the add-on turns slopes on for new worlds with no setup step, and never changes an existing
world.

## Behavior

| Situation | `enableSlantedSlopes` in the world's file | Slopes (server and every client) |
|---|---|---|
| Fresh world, Layered Blocks only | created as `false` | flat |
| Fresh world, Layered Blocks + add-on | created as `true` | sloped, no setup step |
| Existing world whose file says `true` (explicit legacy opt-in) | stays `true` | sloped, with or without the add-on |
| Existing world whose file says `false` (the old written default), then the add-on is added | stays `false` | flat. To turn slopes on, set `enableSlantedSlopes = true` |
| World created with the add-on, then the add-on is removed | stays `true` | sloped. To go flat, set `enableSlantedSlopes = false` |
| Client with the add-on joins a server without it | server's file says `false` | flat (the client follows the server's synced value) |

Adding the add-on to an **existing** world needs that one edit, `enableSlantedSlopes = true`,
because NeoForge has already written `false` into that world's file and Layered Blocks never
rewrites configs. Singleplayer works the same way: the integrated server creates the world's file
with the default of the game that creates the world.

Clients don't need the add-on. A client gets the server's value through the config sync, whatever
it has installed.

## API (for the add-on)

```java
import io.github.brooswitminecraft.layeredslopes.slanted.LayeredBlockSlopes;

// In your @Mod constructor:
LayeredBlockSlopes.enableSlopesByDefault("yourmodid");
```

- `enableSlopesByDefault(String modId)`: makes the default of `enableSlantedSlopes` `true` for
  server config files created from then on. It never changes a value already in a file.
  Idempotent and thread-safe. It rejects invalid mod ids. Call it from your mod constructor: every
  mod constructor runs before any server (dedicated or integrated) creates its server config.
- `slopesOnByDefault()`: the current default (`true` once any mod asked).
- `defaultRequesters()`: the mod ids that asked, sorted and read-only.
- `isEnabled()`: whether slopes are in effect right now on this side (the loaded or synced value;
  same as `SlantedSlopesConfig.isEnabled()`).

Why an API call instead of Layered Blocks checking whether the add-on's mod id is loaded: the
default stays testable without a running game, Layered Blocks doesn't hard-code another mod's id,
and the request is explicit in the add-on's code. The default is a supplier that NeoForge reads
when it creates the file, so it sees requests made by constructors that run after Layered Blocks'
own.

## Tests

- `LayeredBlockSlopesDefaultTest` (no-boot unit test): the real default supplier is `false` with
  Layered Blocks alone and `true` after a request; requests are read when NeoForge asks, not when
  the spec is built; idempotence; invalid ids; a request never changes the loaded value.
- `LayeredBlockSlopesGameTests` (GameTest): on a real server, the effective state equals the
  loaded `enableSlantedSlopes`, the default follows the requests, and a real `layered_dirt` cell's
  collision is flat for `false` and slanted for `true`. In this repo's CI (fresh world, no
  add-on, pinned with `LAYEREDSLOPES_GAMETEST_EXPECT_SLOPES=false`) it proves Layered Blocks alone
  creates `false` and stays flat. The add-on repo's CI runs the `true` case.
- Dedicated-server join check (`tools/client-smoke/join_check.py`, CI job `slopes-join-check`):
  a real dedicated server and a real client (Xvfb) that joins over the network, disconnects and
  reconnects. At a sloped test cell it compares the server's collision shape with the client's
  synced value, client collision shape and the top of the rendered geometry (the block's real
  baked model quads), on both joins, and checks the world's config file afterwards. The probe mod
  for both sides is a standalone CI-only build in `tools/client-smoke/join-probe/`. Scenarios in
  this repo:
  - `base-fresh-new-client`, `base-fresh-old-client`: fresh world, Layered Blocks only, current
    and v0.7.0 clients: flat everywhere.
  - `legacy-true-new-client`, `legacy-true-old-client`: existing world whose file says `true`, no
    add-on: sloped everywhere, file unchanged. This is also what a world created with the add-on
    looks like after the add-on is removed.

  The add-on repo runs the same script for: a fresh world with the add-on and a current client
  (with and without the add-on) or a v0.7.0 client (sloped everywhere); an existing `false` world
  with the add-on added (stays flat, file unchanged); and a client with the add-on on a base-only
  server (flat).

## Not the add-on: the historical prototype

`slanted-layered-slopes-prototype/` is a historical prototype subproject. It registers its own
block, `layeredslopesslanted:slanted_layered_dirt`, and is not the Layered Block Slopes add-on.
Nothing in this feature or in the add-on uses or depends on it; it is kept unchanged for history
only.
