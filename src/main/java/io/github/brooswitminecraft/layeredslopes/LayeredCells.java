package io.github.brooswitminecraft.layeredslopes;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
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
 * <p>A call counts only if its cells end up holding the exact material, layers and anchor it asked for,
 * once every neighbor has reacted. Otherwise the answer is {@code false} and all its cells get back the
 * states they had when the call began, no matter who changed them since: also a move's source that
 * another block edited directly before the move got to it, and also when it was the target that refused.
 * So on {@code false} such an edit is undone too. While a call runs, any other call on its cells answers
 * {@code false}, so a neighbor that reacts by taking a layer through this class never spends one that is
 * then put back; one that sets those cells itself gets no such protection.
 *
 * <p>Two limits. A block that keeps changing what is put back ends up with its own result, with a warning
 * in the log. And a call made from inside a neighbor update returns before the neighbors of its own cells
 * react, so what they do then comes after the answer.
 *
 * <p>Nothing here protects any block. Bedrock has layers like every other material, so a caller must
 * leave out what it may not touch (unbreakable blocks, claims, builds) before it calls.
 *
 * <p>Adding never spills into the next cell: a full cell answers {@code false}, and the caller may then
 * try the cell above (floor) or below (ceiling), which is an ordinary call of its own. Cells in chunks
 * that aren't loaded, and cells above or below the world, are left alone.
 */
public final class LayeredCells {
    /** Cells that a call is changing right now. Only the server thread gets here. */
    private static final Set<GlobalPos> CHANGING = new HashSet<>();

    private LayeredCells() {}

    /** Whether {@link #takeLayer} would succeed right now. */
    public static boolean canTakeLayer(ServerLevel level, BlockPos pos, LayeredBlock material) {
        return afterTaking(level, pos, material) != null;
    }

