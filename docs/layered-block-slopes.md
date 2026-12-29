# Layered Block Slopes

Layered Block Slopes is the slanted reshaping of existing layered blocks: neighboring cells share
corner heights and render and collide as slopes instead of flat steps. The implementation lives
in this mod, in `io.github.brooswitminecraft.layeredslopes.slanted` (geometry, collision,
rendering). Blocks, block IDs and world data don't change, with slopes on or off.

## How slopes turn on

Slopes are on when **either** of these is true:

1. The SERVER config key `enableSlantedSlopes` is `true` (the legacy switch, unchanged: same key,
   same default `false`, same file, never written by Layered Blocks).
2. The Layered Block Slopes add-on is installed **on the server** (it registers an activation
   through `LayeredBlockSlopes.registerActivation` from its mod constructor).

| `enableSlantedSlopes` | Add-on on the server | Slopes |
|---|---|---|
| `false` (default) | no | flat |
| `false` (default) | yes | sloped |
| `true` | no | sloped |
| `true` | yes | sloped |

Where the file is: NeoForge 21.1 keeps SERVER configs in the server's `config/` folder, so the
value normally lives in `config/layeredslopes-server.toml` next to the dedicated server (or in your
game folder for singleplayer and LAN). If a world has its own
`<world>/serverconfig/layeredslopes-server.toml`, NeoForge uses that file for that world instead.

