# Layered Block Slopes (activation hook)

Layered Block Slopes is the slanted reshaping of existing layered blocks: neighboring cells share
corner heights and render and collide as slopes instead of flat steps. The implementation lives
in this mod, in `io.github.brooswitminecraft.layeredslopes.slanted` (geometry, collision,
rendering). Blocks, block IDs and world data don't change, with slopes on or off.

Slopes are off unless something turns them on. There are two switches:

1. **The Layered Block Slopes add-on** (`layeredblockslopes`, repo
   `brooswit-minecraft/layered-block-slopes`). Installing it is the switch. It holds no code of
   its own beyond one call to this mod's API and needs no setup step.
2. **The legacy `enableSlantedSlopes` key** in this mod's SERVER config
   (`<world>/serverconfig/layeredslopes-server.toml`). It works exactly as before. It's kept so
   packs that already opted in keep slopes after updating.

## Truth table

| legacy `enableSlantedSlopes` | add-on activation on the server | slopes |
|---|---|---|
| `false` (default) | none | off |
| `false` (default) | registered | **on** |
| `true` | none | **on** |
| `true` | registered | **on** |

Layered Blocks never writes this config file. It adds no new keys and doesn't rewrite the existing
one on startup.

## Upgrading existing worlds

- **Update Layered Blocks only:** nothing changes. A world whose server config has
  `enableSlantedSlopes = false` (NeoForge writes the default into the file on first start) stays
  flat. A world set to `true` keeps its slopes. No migration runs.
- **Add the add-on:** slopes turn on for that server, whatever the legacy key says.
- **Remove the add-on:** the server goes back to the legacy key alone.

To keep a world flat, don't install the add-on and leave the legacy key at `false`. Setting the
legacy key to `false` doesn't override the add-on.

## Clients follow the server

Collision shapes are evaluated on both sides (the server resolves movement; the client predicts
it), so a client must use the same effective state as the server it is connected to:

- The legacy key reaches clients through NeoForge's own SERVER-config sync, as before.
- The add-on half is sent by the server on login as a one-boolean payload,
  `layeredslopes:slopes_activation`. It's an optional channel, so clients without it can still
  connect. The client uses that value while connected and forgets it on disconnect.
- In singleplayer or when hosting LAN, the integrated server and the client share one state, so
  they always agree.

| server | client | client slopes |
|---|---|---|
| add-on installed | no add-on | on (follows server) |
| no add-on, legacy false | add-on installed | off (follows server) |
| no add-on, legacy true | any | on |
| older Layered Blocks (no payload) | add-on installed | legacy key only (what that server does) |
| any | older Layered Blocks (no channel) | legacy key only (may mismatch an add-on server; update the client) |

So the add-on only has to be installed where the server runs: on the dedicated server, or in the
game that hosts singleplayer or LAN. Clients may install it too; it has no effect on servers
without it.

When the effective state flips while a level is loaded, the client rebuilds chunk meshes
(`LevelRenderer#allChanged`). Collision needs no refresh, because layered blocks declare
`dynamicShape()` and read the state on every query.

## API (for the add-on)

```java
import io.github.brooswitminecraft.layeredslopes.slanted.LayeredBlockSlopes;

// In your @Mod constructor:
LayeredBlockSlopes.registerActivation("yourmodid");
```

- `registerActivation(String modId)`: idempotent and thread-safe. It rejects invalid mod ids.
  Register during mod construction or common setup. A registration made after a logical server
  started applies from that server's next start, never mid-session.
- `isActive()`: whether any mod in this game instance registered an activation.
- `activations()`: the registered mod ids, sorted and read-only.
- `isEnabled()`: whether slopes are in effect right now on this side (same value as
  `SlantedSlopesConfig.isEnabled()`).

## Tests

- `SlopesActivationStateTest` (no-boot unit test) covers the truth table, the registry, and every
  client/server pairing in the table above, including disconnect and reconnect.
- `LayeredBlockSlopesGameTests` (GameTest) asserts on a real server that the effective state equals
  `legacy || activation`, and that a real layered block's collision is flat when off and slanted
  when on. In this repo's CI (no add-on) it proves the base alone stays flat. Setting the
  environment variable `LAYEREDSLOPES_GAMETEST_EXPECT_SLOPES=true|false` also pins the expected
  outcome. The add-on repo's CI runs the activated case.

Live checks for a reviewer (two JVMs, not automated here):

1. Dedicated server with the add-on, client without it: slopes render, and walking up a slope
   doesn't rubber-band.
2. Dedicated server without the add-on, client with it: everything is flat, and walking doesn't
   rubber-band.
3. Singleplayer with the add-on: slopes. Leave, remove the add-on, reopen the world: flat. The world
   loads unchanged both ways.
4. Legacy world with `enableSlantedSlopes = true`, no add-on: slopes, same as v0.7.0.

## Not part of this hook

`slanted-layered-slopes-prototype/` is a separate opt-in subproject that registers its own
`slanted_layered_dirt` block, which duplicates a block registration. It's untouched here, and it's
a candidate for removal in a separate PR.
