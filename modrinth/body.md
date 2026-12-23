# Layered Blocks

Layered floor and ceiling blocks for **Minecraft 1.21.1 / NeoForge**. Each block holds 1 to 16
layers of a vanilla material, so terrain, paths and builds can rise and fall in sixteenth-of-a-block
steps instead of whole blocks.

Formerly **Layered Slopes**. The mod id is still `layeredslopes`.

## What it adds

- **Layered versions of more than 60 vanilla materials:** dirt, grass, sand, gravel, stone,
  deepslate, terracotta, ice, snow, Nether and End blocks and more. Layered grass keeps its snowy
  look.
- **Floor and ceiling layers:** layers can hang from the block above as well as sit on the block
  below.
- **Real partial blocks:** placing a layer on a matching stack adds to it, up to a full block.
  Collision, outlines and rendering follow the layer count, and breaking a stack drops one item
  per layer.
- **Gravity:** a layered stack that loses its support re-anchors, falls, and merges into a
  matching stack where it lands.
- **Recipes:** a few stone slabs convert to and from layered blocks.

Layered Blocks adds blocks only. It doesn't generate terrain, grade land or move anything by
itself. Other mods build on it for that.

## The Layered Blocks family

- **Layered Block Slopes:** optional add-on. While it is installed on the server, neighbouring
  layered blocks render and collide as smooth slopes instead of flat steps. Without it, slopes
  stay off unless a world already turned them on in its settings.
- **Layered Block Generation:** smooths newly generated terrain with layered blocks.
- **Layered Block Vanilla Immersion:** grading with ordinary tools, and paths that wear in where
  players and mobs walk.
- **Layered Blocks Flowing Fluids Immersion:** flowing water slowly wears layered blocks away.

Each of these depends on Layered Blocks. Install Layered Blocks on both the server and every
client.

## Existing worlds

Worlds that used the layered blocks from Dynamic Terrain keep them: Layered Blocks registers the
same block ids (`dynamicterrain:layered_*`) with the same block states. Back up your world before
upgrading any mod.

## Source and issues

Source, release notes and issue tracker:
[github.com/brooswit-minecraft/layered-blocks](https://github.com/brooswit-minecraft/layered-blocks).
MIT licensed.