The key is a SERVER config on purpose. Collision is resolved by the server and predicted by the
client, and rendering happens only on the client, so both sides must agree. NeoForge syncs SERVER
configs to every connecting client; COMMON configs are never synced. An earlier version registered
this key as COMMON, which let a dedicated server collide against slopes while its clients rendered
flat. That was fixed in commit `64b1009` (PR #7), first released in v0.5.0. See
`SlantedSlopesConfig`'s class doc.

## What the add-on does

The optional add-on (`layeredblockslopes`, repo `brooswit-minecraft/layered-block-slopes`) holds no
blocks, geometry or config of its own. Installed on the server, it turns on the slopes this mod
already implements, for new and existing worlds alike, and never edits
`enableSlantedSlopes`. Removing it turns slopes off again unless that key is `true`.

| Situation | `enableSlantedSlopes` in the file | Slopes (server and every admitted client) |
|---|---|---|
| Fresh install, Layered Blocks only | created as `false` | flat |
| Fresh install, Layered Blocks + add-on | created as `false` | sloped, no setup step |
| Existing world (file says `false`), add-on added | stays `false` | sloped |
| World with the add-on, add-on removed | stays `false` | flat again |
| Explicit legacy opt-in (file says `true`) | stays `true` | sloped, with or without the add-on |
| Client with the add-on joins a server without it | server's value | follows the server (flat unless the key is `true`) |

## Clients

Clients don't need the add-on. The server tells each connecting client whether it has an
activation, over the optional channel `layeredslopes:slopes_activation`, at login and again on
every reconnect; the client rebuilds its chunk meshes if that changes what it shows, and forgets
the value when it leaves a remote server.

An older Layered Blocks client (before this API, such as v0.7.0) has no such channel and only
knows `enableSlantedSlopes` through the config sync:

- Where the key is `true`, or the server has no add-on, the key already matches the server, so the
  older client joins and agrees with it.
- Where the add-on alone turns slopes on (key `false`), the older client would render flat and
  predict flat collision against a sloped server. The server disconnects it at login with "This
  server uses Layered Block Slopes. Update Layered Blocks to join." and logs
  `Layered Block Slopes: refused <name>`.

## API (for the add-on)

```java
import io.github.brooswitminecraft.layeredslopes.slanted.LayeredBlockSlopes;

// In your @Mod constructor:
LayeredBlockSlopes.registerActivation("yourmodid");
```

- `registerActivation(String modId)`: turns slopes on for any logical server this game starts.
  Idempotent and thread-safe; rejects invalid mod ids. A registration made after a server started
  applies from that server's next start, never mid-session.
- `isActive()`: whether any mod in this game registered an activation.
- `activations()`: the mod ids that registered, sorted and read-only.
- `isEnabled()`: whether slopes are in effect right now on this side (same as
  `SlantedSlopesConfig.isEnabled()`).

## Tests

- `SlopesActivationStateTest` (no-boot unit test): the truth table, the registry, every
  client/server pairing, reconnect and singleplayer, the change listener, and which older clients
  are refused (only where the activation alone turns slopes on).
- `LayeredBlockSlopesGameTests` (GameTest): on a real server, the effective state is legacy OR
  activation and a real `layered_dirt` cell collides flat or sloped to match. This repo's CI
  (Layered Blocks alone, pinned with `LAYEREDSLOPES_GAMETEST_EXPECT_SLOPES=false`) proves the base
  stays flat; the add-on repo's CI runs the sloped case.
- Dedicated-server join check (`tools/client-smoke/join_check.py`, CI job `slopes-join-check`): a
  real dedicated server and a real client (Xvfb) that joins over the network, disconnects and
  reconnects. At a sloped test cell it compares the server's collision shape with the client's
  synced key, effective state, collision shape and rendered geometry (the block's real baked model
  quads) on both joins, and checks the config file afterwards (never rewritten). It can also
  expect a refusal (the client's disconnect screen and the server's log line), and restart the
  server on the same world with different jars (to remove the add-on). The probe mod is a
  standalone CI-only build in `tools/client-smoke/join-probe/`. Scenarios here:
  - `base-fresh-new-client`: current client joins/reconnects; file created `false`, flat everywhere.
  - `legacy-true-new-client` (`true` in `config/`): a real v0.7.0 server first creates and saves a world
    with an old layered-block sentinel; the current server must preserve that state and accept both
    current-client joins, with matching slopes and the file still `true`.
  - `base-fresh-old-client` and `legacy-true-old-client` (the latter also opens a real old world
    and checks its sentinel and per-world config): the registry-additive release explicitly expects
    the old v0.7.0 client to be refused at configuration, with exactly the unknown block/item
    keys for the materials added since, no successful login, and unchanged config. Neither timeout
    nor any other rejection passes. Update both server and clients to the matching registry.
  - `base-fresh-previous-client` and `legacy-true-previous-client`: the same refusal for a v0.9.0
    client, with exactly the six keys for the two polished blackstone brick materials and the slime layers.

  Subsequent registry-preserving releases should also test successful join/reconnect with the latest
  released client that has this registry (pin its official JAR/hash after release). Keep the old
  incompatible registry rejection as a separate negative case, not a blanket expectation for all
  old clients.

  The add-on repo runs the same script with the add-on: fresh install with current clients (with
  and without the add-on); an existing world whose file says `false` (sloped, file unchanged); a
  v0.7.0 client historically refused where the add-on alone turns slopes on, and admitted and sloped where the
  key is `true` on a registry-compatible server (a newer additive registry refuses it earlier); removing the add-on from a world (sloped, then flat after restart, file unchanged);
  and a client with the add-on on a base-only server (flat).

## Exact collision-box coalescing

The production grid's zero-tolerance row boxes can share one rectangle in the Z
direction when both X endpoints, the committed height (bit-identical), and the
touching Z boundary match exactly. Neither the selected grid nor its sampled
heights change. The original balanced Boolean union and optimization remain;
the historical nonzero-tolerance comparison path is unchanged.

`ExactRowCoalescingTest` compares the actual collision path against the
pre-coalescing row-box reference using real Minecraft shapes: 500 seeded
floor/ceiling examples over grids 2, 3, 4, 8 and 16, symmetric difference,
per-axis collision queries, and emitted rectangle counts. The optional
allocation/time diagnostic can be enabled with
`JAVA_TOOL_OPTIONS=-Dlayered.testAllocation=true ./gradlew test --tests '*ExactRowCoalescingTest'`.
Timing is diagnostic, not a hardware-independent pass/fail threshold.

A local exploratory run showed 33,474 to 17,883 boxes across the mixed cases.
On 120 synthetic consistent slopes, before/candidate/restored allocated bytes
were 43,633,688 / 9,570,288 / 43,633,688 and elapsed milliseconds
29.46 / 6.03 / 28.69. On 120 uneven cases, allocated bytes were
550,820,688 / 549,382,168 / 550,820,688 and elapsed milliseconds
1,208.56 / 1,196.00 / 1,198.66. These are cold-shape construction workloads
on one machine, not measured in-game FPS or overall server tick speed.

## Not the add-on: the historical prototype

`slanted-layered-slopes-prototype/` is a historical prototype subproject. It registers its own
block, `layeredslopesslanted:slanted_layered_dirt`, and is not the Layered Block Slopes add-on.
Nothing in this feature or in the add-on uses or depends on it; it is kept unchanged for history
only.
