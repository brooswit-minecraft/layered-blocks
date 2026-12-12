# MINECRAFT-635: disposable save/reopen fixture for Tayne

Manual, in-game verification that existing vanilla thin snow converts on load and the result
(collision, melt, persistence) survives a save/reopen cycle. Not automated -- the ticket reserves
this specific check for a real client/server round trip, separate from the no-boot unit tests and
the existing Minecraft-boot GameTest suite (both already run in CI).

No dependency on Smooth Slopes, Slanted, or FreeTerraForged -- run with only this mod (and any
mods it already requires) enabled, so the check reflects the base-mod behavior the ticket asks
for. Optional Slanted compatibility is explicitly checked separately, not part of this fixture.

## 1. Build a disposable world with pre-existing vanilla snow

1. Create a brand-new single-player world (any seed; a flat/superflat world type makes placement
   easiest) with this mod's build installed, but **do not** let the mod's own snow-conversion
   code run yet -- the point is to start from real vanilla snow, not from something this mod
   already touched.
2. In creative mode, lay down a small test patch of vanilla snow layers at varying thickness, each
   on solid ground (vanilla `SnowLayerBlock#canSurvive` requires a solid block below), e.g.:
   - One column at 1 layer (`/setblock X Y Z minecraft:snow[layers=1]`)
   - One column at 4 layers (`minecraft:snow[layers=4]`)
   - One column at 8 layers (`minecraft:snow[layers=8]`)
   - Leave one column of full `minecraft:snow_block` and one of plain `minecraft:dirt` nearby as
     negative controls -- these must never convert.
3. Quit to title (or `/stop`) without re-entering the world yet, to be sure the chunk containing
   this patch is actually written to disk as real vanilla snow, not just held in memory.

## 2. First load: confirm conversion

4. Re-open the world. As the chunk with the test patch loads, the 1/4/8-layer columns should
   become this mod's `layered_snow_block` (FLOOR-anchored, migrated) at 2/8/16 layers; the full
   `minecraft:snow_block` and `minecraft:dirt` columns must be untouched.
5. **Collision**: walk onto the 1-layer (now 2-layer-mapped) column -- you should pass through it
   with no step-up/bump, matching vanilla's non-colliding single layer. The 8-layer (now 16)
   column should feel almost, but not quite, like standing on a full block (collision height is
   14/16, one vanilla layer short of the full 16/16 visual height).
6. **Persistence**: `/save-all`, quit to title, and re-open the world again. The converted columns
   must still read as `layered_snow_block` at the same mapped layer counts (use F3 to check the
   targeted block, or `/data get block X Y Z`) -- this is the real save/reload round trip the
   no-boot NBT test in the previous round's intent was standing in for.
7. Re-trigger a load of that same chunk a third time (e.g. move far enough away and back, or
   `/forceload`) and confirm nothing changes further -- repeat-safety.

## 3. Melt-in-light check

8. Pick one of the already-converted columns (or place a fresh vanilla snow column and let it
   convert on the next load) in a fully dark, enclosed space -- confirm it does **not** melt after
   several minutes / several `/time add` jumps.
9. Break it out into direct sunlight, or place a strong light source (torch/glowstone) directly
   adjacent so the cell's block light reads above vanilla's own melt threshold, and `/time set day`
   if needed. Within a short time the stack should disappear entirely (not decay layer-by-layer)
   and drop `layered_snow_block` items -- confirm the item count dropped matches the layer count
   that melted.
10. Repeat step 9 on a **hand-placed** `layered_snow_block` stack of the same thickness (not one
    converted from vanilla snow) in the same bright spot -- it must NOT melt. This is the
    migrated-vs-crafted distinction the ticket requires: only snow that actually came from
    converting real vanilla thin snow should melt in light.

## 4. New-chunk / future-snowfall exclusion check (self-review 58565/58566)

11. With the mod already installed and running, walk far enough into unexplored terrain (a snowy
    biome, if the world seed/settings allow one) to force genuinely NEW chunk generation --
    chunks that did not exist on disk before this session. If vanilla worldgen naturally places
    any `minecraft:snow` layers there, confirm they are **not** converted on that first load.
12. `/save-all`, quit to title, and re-open the world so that same chunk reloads (now reported as
    a non-new load). Confirm that snow is STILL not converted -- this is the durable
    exclusion the fix adds: a chunk excluded as new must stay excluded on every later reload, not
    just its first one.
13. Optionally, if Atmosphere's weather is running, let it accumulate fresh vanilla snow on that
    same chunk, then reload again -- confirm that snow is also left alone. This is the "future
    snowfall stays out of this task" guarantee the ticket and John (comment 58562) call for.

## 5. Report back

Record, per step: pass/fail, the exact coordinates/column used, and (for the melt check) how long
melting took and the exact item drop observed. Flag anything that doesn't match this fixture's
expectations before this ticket moves past review.
