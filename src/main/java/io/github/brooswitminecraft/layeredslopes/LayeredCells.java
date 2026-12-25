package io.github.brooswitminecraft.layeredslopes;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Takes one layer of a material out of a cell, adds one, or moves one to another cell, for any layered
 * block of any mod, on the floor, the ceiling or a wall. Each call looks at the world as it is at that moment
 * and either moves exactly one layer and returns {@code true}, or changes nothing and returns
 * {@code false}. So a caller that spends or gains material only on {@code true} can never lose or double
 * a layer, even when two of them want the last one in the same tick.
 *
 * <p>To carry a layer from one cell to another, use {@link #moveLayer}. Taking and adding are not safe as
 * a pair: a last layer can be the very thing the target rests on or hangs from, so the add that was
 * possible before the take fails after it.
 *
 * <p>Where a layer goes is named by the direction to what holds it: {@link Direction#DOWN} for the floor,
 * {@link Direction#UP} for the ceiling, and the four others for a wall on that side. The methods that take
 * an {@link Anchor} are the same thing for floor and ceiling only. On a wall a material is another block
 * (see {@link LayeredMaterials#sideOf}), but callers go on naming the layered block; a material without a
 * wall form answers {@code false} there.
 *
 * <p>A call counts only if its cells end up holding the exact material, layers and support it asked for,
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
 * try the next cell away from the support, which is an ordinary call of its own. Cells in chunks
 * that aren't loaded, and cells above or below the world, are left alone.
 */
public final class LayeredCells {
    /** Cells that a call is changing right now. Only the server thread gets here. */
    private static final Set<GlobalPos> CHANGING = new HashSet<>();
    private static final List<Property<?>> AMOUNT_AND_PLACE =
            List.of(LayeredBlock.LAYERS, LayeredBlock.ANCHOR, LayeredSideBlock.SUPPORT);

    private LayeredCells() {}

    /** Whether {@link #takeLayer} would succeed right now. */
    public static boolean canTakeLayer(ServerLevel level, BlockPos pos, LayeredBlock material) {
        return afterTaking(level, pos, material) != null;
    }

    /**
     * Takes one layer of {@code material}. Layers on a floor, ceiling or wall get one thinner and keep their
     * support and every other property; the last layer leaves air. An ordinary block of the same material (see
     * {@link LayeredMaterials}) becomes its layered block, one layer short of full, and keeps the
     * properties both blocks have, such as snowy grass. Fails if the cell holds anything else. As with any
     * change to a block, neighbors react: snow on top falls off once the block is no longer full.
     */
    public static boolean takeLayer(ServerLevel level, BlockPos pos, LayeredBlock material) {
        BlockState after = afterTaking(level, pos, material);
        return after != null && change(level, pos.immutable(), after);
    }

    /** Whether {@link #addLayer(ServerLevel, BlockPos, LayeredBlock, Anchor)} would succeed right now. */
    public static boolean canAddLayer(ServerLevel level, BlockPos pos, LayeredBlock material, Anchor anchor) {
        return canAddLayer(level, pos, material, support(anchor));
    }

    /** Whether {@link #addLayer(ServerLevel, BlockPos, LayeredBlock, Direction)} would succeed right now. */
    public static boolean canAddLayer(ServerLevel level, BlockPos pos, LayeredBlock material, Direction support) {
        return afterAdding(new View(level, null, null), pos, material, support) != null;
    }

    /** {@link #addLayer(ServerLevel, BlockPos, LayeredBlock, Direction)} for floor and ceiling. */
    public static boolean addLayer(ServerLevel level, BlockPos pos, LayeredBlock material, Anchor anchor) {
        return addLayer(level, pos, material, support(anchor));
    }

    /**
     * Adds one layer of {@code material}. A stack of that material on that support gets one layer thicker
     * and keeps every other property. In air a new single layer starts, but only where it would stay:
     * on the floor with something below, on the ceiling with something above and air below (the rule
     * {@link GravityLayeredBlock} settles by), on a wall whose face is solid all over (see
     * {@link LayeredSideBlock}). Fails if the stack is full, and for any other block: nothing is replaced,
     * not even plants, snow or water.
     */
    public static boolean addLayer(ServerLevel level, BlockPos pos, LayeredBlock material, Direction support) {
        BlockState after = afterAdding(new View(level, null, null), pos, material, support);
        return after != null && change(level, pos.immutable(), after);
    }

    /** Whether {@link #moveLayer(ServerLevel, BlockPos, BlockPos, LayeredBlock, Anchor)} would succeed right now. */
    public static boolean canMoveLayer(ServerLevel level, BlockPos from, BlockPos to, LayeredBlock material, Anchor anchor) {
        return canMoveLayer(level, from, to, material, support(anchor));
    }

    /** Whether {@link #moveLayer(ServerLevel, BlockPos, BlockPos, LayeredBlock, Direction)} would succeed right now. */
    public static boolean canMoveLayer(ServerLevel level, BlockPos from, BlockPos to, LayeredBlock material, Direction support) {
        BlockState left = afterTaking(level, from, material);
        return left != null && afterMoving(level, from, left, to, material, support) != null;
    }

    /** {@link #moveLayer(ServerLevel, BlockPos, BlockPos, LayeredBlock, Direction)} for floor and ceiling. */
    public static boolean moveLayer(ServerLevel level, BlockPos from, BlockPos to, LayeredBlock material, Anchor anchor) {
        return moveLayer(level, from, to, material, support(anchor));
    }

    /**
     * Moves one layer of {@code material} from {@code from} onto the stack at {@code to} that
     * {@code support} holds: a {@link #takeLayer} and an {@link #addLayer} that either both happen or both
     * don't. The target is judged by how things stand once the layer has left, so a last layer can't move
     * to a place that only it held up, whether that place is empty or already has a stack, and none can
     * start on a wall that is no longer solid without it. If either cell doesn't end up as asked, or
     * another block changes the source before its layer leaves, both are put back as they were when the
     * call began.
     */
    public static boolean moveLayer(ServerLevel level, BlockPos from, BlockPos to, LayeredBlock material, Direction support) {
        BlockState left = afterTaking(level, from, material);
        BlockState grown = left == null ? null : afterMoving(level, from, left, to, material, support);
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
     * Whether a cell holds the same block, with the same layers on the same support. Other properties may
     * differ, because neighbors change them for good reasons: grass stops being snowy when its snow falls off.
     */
    private static boolean holds(ServerLevel level, BlockPos pos, BlockState wanted) {
        BlockState now = level.getBlockState(pos);
        return now == wanted || now.is(wanted.getBlock())
                && AMOUNT_AND_PLACE.stream().allMatch(property -> !wanted.hasProperty(property)
                        || now.getValue(property).equals(wanted.getValue(property)));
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
        BlockState thinner = state.hasProperty(LayeredBlock.LAYERS) ? state
                : material.withPropertiesOf(state).setValue(LayeredBlock.ANCHOR, restingAnchor(level, pos));
        return thinner.setValue(LayeredBlock.LAYERS, form.layers() - 1);
    }

    /** The target after a move, seen with the source already as thin as the move leaves it. */
    @Nullable
    private static BlockState afterMoving(ServerLevel level, BlockPos from, BlockState left, BlockPos to,
            LayeredBlock material, Direction support) {
        return from.equals(to) ? null : afterAdding(new View(level, from, left), to, material, support);
    }

    @Nullable
    private static BlockState afterAdding(View view, BlockPos pos, LayeredBlock material, Direction support) {
        if (!isOpen(view.level, pos)) {
            return null;
        }
        return support.getAxis().isHorizontal() ? afterAddingToWall(view, pos, material, support)
                : afterAddingToFloorOrCeiling(view, pos, material, support == Direction.UP ? Anchor.CEILING : Anchor.FLOOR);
    }

    @Nullable
    private static BlockState afterAddingToFloorOrCeiling(View view, BlockPos pos, LayeredBlock material, Anchor anchor) {
        BlockState state = view.at(pos);
        LayeredSupport.Action needed = anchor.isCeiling()
                ? LayeredSupport.Action.LAYER_UPWARD : LayeredSupport.Action.ORDINARY;
        boolean stays = resting(view, pos) == needed;
        if (state.is(material)) {
            int layers = state.getValue(LayeredBlock.LAYERS);
            // A stack that is there already only has to stay when the cell right above or below it empties.
            boolean losesNeighbor = view.empties(pos.above()) || view.empties(pos.below());
            return state.getValue(LayeredBlock.ANCHOR) == anchor && LayerMath.canAddLayer(layers) && (stays || !losesNeighbor)
                    ? state.setValue(LayeredBlock.LAYERS, layers + 1) : null;
        }
        return state.isAir() && stays
                ? material.defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor)
                        .setValue(LayeredBlock.LAYERS, LayerMath.MIN_LAYERS)
                : null;
    }

    @Nullable
    private static BlockState afterAddingToWall(View view, BlockPos pos, LayeredBlock material, Direction support) {
        BlockPos wallPos = pos.relative(support);
        if (!view.level.isLoaded(wallPos)) {
            return null;
        }
        BlockState state = view.at(pos);
        BlockState wall = view.at(wallPos);
        if (state.getBlock() instanceof LayeredSideBlock side && side.material() == material) {
            int layers = state.getValue(LayeredSideBlock.LAYERS);
            return state.getValue(LayeredSideBlock.SUPPORT) == support && LayerMath.canAddLayer(layers)
                    && LayeredSideBlock.isHeldBy(view.level, wallPos, wall, support) ? state.setValue(LayeredSideBlock.LAYERS, layers + 1) : null;
        }
        if (!state.isAir() || !LayeredSideBlock.canStartOn(view.level, wallPos, wall, support)) {
            return null;
        }
        return LayeredMaterials.sideOf(material)
                .map(side -> side.defaultBlockState().setValue(LayeredSideBlock.SUPPORT, support)
                        .setValue(LayeredSideBlock.LAYERS, LayerMath.MIN_LAYERS))
                .orElse(null);
    }

    private static Direction support(Anchor anchor) {
        return anchor.isCeiling() ? Direction.UP : Direction.DOWN;
    }

    /** A block that hangs from something with only air below it stays up there when it gets thinner. */
    private static Anchor restingAnchor(ServerLevel level, BlockPos pos) {
        return resting(new View(level, null, null), pos) == LayeredSupport.Action.LAYER_UPWARD ? Anchor.CEILING : Anchor.FLOOR;
    }

    private static LayeredSupport.Action resting(View view, BlockPos pos) {
        return LayeredSupport.resolve(!view.at(pos.below()).isAir(), !view.at(pos.above()).isAir());
    }

    /** The world, but with {@code left} in {@code from} already, if a layer is about to leave that cell. */
    private record View(ServerLevel level, @Nullable BlockPos from, @Nullable BlockState left) {
        BlockState at(BlockPos pos) {
            return pos.equals(from) ? left : level.getBlockState(pos);
        }

        boolean empties(BlockPos pos) {
            return pos.equals(from) && left.isAir();
        }
    }
}
