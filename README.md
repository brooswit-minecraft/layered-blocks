# Layered Blocks

Layered Blocks (formerly Layered Slopes): layered floor/ceiling blocks
extracted from Dynamic Terrain for NeoForge 1.21.1.

NeoForge 1.21.1, Java 21. Mod ID: `layeredslopes`. MIT licensed.

Ships the layered floor/ceiling block family, extracted from
[Legacy Dynamic Terrain](https://github.com/brooswit-minecraft/legacy-dynamic-terrain)
(formerly Dynamic Terrain)
(MINECRAFT-499): `LayeredBlock`/`LayeredGrassBlock` (43 vanilla materials
plus layered grass), `LayerMath` (pure 1/16-layer arithmetic) and `Anchor`
(floor/ceiling). Covers normal block placement/stacking, block states,
shapes/collision, drops, client rendering and grass/snow/pathfinding
behavior. Grading tools, manual smoothing/terrain editing, world
generation, erosion/cave-ins and driving-surface physics are **not** part
of this mod — they stay in Dynamic Terrain, which depends on this mod's
block API instead of owning its own copy. World-generation smoothing lives
in the companion mod
[Layered Block Generation](https://github.com/brooswit-minecraft/layered-block-generation)
(formerly Smooth Slopes; MINECRAFT-500), which depends on this mod in turn.

## Install / upgrade pairing

Runs fully standalone: nothing here requires Dynamic Terrain or any
vehicle mod — it is the base layer other mods (Dynamic Terrain,
[Layered Block Generation](https://github.com/brooswit-minecraft/layered-block-generation))
depend on, never the other way around.

**Compatibility contract — why existing worlds keep working:** every
layered block and item here is registered under the **pre-split
`dynamicterrain` registry namespace**, not `layeredslopes` (see
`LayeredSlopesMod.LEGACY_NAMESPACE`). A world that placed
`dynamicterrain:layered_dirt`, `dynamicterrain:layered_grass`, etc. before
this split keeps resolving every one of those blocks/items, with the same
`layers`/`anchor` (and `snowy` for grass) block-state properties, once
Dynamic Terrain is upgraded past this split **with Layered Blocks
installed alongside it** — this mod, not Dynamic Terrain, is now the one
that actually registers them. The same applies to data packs and tags
that reference those ids (e.g. the `minecraft:mineable/pickaxe` and
`minecraft:mineable/shovel` tag entries, and the slab<->layered recipes
under `data/dynamicterrain/recipe/`, all moved here unchanged). Upgrading
Dynamic Terrain past this split *without* installing Layered Blocks is not
a supported pairing: every `dynamicterrain:layered_*` block simply doesn't
come back, the same as removing any other mod that owns content in a
world — this mod declares no retroactive data migration because none is
needed; the registry name, property set and asset paths are byte-for-byte
unchanged from Dynamic Terrain's pre-split copy (verified against blob
`053f2699b6953378bf7e647ce424649eccf52e9c`, the pre-split
`LayeredBlock.java`).

### Optional add-on: Layered Block Slopes

Layered Block Slopes is an optional add-on from
[brooswit-minecraft/layered-block-slopes](https://github.com/brooswit-minecraft/layered-block-slopes)
(first release 0.1.0, needs Layered Blocks 0.8.0 or newer). While the add-on
is installed on the server, slopes are on, in new and existing worlds. It does not turn on or edit the `enableSlantedSlopes`
setting, which keeps its saved value; removing the add-on leaves that
setting in charge again. It is not the
historical `slanted-layered-slopes-prototype/` described under
"Historical prototype notes" below.

## Test coverage — what's covered, what isn't

Headless (no game bootstrap): `LayerMathTest` covers the layer arithmetic
underlying shape/collision bounds and stacking limits. `LayeredSupportTest`
covers the shared gravity-aware support/fall decision (ordinary vs. layer-
upward vs. fall) and the merge-with-overflow arithmetic a falling stack
uses when it lands on a compatible stack. (`Anchor`/`LayeredBlock`/
`LayeredGrassBlock`/`GravityLayeredBlock`/`ClientEvents` depend on
Minecraft classes this project's plain `test` sourceSet has no classpath
access to — confirmed live, not assumed — so they aren't reachable from
there; `LayeredSupport`, like `LayerMath`, is deliberately kept
Minecraft-free so it can be.)

Every layered material -- including the new Layered End Stone -- is now
`GravityLayeredBlock` (MINECRAFT-617) and reacts to losing support
directly below/above it: re-anchoring upward, falling, merging and
landing on incompatible material. Those reactions are **not** covered by
a GameTest — only the shared decision/merge arithmetic above is, plus a
manual playtest in a disposable sandbox covering End stone, an existing
gravity-affected material (Sand) and an existing non-gravity-themed
material (Stone) as a regression check that ordinary supported placement
is unaffected; see "Still not covered" below.

Real runtime evidence: `LayeredBlockGameTests` (`ci.yml`'s "Run GameTests"
step, `./gradlew runGameTestServer` against a real NeoForge server with
only this mod installed — `scripts/check_gametest_count.py` fails closed
unless every named test below is confirmed to have actually run and
passed, so a crashed or silently-empty run cannot read as success):
- `placingAndStackingLayersUpdatesTheLayersProperty` — layers grow one at
  a time from 1 to 16 on a real registered block in a live level, a full
  block rejects further layers, and the collision shape reaches the top
  of the cell at 16 layers.
- `breakingALayeredBlockDropsOneItemPerLayer` — destroying a 5-layer
  block drops exactly 5 items.
- `legacyDynamicterrainRegistryNameStillResolves` — `dynamicterrain:layered_dirt`
  resolves, at runtime, to this mod's own registered `LayeredBlock` — the
  actual compatibility contract, not just the registration code reading
  that way.

## Building

Requires a JDK 21 with `javac` on `JAVA_HOME`.

```sh
./gradlew build
```

## Releasing

Every PR that touches `src/` must add exactly one fragment under
`changelog.d/` (see `changelog.d/README.md`). Pushing to `main` with new
fragments tags a GitHub release automatically; nothing is committed back by
hand.

### Modrinth

After each new GitHub release, `release.yml` calls
`.github/workflows/modrinth-publish.yml`, which sends the GitHub release jar
itself to Modrinth (NeoForge, 1.21.1, release channel), updates the listing
from `modrinth/`, and checks the result with an authenticated read-back by
the jar's sha512. A version already on Modrinth is never overwritten: the
same file is re-verified, a different one fails the run. Until the
repository has both settings below, it only warns and the GitHub release
stands on its own.

- Secret `MODRINTH_TOKEN`: a Modrinth personal access token with the
  Create projects, Read projects, Write projects, Create versions, Read
  versions and Write versions scopes. Reading is needed because a draft
  project isn't public.
- Variable `MODRINTH_PROJECT_ID`: the Modrinth project id.
- `modrinth/body.md` and `modrinth/short-description.txt`: the listing text.
- `modrinth/project.json`: each version's environment, and whether CI submits
  a draft project for review (`submit_for_review`, off).

One-time setup:

1. Add the `MODRINTH_TOKEN` secret.
2. Run the **Modrinth project create** workflow with `confirm` blank. It
   checks that the slug `layered-blocks` is free and prints the payload.
3. Run it again with `confirm` set to `CREATE-LAYERED-BLOCKS-PROJECT`. It
   creates a draft project and prints its id.
4. Set that id as the `MODRINTH_PROJECT_ID` variable.
5. Run the **Modrinth publish** workflow with version `0.8.0` to publish the
   current release. Later releases publish automatically.
6. Submit the project for review on Modrinth. Approval is up to Modrinth's
   moderators.

### CurseForge and Nexus Mods

GitHub releases are the original; other sites only get the same jar. CurseForge publishing is prepared but
off (`curseforge_publishing=disabled` in `distribution.properties`), and it never starts by itself: see
[docs/curseforge-publishing.md](docs/curseforge-publishing.md). Nexus Mods is done by hand with
[docs/nexus-release-checklist.md](docs/nexus-release-checklist.md). Each new GitHub release also carries a
`.sha512` file for its jar.

## Historical prototype notes: Slanted Layered Slopes Gradle prototype (MINECRAFT-621)

**Historical only.** `slanted-layered-slopes-prototype/` is an earlier
Gradle prototype (originally called Slanted Layered Slopes). It registers
its own separate block, `layeredslopesslanted:slanted_layered_dirt`, under
its own mod id, was **never independently released**, and is **not** the
Layered Block Slopes add-on described under "Install / upgrade pairing"
above. It is kept in this repo for reference; nothing here installs or
ships it.

The prototype is **not** part of this mod/jar. It is its own Gradle
subproject that builds its own separate mod jar (`layeredslopesslanted-*.jar`,
mod id `layeredslopesslanted`) and is never built, tested, or released as part of
`layeredslopes` — Wroosbit's CHANGES_REQUESTED review on PR #5 found an
earlier head of this PR bundling the prototype straight into this module and
its release, contrary to MINECRAFT-621's explicit "opt-in and separable as a
companion mod" requirement. See `slanted-layered-slopes-prototype/build.gradle`
and its own `neoforge.mods.toml` for how it declares a real NeoForge
mod-to-mod dependency on this module (`layeredslopes`), and the Gradle
project dependency (`implementation project(':')`) that backs it.

In short: `SlantedLayeredBlock` (floor-anchored only) bridges each shared
corner with a touching eligible neighbor of the exact same block to one
deterministic shared corner height (`SharedCornerMath`, `CornerHeights`)
instead of each cell keeping its own flat top, for both collision
(`getShape`/`getCollisionShape`, a bounded <=4-quadrant-box approximation)
and rendering. **Rendering now matches collision**: a `BlockEntityRenderer`
(`SlantedLayeredBlockEntityRenderer`) builds the top face as two triangles
split along a deterministic diagonal (`SlantedLayeredGeometry`) plus four
side faces, all from the same resolved corner heights the collision shape
reads — this is a real slanted/nonplanar surface, not the stock flat
per-layer-count box model (which this block's blockstate still maps to for
break particles etc., but never draws: `getRenderShape` returns
`RenderShape.INVISIBLE`).

Full detail — the shared-corner arithmetic's test coverage
(`SharedCornerMathTest`), the deterministic triangulation
(`SlantedLayeredGeometryTest`), the 5 live-server `SlantedLayeredBlockGameTests`
(shared-edge agreement, the bounded ramp profile, the per-state shape-cache
regression guard, render/collision corner-height parity, and the isolated-
layer flat-profile guard), how to run them (`./gradlew
:slanted-layered-slopes-prototype:runPrototypeGameTestServer`, entirely
separate from and never counted by this module's `scripts/check_gametest_count.py`
gate), and what's still left for human playtest (a DIV wheel-contact
comparison, Tayne's Zippy playtest, and true per-vertex slope-shaded
lighting rather than the current flat per-face normals) — all now live in
`slanted-layered-slopes-prototype/README.md` alongside its own source, not
here.