    /**
     * Takes one layer of {@code material}. A layered block gets one layer thinner and keeps its anchor
     * and every other property; its last layer leaves air. An ordinary block of the same material (see
     * {@link LayeredMaterials}) becomes its layered block, one layer short of full, and keeps the
     * properties both blocks have, such as snowy grass. Fails if the cell holds anything else. As with any
     * change to a block, neighbors react: snow on top falls off once the block is no longer full.
     */
    public static boolean takeLayer(ServerLevel level, BlockPos pos, LayeredBlock material) {
        BlockState after = afterTaking(level, pos, material);
        return after != null && change(level, pos.immutable(), after);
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
        return after != null && change(level, pos.immutable(), after);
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
     * it held up, whether that place is empty or already has a stack. If either cell doesn't end up as
     * asked, or another block changes the source before its layer leaves, both are put back as they were
     * when the call began.
     */
    public static boolean moveLayer(ServerLevel level, BlockPos from, BlockPos to, LayeredBlock material, Anchor anchor) {
        BlockState left = afterTaking(level, from, material);
        BlockState grown = left == null ? null : afterMoving(level, from, left, to, material, anchor);
        return grown != null && changeBoth(level, from.immutable(), left, to.immutable(), grown);
    }

    private static boolean change(ServerLevel level, BlockPos pos, BlockState after) {
        BlockState before = level.getBlockState(pos);
        return alone(level, List.of(pos), () -> {
            level.setBlock(pos, after, Block.UPDATE_ALL);
            return holds(level, pos, after) || putBack(level, List.of(pos), List.of(before));
        });
    }

    private static boolean changeBoth(ServerLevel level, BlockPos from, BlockState left, BlockPos to, BlockState grown) {
        BlockState source = level.getBlockState(from);
        BlockState target = level.getBlockState(to);
        return alone(level, List.of(from, to), () -> {
            level.setBlock(to, grown, Block.UPDATE_ALL);
            // Blocks beside the target have reacted by now. If the source is no longer what the move was
            // worked out from, it ends here.
            if (holds(level, to, grown) && level.getBlockState(from) == source) {
                level.setBlock(from, left, Block.UPDATE_ALL);
                // And now the ones beside the source, the target among them.
                if (holds(level, from, left) && holds(level, to, grown)) {
                    return true;
                }
            }
            // The source first: the target may rest on it.
            return putBack(level, List.of(from, to), List.of(source, target));
        });
    }

    /**
     * Gives every cell of a failed call the state it had before the call, whoever changed it, and answers
     * {@code false}. Twice if need be, since blocks react to being put back too, also on each other's cells.
     */
    private static boolean putBack(ServerLevel level, List<BlockPos> cells, List<BlockState> before) {
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < cells.size(); i++) {
                if (level.getBlockState(cells.get(i)) != before.get(i)) {
                    level.setBlock(cells.get(i), before.get(i), Block.UPDATE_ALL);
                }
            }
        }
        for (int i = 0; i < cells.size(); i++) {
            if (!holds(level, cells.get(i), before.get(i))) {
                LayeredSlopesMod.LOGGER.warn("Couldn't put {} back at {} in {}: another mod made it {}", before.get(i),
                        cells.get(i).toShortString(), level.dimension().location(), level.getBlockState(cells.get(i)));
            }
        }
        return false;
    }

    /**
     * Whether a cell holds the same block, with the same layers on the same anchor. Other properties may
     * differ, because neighbors change them for good reasons: grass stops being snowy when its snow falls off.
     */
    private static boolean holds(ServerLevel level, BlockPos pos, BlockState wanted) {
        BlockState now = level.getBlockState(pos);
        return now == wanted || now.is(wanted.getBlock()) && (!(wanted.getBlock() instanceof LayeredBlock)
                || now.getValue(LayeredBlock.LAYERS).equals(wanted.getValue(LayeredBlock.LAYERS))
                        && now.getValue(LayeredBlock.ANCHOR) == wanted.getValue(LayeredBlock.ANCHOR));
    }

    /** Runs a change that no other call may interfere with in {@code cells}. */
    private static boolean alone(ServerLevel level, List<BlockPos> cells, BooleanSupplier change) {
        List<GlobalPos> places = cells.stream().map(pos -> GlobalPos.of(level.dimension(), pos)).toList();
        CHANGING.addAll(places);
        try {
            return change.getAsBoolean();
        } finally {
            places.forEach(CHANGING::remove);
        }
    }

    /** Whether a call may look at and change this cell now. */
    private static boolean isOpen(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos) && (CHANGING.isEmpty() || !CHANGING.contains(GlobalPos.of(level.dimension(), pos)));
    }

    @Nullable
    private static BlockState afterTaking(ServerLevel level, BlockPos pos, LayeredBlock material) {
        if (!isOpen(level, pos)) {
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
        if (!isOpen(level, pos)) {
            return null;
        }
        BlockState state = level.getBlockState(pos);
        LayeredSupport.Action needed = anchor.isCeiling()
                ? LayeredSupport.Action.LAYER_UPWARD : LayeredSupport.Action.ORDINARY;
        boolean stays = support(level, pos, emptied) == needed;
        if (state.is(material)) {
            int layers = state.getValue(LayeredBlock.LAYERS);
            // A stack that is there already only has to stay when the cell right above or below it empties.
            boolean losesNeighbor = pos.above().equals(emptied) || pos.below().equals(emptied);
            return state.getValue(LayeredBlock.ANCHOR) == anchor && LayerMath.canAddLayer(layers) && (stays || !losesNeighbor)
                    ? state.setValue(LayeredBlock.LAYERS, layers + 1) : null;
        }
        return state.isAir() && stays
                ? material.defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor)
                        .setValue(LayeredBlock.LAYERS, LayerMath.MIN_LAYERS)
                : null;
    }

    /** A block that hangs from something with only air below it stays up there when it gets thinner. */
    private static Anchor restingAnchor(ServerLevel level, BlockPos pos) {
        return support(level, pos, null) == LayeredSupport.Action.LAYER_UPWARD ? Anchor.CEILING : Anchor.FLOOR;
    }

    private static LayeredSupport.Action support(ServerLevel level, BlockPos pos, @Nullable BlockPos emptied) {
        return LayeredSupport.resolve(supports(level, pos.below(), emptied), supports(level, pos.above(), emptied));
    }

    private static boolean supports(ServerLevel level, BlockPos pos, @Nullable BlockPos emptied) {
        return !pos.equals(emptied) && !level.getBlockState(pos).isAir();
    }
}
