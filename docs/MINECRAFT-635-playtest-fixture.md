# MINECRAFT-635: disposable save/reopen fixture for Tayne

Manual, in-game verification that existing vanilla thin snow converts on load and the result
(collision, melt, support, persistence) survives a save/reopen cycle -- and that a chunk this
mod has never seen before is correctly excluded. Not automated -- the ticket reserves this
specific check for a real client/server round trip, separate from the no-boot unit tests and the
existing Minecraft-boot GameTest suite (both already run in CI).

No dependency on Layered Block Generation (formerly Smooth Slopes), Layered Block Slopes (formerly Slanted), or FreeTerraForged -- run with only this mod (and any
mods it already requires) enabled, so the check reflects the base-mod behavior the ticket asks
for. Optional Layered Block Slopes compatibility is explicitly checked separately, not part of this fixture.

**Read this before starting (John, comment 58572 / self-review 58574-58575):** an earlier
version of this fixture had Tayne build the whole test world, including the "positive"
pre-existing-snow chunk, using the CANDIDATE build already installed. That is wrong and
self-defeating: this PR's durable new-chunk-exclusion attachment (`VANILLA_SNOW_MIGRATION_PENDING`)
permanently excludes any chunk that is brand-new the first time THIS build observes it -- so a
chunk created fresh under the candidate build can never convert, no matter how much real vanilla
snow is sitting in it. The positive test chunk MUST be created and saved under the **last shipped
release build** (John refers to it as v0.6.0; check which version is actually installed/live at
test time -- as long as it is a build from BEFORE this PR's changes, i.e. before the migration
attachment existed at all, it works) so that chunk's data on disk predates this feature entirely.
Only the negative-control chunk (step 3 below) is deliberately generated under the candidate build.

## 1. Create the POSITIVE world under the last shipped release (not the candidate build)

