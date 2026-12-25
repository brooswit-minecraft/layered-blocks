package io.github.brooswitminecraft.layeredslopes;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Takes one layer of a material out of a cell, or adds one, for any layered block of any mod, on the
 * floor or the ceiling. Each call looks at the world as it is at that moment and either moves exactly
 * one layer and returns {@code true}, or changes nothing and returns {@code false}. So a caller that
 * spends or gains material only on {@code true} can never lose or double a layer, even when two of
 * them want the last one in the same tick.
 *
 * <p>Only the one cell at {@code pos} changes. Adding never spills into the next cell: a full cell
 * answers {@code false}, and the caller may then try the cell above (floor) or below (ceiling), which
 * is an ordinary call of its own. Cells in chunks that aren't loaded are left alone.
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
        return after != null && level.setBlock(pos, after, Block.UPDATE_ALL);
    }

    /** Whether {@link #addLayer} would succeed right now. */
    public static boolean canAddLayer(ServerLevel level, BlockPos pos, LayeredBlock material, Anchor anchor) {
        return afterAdding(level, pos, material, anchor) != null;
    }

    /**
     * Adds one layer of {@code material}. A stack of that material on that anchor gets one layer thicker
     * and keeps every other property. In air a new single layer starts, but only where it would stay:
     * on the floor with something below, on the ceiling with something above and air below (the rule
     * {@link GravityLayeredBlock} settles by). Fails if the stack is full, and for any other block:
     * nothing is replaced, not even plants, snow or water.
     */
    public static boolean addLayer(ServerLevel level, BlockPos pos, LayeredBlock material, Anchor anchor) {
        BlockState after = afterAdding(level, pos, material, anchor);
        return after != null && level.setBlock(pos, after, Block.UPDATE_ALL);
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

    @Nullable
    private static BlockState afterAdding(ServerLevel level, BlockPos pos, LayeredBlock material, Anchor anchor) {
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
        return state.isAir() && support(level, pos) == needed
                ? material.defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor)
                        .setValue(LayeredBlock.LAYERS, LayerMath.MIN_LAYERS)
                : null;
    }

    /** A block that hangs from something with only air below it stays up there when it gets thinner. */
    private static Anchor restingAnchor(ServerLevel level, BlockPos pos) {
        return support(level, pos) == LayeredSupport.Action.LAYER_UPWARD ? Anchor.CEILING : Anchor.FLOOR;
    }

    private static LayeredSupport.Action support(ServerLevel level, BlockPos pos) {
        return LayeredSupport.resolve(!level.getBlockState(pos.below()).isAir(), !level.getBlockState(pos.above()).isAir());
    }
}
