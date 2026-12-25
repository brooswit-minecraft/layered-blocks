# Using layers from another mod

Everything here is in `io.github.brooswitminecraft.layeredslopes` and works for the layered blocks of
any mod, on the floor and on the ceiling. A mod that uses it needs only Layered Blocks.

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

## Look up a material

- `LayeredMaterials.formOf(BlockState)`: the layered block and the number of layers in that state, for a
  layered block or an ordinary block that has one. Empty for anything else.
- `LayeredMaterials.fullBlockOf(LayeredBlock)`: the ordinary block of that material, if there is one.

Both find nothing before a world's data is loaded.

## Move one layer

On the server thread, with a `ServerLevel`:

- `LayeredCells.takeLayer(level, pos, material)`: one layer thinner. The last layer leaves air. An
  ordinary block of the material becomes its layered block, one layer short of full, hanging from the
  ceiling if that is all that holds it.
- `LayeredCells.addLayer(level, pos, material, anchor)`: one layer thicker, or a first layer in air where
  it would stay put.
- `LayeredCells.moveLayer(level, from, to, material, anchor)`: one layer from one cell to another. Both
  cells change or neither does.
- `canTakeLayer`, `canAddLayer` and `canMoveLayer`: the same question without changing anything.

Each returns `true` only if exactly one layer moved, and otherwise changes nothing. Spend or hand out
material only on `true`. Asking first is not a reservation: something else may take the layer in between,
so go by the answer of the call that moves it.

Every other property is kept, and an ordinary block passes on the ones both blocks have, such as
`snowy`. Adding never spills into the next cell; when a stack is full, call again for the cell above it
(floor) or below it (ceiling). It never replaces another block, plants, snow and water included.

Use `moveLayer` to carry a layer between cells, never a take followed by an add. When the last layer of a
stack is what the target rests on or hangs from, `canAddLayer` says yes, the take removes that support,
and the add then fails: one layer lost. `moveLayer` judges the target as it will be without the layer,
and puts the first cell back if the second one refuses to change.

When the other side isn't a layer (gas, an item, a counter), do the step that can fail last:

- **From a layer into something else:** make sure there is room for it first, then call `takeLayer`, and
  hand out the material only on `true`. Don't take first and plan to put the layer back with `addLayer`.
- **From something else into a layer:** call `addLayer` first, and spend the material only on `true`.

## What you may touch

The calls protect nothing. Every material in the map counts, and bedrock is one of them. Before you take
from a block, apply your own rules for blocks that can't be broken, claimed land and players' builds. A
negative `state.getDestroySpeed(level, pos)` is how the game marks unbreakable blocks, and it is negative
for bedrock layers too.
