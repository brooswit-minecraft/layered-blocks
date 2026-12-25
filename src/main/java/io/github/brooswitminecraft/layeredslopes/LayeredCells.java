package io.github.brooswitminecraft.layeredslopes;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Takes one layer of a material out of a cell, adds one, or moves one to another cell, for any layered
 * block of any mod, on the floor or the ceiling. Each call looks at the world as it is at that moment
 * and either moves exactly one layer and returns {@code true}, or changes nothing and returns
 * {@code false}. So a caller that spends or gains material only on {@code true} can never lose or double
 * a layer, even when two of them want the last one in the same tick.
 *
 * <p>To carry a layer from one cell to another, use {@link #moveLayer}. Taking and adding are not safe as
 * a pair: a last layer can be the very thing the target rests on or hangs from, so the add that was
 * possible before the take fails after it.
 *
 * <p>Nothing here protects any block. Bedrock has layers like every other material, so a caller must
 * leave out what it may not touch (unbreakable blocks, claims, builds) before it calls.
 *
 * <p>Adding never spills into the next cell: a full cell answers {@code false}, and the caller may then
 * try the cell above (floor) or below (ceiling), which is an ordinary call of its own. Cells in chunks
 * that aren't loaded, and cells above or below the world, are left alone.
 */
public final class LayeredCells {
    private LayeredCells() {}

    /** Whether {@link #takeLayer} would succeed right now. */
    public static boolean canTakeLayer(ServerLevel level, BlockPos pos, LayeredBlock material) {
        return afterTaking(level, pos, material) != null;
    }

    /**
     * Takes one layer of {@code material}. A layered block gets one layer thinner and keeps its anchor
     * and every other property; its last layer leaves air. An ordinary block of the same material (see
     * {@link LayeredMaterials}) becomes its layered block, one layer short of full, and keeps the
     * properties both blocks have, such as snowy grass. Fails if the cell holds anything else.
     */
    public static boolean takeLayer(ServerLevel level, BlockPos pos, LayeredBlock material) {
        BlockState after = afterTaking(level, pos, material);
        return after != null && change(level, pos, after);
    }

    /** Whether {@link #addLayer} would succeed right now. */
    public static boolean canAddLayer(ServerLevel level, BlockPos pos, LayeredBlock material, Anchor anchor) {
        return afterAdding(level, pos, material, anchor, null) != null;
    }

    /**
     * Adds one layer of {@code material}. A stack of that material on that anchor gets one layer thicker
     * and keeps every other property. In air a new single layer starts, but only where it would stay:
     * on the floor with something below, on the ceiling with something above and air below (the rule
     * {@link GravityLayeredBlock} settles by). Fails if the stack is full, and for any other block:
     * nothing is replaced, not even plants, snow or water.
     */
    public static boolean addLayer(ServerLevel level, BlockPos pos, LayeredBlock material, Anchor anchor) {
        BlockState after = afterAdding(level, pos, material, anchor, null);
        return after != null && change(level, pos, after);
    }

    /** Whether {@link #moveLayer} would succeed right now. */
    public static boolean canMoveLayer(ServerLevel level, BlockPos from, BlockPos to, LayeredBlock material, Anchor anchor) {
        BlockState left = afterTaking(level, from, material);
        return left != null && afterMoving(level, from, left, to, material, anchor) != null;
    }

    /**
     * Moves one layer of {@code material} from {@code from} onto the {@code anchor} stack at {@code to}:
     * a {@link #takeLayer} and an {@link #addLayer} that either both happen or both don't. The target is
     * judged by how things stand once the layer has left, so a last layer can't move to a place that only
     * it held up. If either block refuses to change, the other cell is put back as it was.
     */
    public static boolean moveLayer(ServerLevel level, BlockPos from, BlockPos to, LayeredBlock material, Anchor anchor) {
        BlockState left = afterTaking(level, from, material);
        BlockState grown = left == null ? null : afterMoving(level, from, left, to, material, anchor);
        if (grown == null) {
            return false;
        }
        BlockState source = level.getBlockState(from);
        BlockState target = level.getBlockState(to);
        if (!change(level, to, grown)) {
            return false;
        }
        // Blocks beside the target have reacted by now, so make sure the source is still what was counted.
        if (level.getBlockState(from) == source && change(level, from, left)) {
            return true;
        }
        if (level.getBlockState(to) == grown) {
            level.setBlock(to, target, Block.UPDATE_ALL);
        }
        return false;
    }

    /** Sets a block and tells whether it took: a block of another mod may put itself back at once. */
    private static boolean change(ServerLevel level, BlockPos pos, BlockState after) {
        BlockState before = level.getBlockState(pos);
        return level.setBlock(pos, after, Block.UPDATE_ALL) && level.getBlockState(pos) != before;
    }

    @Nullable
    private static BlockState afterTaking(ServerLevel level, BlockPos pos, LayeredBlock material) {
        if (!level.isLoaded(pos)) {
            return null;
        }
        BlockState state = level.getBlockState(pos);
        LayeredForm form = LayeredMaterials.formOf(state).orElse(null);
        if (form == null || form.block() != material) {
            return null;
        }
        if (form.layers() == LayerMath.MIN_LAYERS) {
            return Blocks.AIR.defaultBlockState();
        }
        BlockState thinner = state.is(material) ? state
                : material.withPropertiesOf(state).setValue(LayeredBlock.ANCHOR, restingAnchor(level, pos));
        return thinner.setValue(LayeredBlock.LAYERS, form.layers() - 1);
    }

    /** The target after a move, seen with the source already as thin as the move leaves it. */
    @Nullable
    private static BlockState afterMoving(ServerLevel level, BlockPos from, BlockState left, BlockPos to,
            LayeredBlock material, Anchor anchor) {
        return from.equals(to) ? null : afterAdding(level, to, material, anchor, left.isAir() ? from : null);
    }

    /** @param emptied a cell to count as air although it isn't yet, or null */
    @Nullable
    private static BlockState afterAdding(ServerLevel level, BlockPos pos, LayeredBlock material, Anchor anchor,
            @Nullable BlockPos emptied) {
        if (!level.isLoaded(pos)) {
            return null;
        }
        BlockState state = level.getBlockState(pos);
        if (state.is(material)) {
            int layers = state.getValue(LayeredBlock.LAYERS);
            return state.getValue(LayeredBlock.ANCHOR) == anchor && LayerMath.canAddLayer(layers)
                    ? state.setValue(LayeredBlock.LAYERS, layers + 1) : null;
        }
        LayeredSupport.Action needed = anchor.isCeiling()
                ? LayeredSupport.Action.LAYER_UPWARD : LayeredSupport.Action.ORDINARY;
        return state.isAir() && support(level, pos, emptied) == needed
                ? material.defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor)
                        .setValue(LayeredBlock.LAYERS, LayerMath.MIN_LAYERS)
                : null;
    }

    /** A block that hangs from something with only air below it stays up there when it gets thinner. */
    private static Anchor restingAnchor(ServerLevel level, BlockPos pos) {
        return support(level, pos, null) == LayeredSupport.Action.LAYER_UPWARD ? Anchor.CEILING : Anchor.FLOOR;
    }

    private static LayeredSupport.Action support(ServerLevel level, BlockPos pos, @Nullable BlockPos emptied) {
        return LayeredSupport.resolve(holds(level, pos.below(), emptied), holds(level, pos.above(), emptied));
    }

    private static boolean holds(ServerLevel level, BlockPos pos, @Nullable BlockPos emptied) {
        return !pos.equals(emptied) && !level.getBlockState(pos).isAir();
    }
}
