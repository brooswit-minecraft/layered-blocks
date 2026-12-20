# slanted-layered-slopes-prototype

Opt-in Layered Block Slopes (formerly Slanted Layered Slopes) companion mod to
[Layered Blocks](../README.md) (formerly Layered Slopes; MINECRAFT-621),
built as its own separate Gradle subproject/jar with its own mod id
`layeredslopesslanted` — **not** bundled into the `layeredslopes` jar or its
release pipeline. See the root README's "Layered Block Slopes prototype"
section for why: Wroosbit's CHANGES_REQUESTED review on PR #5 found an
earlier head of this PR shipping the prototype directly inside the existing
`layeredslopes` mod, contrary to the ticket's explicit separable-companion
requirement.

## What this is

`SlantedLayeredBlock` (`layeredslopesslanted:slanted_layered_dirt`),
floor-anchored only, for pairing with Dynamic Immersive Vehicles and Smooth
Slopes terrain. At each shared corner with a touching eligible neighbor of
this exact block, both cells agree on one deterministic shared corner
height instead of each keeping its own flat top. Pure arithmetic
(`SharedCornerMath`, headless, no Minecraft bootstrap, see
`SharedCornerMathTest`) covers: the two-height midpoint, the
four-way-junction average over whichever neighbors are actually eligible, a
mixed corner where some touching cells are ineligible, an isolated layer
with no eligible neighbor, a gap/air neighbor, and an actual
cliff/full-block-boundary height jump — none of the last four bridge; each
preserves the stock flat profile. `CornerHeights` samples live neighbor
state with plain `BlockGetter#getBlockState` calls only, so it can never
force a chunk to load; an unloaded neighbor just reads back as ineligible.

Collision/shape (`getShape`/`getCollisionShape`, the same vanilla contract
DIV's wheel rays hit via `Level.clip` + `Block.COLLIDER`) is a bounded
voxel-shape approximation: at most 4 quadrant boxes per cell, each topped at
that quadrant's shared corner height.

**Rendering now matches collision** — this is the real fix for the review
finding that an earlier head's rendering stayed flat while collision
already bridged corners. `SlantedLayeredBlock` gets a `BlockEntity`
(`SlantedLayeredBlockEntity`) purely so a `BlockEntityRenderer`
(`SlantedLayeredBlockEntityRenderer`) has a level+pos to call
`CornerHeights.sample` with. The renderer builds the top face as two
triangles split along a deterministic diagonal (`SlantedLayeredGeometry`,
pure and unit-tested) plus four side faces, all from the exact same resolved
corner heights (`SlantedLayeredBlock#resolvedCorners`, the single call both
the collision shape and the renderer make) — never the stock flat
per-layer-count model, which this block's blockstate still maps to (for
break particles etc.) but never draws (`getRenderShape` returns
`RenderShape.INVISIBLE`).

## How this depends on the root `layeredslopes` module

- **Compile/runtime**: `implementation project(':')` in this subproject's
  `build.gradle` — `SlantedLayeredBlock` extends the root module's
  `LayeredBlock` and reuses its public `Anchor`/`LayerMath`.
- **NeoForge metadata**: this subproject's own `neoforge.mods.toml`
  (`src/main/templates/META-INF/neoforge.mods.toml`) declares a real
  `[[dependencies.layeredslopesslanted]]` entry requiring the `layeredslopes`
  mod be present — NeoForge refuses to load this companion at all without
  it. See that file's comment for why the version floor isn't pinned (it
  would break every local/CI dev run against the root module's `0.0.0`
  placeholder dev version).
- **Dev/test runs**: `neoForge.mods {}` in this subproject's `build.gradle`
  maps BOTH this mod's own sourceSet AND the root project's main sourceSet,
  so every run below actually loads both mods together, the same real
  pairing a player installs.

## Tests

Headless (no game bootstrap): `SharedCornerMathTest` (14 cases — the
shared-corner arithmetic above) and `SlantedLayeredGeometryTest` (7 cases —
the deterministic top-face triangulation). Run with:

```sh
./gradlew :slanted-layered-slopes-prototype:test
```

Real runtime evidence, `SlantedLayeredBlockGameTests` (a live NeoForge
server, real registered blocks, real in-world placement/collision
sampling — same GameTest-framework mechanism the root module's
`LayeredBlockGameTests` uses):

- `adjacentCellsAgreeOnTheirSharedCornerHeight` — two adjacent cells at
  different flat heights agree on their shared corner.
- `collisionShapeTracksTheRampAndStaysBounded` — the collider tracks the
  full 4 -> 8 -> 8 -> 12 ramp profile across a seam and stays within the
  4-box bound.
- `identicalBlockStateWithDifferentNeighborsProducesDifferentShapes` — a
  regression guard for `Properties#dynamicShape()`: the same `BlockState`
  with different live neighbors must produce different collision shapes.
- `renderGeometryAndCollisionShapeUseIdenticalCornerHeights` — render and
  collision read the exact same resolved corner heights.
- `isolatedLayerWithNoEligibleNeighborStaysFlat` — a layer with no eligible
  same-material neighbor keeps its exact stock flat shape.

These 5 tests are entirely this subproject's own, run via this subproject's
own Gradle run — **not** the root module's protected `runGameTestServer`
(which `ci.yml`'s gated "Run GameTests" step runs, scoped to the root
module only) and **not** counted by the root module's
`scripts/check_gametest_count.py`. Run them with:

```sh
./gradlew :slanted-layered-slopes-prototype:runPrototypeGameTestServer
```

Per MINECRAFT-621 ("no new automatic Minecraft boot tests"), this is
deliberately NOT wired into `ci.yml` — nothing boots a server for these 5
tests automatically on push/PR. Run them yourself before the human
DIV/Zippy playtest as part of the focused sandbox checklist.

## Still not covered, and not manually playtested

Render lighting uses a flat per-face normal (up for the top face, outward
for each side), not true per-vertex slope-shaded normals — a deliberate
simplification for this prototype. A DIV wheel-contact/vehicle-driving
comparison against stock stepped layers, and Tayne's Zippy playtest, both
need a running game and a human and are out of scope for this automated
slice.

## Releasing

This companion is never released by Layered Blocks' own
`.github/workflows/release.yml` or gated by its `changelog.d/` convention —
it has no changelog fragment and ships nothing via that pipeline. It is a
standalone prototype subproject; if/when it's ready for its own real
release process, that is separate follow-up work.
