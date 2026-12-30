package io.github.brooswitminecraft.layeredslopes;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Layers of a {@link LayeredBlock}'s material on a wall. A separate block, so the layered block itself
 * keeps exactly the states it always had and old worlds, structures and commands read the same.
 * {@link #SUPPORT} points at the wall; the layers grow away from it, up to a full block.
 *
 * <p>It has no item of its own: it is placed with, picked as, named like and dropped as the material's
 * layered block. A material has a wall form once such a block is registered for it, by any mod (see
 * {@link LayeredMaterials#sideOf}).
 *
 * <p>Layers start only on a full, solid wall face next to air, and stay while there is one. Only a wall of
 * layers may be worn thinner behind them ({@link #isHeldBy}). Without a wall they turn into the same number
 * of floor or ceiling layers in the same cell, which then settle or fall as usual.
 *
 * <p>Slopes don't apply: wall layers are always flat, and a floor or ceiling layer beside them keeps the
 * shape it would have beside air (or beside a full block, at sixteen layers).
 */
public class LayeredSideBlock extends Block implements LiquidBlockContainer {
    public static final MapCodec<LayeredSideBlock> CODEC = sideCodec(LayeredSideBlock::new);
    /** The very property layered blocks use, so what reads a material's layers reads these too. */
    public static final IntegerProperty LAYERS = LayeredBlock.LAYERS;
    /** From this cell to the wall. */
    public static final DirectionProperty SUPPORT = DirectionProperty.create("support", Direction.Plane.HORIZONTAL);

    /** How long to wait before looking again at a wall whose chunk isn't loaded. */
    static final int LOOK_AGAIN_TICKS = 20;

    private static final Map<Direction, VoxelShape[]> SHAPES = buildShapes();

    private final Supplier<? extends LayeredBlock> material;

    public LayeredSideBlock(Supplier<? extends LayeredBlock> material, Properties properties) {
        // The game calls any shape a block tall solid, which even one layer on a wall is. Layers aren't:
        // rain and heightmaps would treat a film as a full block.
        super(properties.forceSolidOff());
        this.material = material;
        registerDefaultState(stateDefinition.any().setValue(LAYERS, LayerMath.MIN_LAYERS).setValue(SUPPORT, Direction.NORTH));
    }

    @FunctionalInterface
    protected interface Factory<B extends LayeredSideBlock> {
        B create(Supplier<? extends LayeredBlock> material, Properties properties);
    }

    protected static <B extends LayeredSideBlock> MapCodec<B> sideCodec(Factory<B> factory) {
        return RecordCodecBuilder.mapCodec(instance -> instance.group(
                LayeredForm.BLOCK_CODEC.fieldOf("material").forGetter(LayeredSideBlock::material),
                propertiesCodec()
        ).apply(instance, (material, properties) -> factory.create(() -> material, properties)));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    /** The layered block these layers are made of. */
    public final LayeredBlock material() {
        return material.get();
    }

    /** Whether layers may start on this wall. {@code support} points from the layers to the wall. */
    static boolean canStartOn(BlockGetter level, BlockPos wallPos, BlockState wall, Direction support) {
        return !wall.canBeReplaced() && wall.isFaceSturdy(level, wallPos, support.getOpposite());
    }

    /**
     * Whether layers that are already there stay: on whatever they could start on, and on a wall of a layered
     * material ({@link LayeredMaterials#formOf}) however thin it has become, because taking a layer from a wall
     * mustn't strip its coat. A fence, a ladder, a torch or a slab in the wall's place holds nothing.
     */
    static boolean isHeldBy(BlockGetter level, BlockPos wallPos, BlockState wall, Direction support) {
        return canStartOn(level, wallPos, wall, support)
                || !wall.canBeReplaced() && LayeredMaterials.formOf(wall).isPresent();
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LAYERS, SUPPORT);
    }

    private static Map<Direction, VoxelShape[]> buildShapes() {
        Map<Direction, VoxelShape[]> shapes = new EnumMap<>(Direction.class);
        for (Direction support : Direction.Plane.HORIZONTAL) {
            VoxelShape[] byLayers = new VoxelShape[LayerMath.MAX_LAYERS + 1];
            for (int layers = LayerMath.MIN_LAYERS; layers <= LayerMath.MAX_LAYERS; layers++) {
                int open = LayerMath.MAX_LAYERS - layers;
                byLayers[layers] = switch (support) {
                    case NORTH -> Block.box(0, 0, 0, 16, 16, layers);
                    case SOUTH -> Block.box(0, 0, open, 16, 16, 16);
                    case WEST -> Block.box(0, 0, 0, layers, 16, 16);
                    default -> Block.box(open, 0, 0, 16, 16, 16);
                };
            }
            shapes.put(support, byLayers);
        }
        return shapes;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(SUPPORT))[state.getValue(LAYERS)];
    }

    @Override
    protected boolean useShapeForLightOcclusion(BlockState state) {
        return true;
    }

    /** No seams inside a coat that covers several cells; on a see-through material they would show. */
    @Override
    protected boolean skipRendering(BlockState state, BlockState adjacent, Direction direction) {
        return adjacent.is(this) && direction.getAxis() != state.getValue(SUPPORT).getAxis()
                && adjacent.getValue(SUPPORT) == state.getValue(SUPPORT)
                && adjacent.getValue(LAYERS) >= state.getValue(LAYERS)
                || super.skipRendering(state, adjacent, direction);
    }

    /** Mobs walk past a thin coat, as past a ladder (three sixteenths). A thicker one is in their way. */
    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return type == PathComputationType.LAND && state.getValue(LAYERS) <= 3;
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
            LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (direction == state.getValue(SUPPORT) && !isHeldBy(level, neighborPos, neighborState, direction)) {
            level.scheduleTick(pos, this, 1);
            // Scheduling alone doesn't make the game save this chunk. The wall may be in the next one, and if
            // both unload before the tick, a chunk that was already saved would come back without it.
            level.getChunk(pos).setUnsaved(true);
        }
        return super.updateShape(state, direction, neighborState, level, pos, neighborPos);
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        Direction support = state.getValue(SUPPORT);
        BlockPos wall = pos.relative(support);
        if (!level.isLoaded(wall)) {
            // Across a chunk border. Don't load it, but don't forget the question either.
            level.scheduleTick(pos, this, LOOK_AGAIN_TICKS);
            return;
        }
        if (isHeldBy(level, wall, level.getBlockState(wall), support)) {
            return;
        }
        LayeredBlock layered = material();
        boolean hangs = LayeredSupport.resolve(!level.getBlockState(pos.below()).isAir(),
                !level.getBlockState(pos.above()).isAir()) == LayeredSupport.Action.LAYER_UPWARD;
        level.setBlock(pos, layered.defaultBlockState()
                .setValue(LayeredBlock.ANCHOR, hangs ? Anchor.CEILING : Anchor.FLOOR)
                .setValue(LayeredBlock.LAYERS, state.getValue(LAYERS)), Block.UPDATE_ALL);
        // With nothing below or above either, the material's own rule takes it from here: it falls.
        level.scheduleTick(pos, layered, 1);
    }

    /** One more layer of the same material, from its open face or into its cell from beside it. */
    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        return context.getItemInHand().is(asItem()) && LayerMath.canAddLayer(state.getValue(LAYERS))
                && (!context.replacingClickedOnBlock()
                        || context.getClickedFace() == state.getValue(SUPPORT).getOpposite());
    }

    /** As for {@link LayeredBlock}: real material, which no fluid washes away or fills. */
    @Override
    protected boolean canBeReplaced(BlockState state, Fluid fluid) {
        return false;
    }

    @Override
    public boolean canPlaceLiquid(Player player, BlockGetter level, BlockPos pos, BlockState state, Fluid fluid) {
        return false;
    }

    @Override
    public boolean placeLiquid(LevelAccessor level, BlockPos pos, BlockState state, FluidState fluid) {
        return false;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(SUPPORT, rotation.rotate(state.getValue(SUPPORT)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(SUPPORT, mirror.mirror(state.getValue(SUPPORT)));
    }

    @Override
    public Item asItem() {
        return material().asItem();
    }

    @Override
    public String getDescriptionId() {
        return material().getDescriptionId();
    }

    /** Whatever the same number of layers drops on the floor. */
    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return material().defaultBlockState().setValue(LayeredBlock.LAYERS, state.getValue(LAYERS)).getDrops(params);
    }
}
