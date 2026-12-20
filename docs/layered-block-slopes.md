# Layered Block Slopes

Layered Block Slopes is the slanted reshaping of existing layered blocks: neighboring cells share
corner heights and render and collide as slopes instead of flat steps. The implementation lives
in this mod, in `io.github.brooswitminecraft.layeredslopes.slanted` (geometry, collision,
rendering). Blocks, block IDs and world data don't change, with slopes on or off.

## One switch: `enableSlantedSlopes`

Slopes are on exactly when the SERVER config key `enableSlantedSlopes` is `true`. There is no
other switch and no extra network channel.

Where the file is: NeoForge 21.1 keeps SERVER configs in the server's `config/` folder, so the
value normally lives in `config/layeredslopes-server.toml` next to the dedicated server (or in your
game folder for singleplayer and LAN, where it applies to every world you open). If a world has
its own `<world>/serverconfig/layeredslopes-server.toml`, NeoForge uses that file for that world
instead (a per-world override). "The file" below means whichever of the two applies.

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
creates `config/layeredslopes-server.toml` (the first time a server starts with Layered Blocks), or
fills in a missing or invalid key while correcting a file. Layered Blocks never writes or rewrites
a value that is already in the file.

So the add-on turns slopes on for a new install with no setup step, and never changes an existing
one.

## Behavior

| Situation | `enableSlantedSlopes` in the file | Slopes (server and every client) |
|---|---|---|
| Fresh install, Layered Blocks only | created as `false` | flat |
| Fresh install, Layered Blocks + add-on | created as `true` | sloped, no setup step |
| Existing install or world whose file says `true` (explicit legacy opt-in) | stays `true` | sloped, with or without the add-on |
| Existing install whose file says `false` (the old written default), then the add-on is added | stays `false` | flat. To turn slopes on, set `enableSlantedSlopes = true` |
| Install created with the add-on, then the add-on is removed | stays `true` | sloped. To go flat, set `enableSlantedSlopes = false` |
| Client with the add-on joins a server without it | server's file says `false` | flat (the client follows the server's synced value) |

Adding the add-on to an **existing** install needs that one edit, `enableSlantedSlopes = true`,
because Layered Blocks' first start already wrote `false` into `config/layeredslopes-server.toml`
and Layered Blocks never rewrites configs. "Install" is the dedicated server's folder, or your game
folder for singleplayer and LAN; a world with its own `serverconfig/` override follows that
override instead.

Clients don't need the add-on. A client gets the server's value through the config sync, whatever
it has installed, and the synced value only lives in memory: it never overwrites the client's own
`config/layeredslopes-server.toml`.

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
  collision is flat for `false` and slanted for `true`. In this repo's CI (fresh install, no
  add-on, pinned with `LAYEREDSLOPES_GAMETEST_EXPECT_SLOPES=false`) it proves Layered Blocks alone
  creates `false` and stays flat. The add-on repo's CI runs the `true` case.
- Dedicated-server join check (`tools/client-smoke/join_check.py`, CI job `slopes-join-check`):
  a real dedicated server and a real client (Xvfb) that joins over the network, disconnects and
  reconnects. At a sloped test cell it compares the server's collision shape with the client's
  synced value, client collision shape and the top of the rendered geometry (the block's real
  baked model quads), on both joins, and checks the config file that applies afterwards. The probe mod
  for both sides is a standalone CI-only build in `tools/client-smoke/join-probe/`. Scenarios in
  this repo:
  - `base-fresh-new-client`, `base-fresh-old-client`: fresh install, Layered Blocks only, current
    and v0.7.0 clients: `config/layeredslopes-server.toml` is created `false`, flat everywhere.
  - `legacy-true-new-client` (`true` already in `config/`) and `legacy-true-old-client` (`true` in
    a per-world `serverconfig/` override), no add-on: sloped everywhere, file still `true`. This is
    also what an install created with the add-on looks like after the add-on is removed.

  The add-on repo runs the same script for: a fresh install with the add-on and a current client
  (with and without the add-on) or a v0.7.0 client (sloped everywhere); an existing install whose
  file says `false` with the add-on added (stays flat, file unchanged); and a client with the
  add-on on a base-only server (flat).

## Not the add-on: the historical prototype

`slanted-layered-slopes-prototype/` is a historical prototype subproject. It registers its own
block, `layeredslopesslanted:slanted_layered_dirt`, and is not the Layered Block Slopes add-on.
Nothing in this feature or in the add-on uses or depends on it; it is kept unchanged for history
only.