1. Install the **last shipped release** of this mod (not this PR's build) and create a brand-new
   single-player world (any seed; a flat/superflat world type makes placement easiest).
2. In creative mode, lay down a small test patch of vanilla snow layers at varying thickness, each
   on solid ground (vanilla `SnowLayerBlock#canSurvive` requires a solid block below), e.g.:
   - One column at 1 layer (`/setblock X Y Z minecraft:snow[layers=1]`)
   - One column at 4 layers (`minecraft:snow[layers=4]`)
   - One column at 8 layers (`minecraft:snow[layers=8]`)
   - Leave one column of full `minecraft:snow_block` and one of plain `minecraft:dirt` nearby as
     negative controls -- these must never convert.
3. `/execute if block X Y Z minecraft:snow[layers=1]` (repeat for the 4/8 columns, adjusting the
   expected `layers` value) to confirm each column really is plain vanilla snow before moving on
   -- the command prints a success/fail message, so there is no ambiguity.
4. Quit to title (or `/stop`) without re-entering the world yet, to be sure the chunk containing
   this patch is actually written to disk as real vanilla snow under the shipped release, not
   just held in memory.

## 2. Swap to the candidate build: first load, confirm conversion

5. Install this PR's candidate build over the same world and re-open it. As the chunk with the
   test patch loads (a genuinely pre-existing chunk from the shipped release's perspective, so it
   is eligible), the 1/4/8-layer columns should become this mod's `layered_snow_block`
   (FLOOR-anchored, migrated) at 2/8/16 layers; the full `minecraft:snow_block` and `minecraft:dirt`
   columns must be untouched.
6. Confirm with `/execute if block X Y Z dynamicterrain:layered_snow_block[anchor=floor,layers=2,migrated=true]`
   (and `layers=8`, `layers=16` for the other two columns -- adjust the block id to whatever this
   mod's actual registry name is if different) -- each should report success. Also run
   `/execute if block X Y Z minecraft:snow_block` and `/execute if block X Y Z minecraft:dirt` on
   the two negative-control columns to confirm those report success too (i.e. still untouched).
7. **Collision**: walk onto the 1-layer (now 2-layer-mapped) column -- you should pass through it
   with no step-up/bump, matching vanilla's non-colliding single layer. The 8-layer (now 16)
   column should feel almost, but not quite, like standing on a full block (collision height is
   14/16, one vanilla layer short of the full 16/16 visual height).
8. **Persistence**: `/save-all`, quit to title, and re-open the world again (still on the
   candidate build). Re-run the same `/execute if block` checks from step 6 -- the converted
   columns must still read exactly the same, and the negative controls must still be untouched.
9. Re-trigger a load of that same chunk a third time (e.g. move far enough away and back, or
   `/forceload`) and re-run the checks once more -- confirm nothing changes further (repeat-safety).

## 3. Negative control: a genuinely NEW chunk under the candidate build

10. Still on the candidate build, walk far enough into unexplored terrain (a snowy biome, if the
    world seed/settings allow one) to force genuinely new chunk generation -- a chunk that did
    NOT exist under the shipped release in step 1. This is a separate chunk from the positive one
    above; do not conflate the two.
11. If vanilla worldgen naturally places any `minecraft:snow` layers there, confirm with
    `/execute if block` that they are **not** converted on that first load. If no natural snow
    generated, place a test column by hand (`/setblock ... minecraft:snow[layers=4]`) in this new
    chunk instead, immediately after it first generates.
12. `/save-all`, quit to title, and re-open the world so this same chunk reloads (now reported as
    a non-new load). Re-run the `/execute if block` check -- the snow there must STILL read as
    plain `minecraft:snow`, never converted. This is the durable exclusion: a chunk excluded as
    new must stay excluded on every later reload, not just its first one.
13. Optionally, if Atmosphere's weather is running, let it accumulate fresh vanilla snow on that
    same new chunk, then reload again -- confirm that snow is also left alone. This is the
    "future snowfall stays out of this task" guarantee the ticket and John (comment 58562) call
    for.

## 4. Melt-in-light check (use a placed light source, not sunlight)

14. Pick one of the positive world's already-converted columns in a fully dark, enclosed space.
    Confirm with `/execute if block ... minecraft:light` or the F3 debug screen's block-light
    readout that block light at that position reads **11 or lower**, then wait several minutes /
    several `/time add` jumps -- confirm the column does **not** melt.
15. Place a torch or lantern at a controlled distance so the SAME position's block light reads
    **12 or higher** (check again with F3/the block-light readout -- do not rely on sunlight:
    the implementation checks `LightLayer.BLOCK` specifically, and daylight exercises sky light,
    not the same code path). Within a short time the stack should disappear entirely (not decay
    layer-by-layer) and drop **nothing** -- confirm with F3 that the position is now
    `minecraft:air` and that no item entity appears on the ground nearby. (Tayne's playtest,
    comment 58648, found an earlier build of this PR wrongly dropped `layered_snow_block` items
    on melt; real vanilla snow melts silently too -- its own `randomTick` calls `dropResources`
    unconditionally, but vanilla snow's loot table requires a tool, which a tick-driven removal
    never has, so nothing actually drops in practice. This fixture previously (incorrectly) told
    you to expect a drop here -- that was the bug, not the spec.)
16. Separately, confirm a **deliberate break** still drops normally: mine (don't let melt) a
    migrated column of known thickness with any tool -- it must still drop `layered_snow_block`
    items, one per layer, exactly as before. Melt and harvest are different code paths; only melt
    is silent.
17. Repeat step 15 on a **hand-placed** `layered_snow_block` stack of the same thickness (not one
    converted from vanilla snow) in the same bright spot (block light 12+) -- it must NOT melt.
    This is the migrated-vs-crafted distinction the ticket requires: only snow that actually came
    from converting real vanilla thin snow should melt in light.

## 5. Support/removal check (migrated vs. crafted pair)

18. In the positive world, place one **migrated** (converted) snow stack and one **hand-crafted**
    `layered_snow_block` stack of the same layer count side by side, each on its own solid support
    block.
19. Remove the support block directly below each (e.g. mine it out) and observe:
    - The migrated stack must disappear outright, with no drop and no falling -- matching real
      vanilla `SnowLayerBlock`'s own unsupported-removal behavior exactly.
    - The hand-crafted stack must behave exactly as it already did before this ticket: it falls
      (or re-anchors under a ceiling if support reappears above instead), following this mod's
      existing `GravityLayeredBlock` mechanic, completely unchanged by this PR.
20. Confirm with `/execute if block` that the migrated stack's old position now reports
    `minecraft:air`, and that the hand-crafted stack landed/re-anchored exactly where the existing
    (pre-MINECRAFT-635) gravity mechanic would have put it.

## 6. Tagged-invalid-support check (migrated vs. crafted, on `minecraft:ice`)

**Why this is here and not an automated test (self-review 58578, then 58581/58582):** migrated
snow's support rule rejects some solid, non-air blocks outright -- `minecraft:ice`,
`minecraft:packed_ice`, and `minecraft:barrier` (tagged `minecraft:snow_layer_cannot_survive_on`),
matching real vanilla `SnowLayerBlock#canSurvive`. A GameTest for this was tried and reverted: it
added a 10th required test, which conflicts with John's explicit "no new boot gate" instruction
(58570, 58572) -- and this harness has no annotation that lets a test run without counting toward
that gate. So this specific check is manual, here, instead.

21. In the positive world, place a block of `minecraft:ice`, and on top of it place a **migrated**
    (converted) snow stack (or just reuse one of the already-converted columns from section 2 if
    you first relocate it onto ice -- either way, confirm with `/execute if block` that the block
    directly below the stack really is `minecraft:ice` before proceeding).
22. Trigger the support check (e.g. place and remove an adjacent block to force a neighbor update,
    or simply wait a tick after placing) and confirm with `/execute if block` that the migrated
    stack's position now reports `minecraft:air` -- it must break outright, exactly like placing
    real vanilla `minecraft:snow` on ice would, even though ice is a solid, non-air block.
23. Repeat with a **hand-crafted** `layered_snow_block` stack (same layer count) on its own block
    of ice instead: it must NOT break -- ice is non-air, and crafted snow's existing
    `GravityLayeredBlock` support rule (unchanged by this ticket) only cares about air vs. non-air,
    so it stays resting exactly as it already did before this PR.
24. Optionally repeat step 21 with `minecraft:honey_block` (tagged
    `minecraft:snow_layer_can_survive_on`) instead of ice under a migrated stack, to confirm the
    OTHER side of the predicate: honey block is not face-full, but migrated snow must still
    survive on it, matching vanilla.

## 7. Report back

Record, per step: pass/fail, the exact coordinates/column used, and (for the melt check) how long
melting took and the exact item drop observed. Flag anything that doesn't match this fixture's
expectations before this ticket moves past review.
