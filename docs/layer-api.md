# Using layers from another mod

Everything here is in `io.github.brooswitminecraft.layeredslopes` and works for the layered blocks of
any mod, on the floor, on the ceiling and, for materials with a wall form, on walls. A mod that uses it
needs only Layered Blocks.

## Add a material

Register a `GravityLayeredBlock` (or your own subclass) under your own mod id, with an item, a creative
tab entry, 32 block models and a blockstate over `anchor` and `layers`. Placement, stacking, shapes,
falling, one item per layer and slopes come from the class.

If the material also exists as an ordinary block, say so in
`data/layeredslopes/data_maps/block/layered_form.json`, with only your own entries:

```json
{
  "values": {
    "yourmod:ash_block": "yourmod:layered_ash",
    "yourmod:low_ash_block": { "block": "yourmod:layered_low_ash", "layers": 15 }
  }
}
```

`layers` is how many layers the ordinary block is worth, 16 if left out. NeoForge merges this file from
every mod and data pack. Being listed converts nothing in a world by itself.

### On walls

Layers on walls are a block of their own, so the layered block and every state of it in old worlds stay as
they are. Dirt, glowstone and slime have one. To give yours one, register a `LayeredSideBlock` (or your own
subclass) with the layered block as its material, without an item:

```java
BLOCKS.registerBlock("layered_ash_side", properties -> new LayeredSideBlock(LAYERED_ASH, properties), ...);
```

It needs a blockstate over `support` (`north`, `east`, `south`, `west`: from the layers to their wall) and
`layers`, and 16 models. Nothing else has to be listed. Its item, name and drops are the layered block's.
The same item places it when a player clicks the side of a wall.

Wall layers start only on a full, solid wall face next to air, and they are always flat. If the wall goes, or
something without such a face takes its place (a fence, a ladder, a slab), they turn into the same number of
floor or ceiling layers in their cell, which then settle or fall. One thing may be thinner than a full wall:
anything `LayeredMaterials.formOf` knows, so taking a layer from a wall doesn't strip its coat. Fluids and
other blocks don't replace them.

A mod that moves fluids without asking the block in the way (`canBeReplaced`, `LiquidBlockContainer`) has
to be told about `LayeredSideBlock` as well as `LayeredBlock`: neither class extends the other.

## Look up a material

- `LayeredMaterials.formOf(BlockState)`: the layered block and the number of layers in that state, for a
  layered block, on a wall too, or an ordinary block that has one. Empty for anything else.
- `LayeredMaterials.fullBlockOf(LayeredBlock)`: the ordinary block of that material, if there is one.
- `LayeredMaterials.sideOf(LayeredBlock)`: the block for that material on walls, if any mod registered one.

The first two find nothing before a world's data is loaded. `sideOf` works once all blocks are registered,
from common setup on.

## Move one layer

On the server thread, with a `ServerLevel`:

- `LayeredCells.takeLayer(level, pos, material)`: one layer thinner. The last layer leaves air. An
  ordinary block of the material becomes its layered block, one layer short of full, hanging from the
  ceiling if that is all that holds it.
- `LayeredCells.addLayer(level, pos, material, anchor)`: one layer thicker, or a first layer in air where
  it would stay put.
- `LayeredCells.moveLayer(level, from, to, material, anchor)`: one layer from one cell to another. Both
  cells change or neither does.
- `addLayer(level, pos, material, support)` and `moveLayer(level, from, to, material, support)`: the same with
  a `Direction` from the cell to what holds the layer. `DOWN` is the floor, `UP` the ceiling, and the other
  four are walls. They answer `false` for a wall if the material has no wall form. `takeLayer` needs no
  direction.
- `canTakeLayer`, `canAddLayer` and `canMoveLayer`: the same question without changing anything.

Each returns `true` only if exactly one layer moved, and otherwise changes nothing. Spend or hand out
material only on `true`. Asking first is not a reservation: something else may take the layer in between,
so go by the answer of the call that moves it.

A call looks at its cells again after every neighbor has reacted, and says `true` only if they hold the
block, layers and anchor it asked for. Blocks may still change their other properties, as grass does when
the snow on it falls. Otherwise it says `false` and gives all its cells, both of them for a move, the
states they had when the call began:

- It doesn't matter who changed them. If a block reacts to the target by editing the source directly, that
  edit is undone as well, whether the target took its layer or refused it. A block that edits those cells
  itself during a call must not hand out or spend material for it; one that uses these calls is safe.
- A block that keeps changing what is put back ends up with its own result. The answer is still `false`,
  and the server log has a warning.
- While a call runs, every other call on its cells answers `false`, the `can...` ones too. So a block that
  reacts to its neighbor by taking a layer gets none out of a change that may yet be undone. Try again
  later, from a scheduled tick for example.
- From inside a neighbor update, a call returns before the neighbors of its cells have reacted. What they
  do to the cells then comes after the answer.

Every other property is kept, and an ordinary block passes on the ones both blocks have, such as
`snowy`. Adding never spills into the next cell; when a stack is full, call again for the cell above it
(floor) or below it (ceiling). It never replaces another block, plants, snow and water included.

Use `moveLayer` to carry a layer between cells, never a take followed by an add. When the last layer of a
stack is what the target rests on or hangs from, `canAddLayer` says yes, the take removes that support,
and the add then fails: one layer lost. `moveLayer` judges the target as it will be without the layer.
That goes for a stack that is there already as well as for an empty cell: it says no if the target would
fall or turn over once the layer has left.
It also says no to a wall that isn't a full, solid face any more without that layer.

When the other side isn't a layer (gas, an item, a counter), do the step that can fail last:

- **From a layer into something else:** make sure there is room for it first, then call `takeLayer`, and
  hand out the material only on `true`. Don't take first and plan to put the layer back with `addLayer`.
- **From something else into a layer:** call `addLayer` first, and spend the material only on `true`.

## What you may touch

The calls protect nothing. Every material in the map counts, and bedrock is one of them. Before you take
from a block, apply your own rules for blocks that can't be broken, claimed land and players' builds. A
negative `state.getDestroySpeed(level, pos)` is how the game marks unbreakable blocks, and it is negative
for bedrock layers too.
