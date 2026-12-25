package io.github.brooswitminecraft.layeredslopes;

import java.util.List;

import javax.annotation.Nullable;

import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import io.github.brooswitminecraft.layeredslopes.slanted.CornerHeights;
import io.github.brooswitminecraft.layeredslopes.slanted.SlantedRampShapes;
import io.github.brooswitminecraft.layeredslopes.slanted.SlantedSlopesConfig;

/**
 * A 1/16-height layered block. Floor-anchored layers grow upward from the
 * bottom of the cell; ceiling-anchored layers grow downward from the top.
 * Placing more of the same block on a matching face adds a layer, up to a
 * full block. This class has no support/gravity reaction of its own --
 * every registered material actually uses the {@link GravityLayeredBlock}
 * subclass for that (MINECRAFT-617), so this base class stays the one a
 * consumer like Dynamic Terrain or Smooth Slopes depends on without
 * pulling in that reactive behavior as part of the type itself.
 *
 * <p>MINECRAFT-625: when {@link SlantedSlopesConfig#isEnabled()}, every block of this type (and
 * its subclasses {@link GravityLayeredBlock}/{@link LayeredGrassBlock}) bridges shared corner
 * heights with touching eligible neighbors of the exact same registered block and anchor,
 * reshaping its collision (and, client-side, its render) into a slope -- see {@code
 * CornerHeights}/{@code SharedCornerMath}/{@code SlantedLayeredGeometry}, reused/ported in place
 * from the MINECRAFT-621 prototype's separate {@code SlantedLayeredBlock}, which added a whole
 * new registered block instead of altering these existing ones. No block ID, material, layer
 * count, or save-file format changes either way -- this only changes {@link #getShape}/{@link
 * #getCollisionShape}'s result (and the client's render model) for an existing state.
 */
public class LayeredBlock extends Block implements LiquidBlockContainer {
    public static final MapCodec<LayeredBlock> CODEC = simpleCodec(LayeredBlock::new);
    public static final IntegerProperty LAYERS = IntegerProperty.create("layers", LayerMath.MIN_LAYERS, LayerMath.MAX_LAYERS);
    public static final EnumProperty<Anchor> ANCHOR = EnumProperty.create("anchor", Anchor.class);

    private static final VoxelShape[][] SHAPES = buildShapes();

    public LayeredBlock(Properties properties) {
        // dynamicShape() is load-bearing, not cosmetic, once slanted reshaping is enabled: without
        // it vanilla's BlockBehaviour.Cache precomputes and permanently caches getCollisionShape()'s
        // result ONCE per BlockState using EmptyBlockGetter/BlockPos.ZERO (see
        // BlockBehaviour.BlockStateBase.Cache) -- i.e. with no real neighbors, so every position
        // would silently get the same always-isolated, never-bridged flat shape forever, regardless
        // of this cell's actual live neighbors (same finding the MINECRAFT-621 prototype's
        // SlantedLayeredBlock hit on PR #5). Applied unconditionally here (not gated on the config)
        // since the config can change at runtime without re-registering blocks; the cost is one
        // fewer per-state cache hit when the feature is off, not a correctness issue.
        super(properties.dynamicShape());
        registerDefaultState(stateDefinition.any().setValue(LAYERS, LayerMath.MIN_LAYERS).setValue(ANCHOR, Anchor.FLOOR));
    }

    /**
     * Initial height after a consumer has identified a convertible floor material.
     * Ordinary full base blocks count as 16; vanilla dirt path is already one layer lower.
     * Consumers must classify material eligibility and handle slabs, snow, and ceiling anchors
     * explicitly rather than treating this helper as a shape or road classifier.
     */
    public static int floorLayerCount(BlockState source) {
        if (source.getBlock() instanceof LayeredBlock) {
            if (source.getValue(ANCHOR) != Anchor.FLOOR) {
                throw new IllegalArgumentException("expected a floor-anchored layered block");
            }
            return source.getValue(LAYERS);
        }
        return source.is(Blocks.DIRT_PATH) ? LayerMath.MAX_LAYERS - 1 : LayerMath.MAX_LAYERS;
    }

    /**
     * Convert this consumer-selected material's base state by an in-cell layer delta.
     * A zero delta preserves the original state, including vanilla dirt path. The caller
     * handles removing the last layer or spilling into the next cell.
     */
    public BlockState withFloorLayerDelta(BlockState source, int delta) {
        if (delta == 0) return source;
        int initial = floorLayerCount(source);
        long target = (long) initial + delta;
        if (target < LayerMath.MIN_LAYERS || target > LayerMath.MAX_LAYERS) {
            throw new IllegalArgumentException("layer delta leaves this cell");
        }
        BlockState base = source.is(this) ? source : defaultBlockState();
        return base.setValue(ANCHOR, Anchor.FLOOR).setValue(LAYERS, (int) target);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    private static VoxelShape[][] buildShapes() {
        VoxelShape[][] shapes = new VoxelShape[Anchor.values().length][LayerMath.MAX_LAYERS + 1];
        for (Anchor anchor : Anchor.values()) {
            for (int layers = LayerMath.MIN_LAYERS; layers <= LayerMath.MAX_LAYERS; layers++) {
                shapes[anchor.ordinal()][layers] = Block.box(0, LayerMath.minY(anchor.isCeiling(), layers), 0,
                        16, LayerMath.maxY(anchor.isCeiling(), layers), 16);
            }
        }
        return shapes;
    }

    private static VoxelShape shapeOf(BlockState state) {
        return SHAPES[state.getValue(ANCHOR).ordinal()][state.getValue(LAYERS)];
    }

    /**
     * MINECRAFT-626 round 4 (John, post-release v0.5.3/v0.5.4 Zippy previews): {@code getShape}
     * is NOT the shape an entity actually, physically collides with -- it's used for light
     * occlusion (via {@link #useShapeForLightOcclusion}, exercised heavily during world
     * generation/chunk smoothing, well before any player joins) and client-only cosmetic uses
     * (the thin block-outline box the player sees when aiming at a block, a debug overlay, and
     * the mob-shadow blob -- checked against real NeoForge/vanilla call sites before assuming
     * this split was safe: {@code LevelRenderer#renderHitOutline}, {@code SolidFaceRenderer}, and
     * {@code EntityRenderDispatcher}'s shadow renderer, none of which need or visually benefit
     * from fan-level accuracy). Paying {@link SlantedRampShapes#build}'s grid-approximation cost
     * here, on every one of those calls, was the ACTUAL hot path John's JVM samples pinned the
     * spawn-prep stall to -- not real collision checks, which are comparatively rare. This now
     * uses {@link SlantedRampShapes#lightOcclusionShape}, an O(1) single bounding box, instead.
     */
    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (!SlantedSlopesConfig.isEnabled()) {
            return shapeOf(state);
        }
        return SlantedRampShapes.lightOcclusionShape(state.getValue(ANCHOR), resolvedCorners(state, level, pos), state.getValue(LAYERS));
    }

    /**
     * Unlike {@link #getShape}, this IS the shape an entity/player actually, physically collides
     * with -- the one MINECRAFT-626 round 3's "render and collision must agree" requirement is
     * actually about -- so this alone pays for {@link SlantedRampShapes#build}'s fan-accurate
     * grid (itself now bounded per-configuration, see that method's own doc, rather than always
     * paying the most expensive grid regardless of how steep this specific cell actually is).
     */
    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (!SlantedSlopesConfig.isEnabled()) {
            return shapeOf(state);
        }
        return SlantedRampShapes.build(state.getValue(ANCHOR), resolvedCorners(state, level, pos), state.getValue(LAYERS));
    }

    /**
     * The resolved corner heights this cell's shape is built from, for {@code pos} and its live
     * neighbors right now. Exposed (not just inlined into {@link #slantedOrFlatShape}) so the
     * client render model and tests can read the exact same values a collision check at this
     * position would -- the single shared-corner profile both render and collision must agree on
     * (MINECRAFT-621 review finding on PR #5, equally true of this in-place generalization).
     */
    public CornerHeights.ResolvedCorners resolvedCorners(BlockState state, BlockGetter level, BlockPos pos) {
        int ownHeight = state.getValue(LAYERS);
        CornerHeights.Corners corners = CornerHeights.sample(level, pos, state);
        return CornerHeights.resolve(corners, ownHeight);
    }

    @Override
    protected boolean useShapeForLightOcclusion(BlockState state) {
        // Deliberately NOT gated on SlantedSlopesConfig: vanilla's BlockBehaviour.BlockStateBase
        // constructor calls this eagerly, once per state, at block REGISTRATION time (confirmed
        // live -- a real runGameTestServer boot crashed here with "Cannot get config value before
        // config is loaded", since RegisterEvent fires well before common configs are loaded, back
        // when SlantedSlopesConfig#isEnabled let that exception propagate instead of returning
        // false -- round 9 fixed isEnabled itself to be safe at any point in the config's
        // lifecycle, so THAT specific crash can no longer happen here either way). The REAL reason
        // to still never call isEnabled() here even now: this method's result is cached ONCE per
        // BlockState forever by vanilla's own BlockBehaviour.Cache, at registration time, before
        // the config has ever loaded -- isEnabled() would unconditionally read as false at that
        // moment regardless of the player's actual later setting, permanently baking in the
        // OFF-config behavior for this cached value no matter what gets toggled afterward. Always
        // true, same as every layered block before MINECRAFT-625 -- a config-off-by-default
        // perf/lighting nuance when slanted mode is enabled (the cached occlusion value then
        // reflects the flat shape, not the live slanted one), never a correctness break.
        return true;
    }

    /**
     * Matches vanilla SnowLayerBlock's pattern: LAND is walkable below a
     * height threshold scaled to this block's 16-layer granularity (vanilla
     * snow's {@code < 5} of 8 layers is {@code < 8} of 16 here); WATER and
     * AIR are never pathfindable through a LayeredBlock. Without this
     * override, the inherited default treats any non-full-block shape as
     * pathfindable, which resolves most of a smoothed slope to
     * PathType.OPEN instead of WALKABLE and freezes ground mobs.
     */
    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType pathComputationType) {
        return switch (pathComputationType) {
            case LAND -> LayerMath.isWalkable(state.getValue(LAYERS));
            case WATER, AIR -> false;
        };
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LAYERS, ANCHOR);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState existing = context.getLevel().getBlockState(context.getClickedPos());
        if (existing.is(this)) {
            return existing.setValue(LAYERS, LayerMath.addLayer(existing.getValue(LAYERS)));
        }
        BlockState onWall = stateOnWall(context, existing);
        if (onWall != null) {
            return onWall;
        }
        Anchor anchor = context.getClickedFace() == Direction.DOWN ? Anchor.CEILING : Anchor.FLOOR;
        return defaultBlockState().setValue(ANCHOR, anchor);
    }

    /**
     * This material on the wall that was clicked, if it has a wall form and that is what the player means:
     * one more layer on a wall that has some, or a first one on a solid wall in air. With ground right
     * below, the layer lies on the ground as it always did, unless the player sneaks.
     */
    @Nullable
    private BlockState stateOnWall(BlockPlaceContext context, BlockState existing) {
        if (existing.getBlock() instanceof LayeredSideBlock side && side.material() == this) {
            return existing.setValue(LAYERS, LayerMath.addLayer(existing.getValue(LAYERS)));
        }
        Direction support = context.getClickedFace().getOpposite();
        if (!support.getAxis().isHorizontal() || !existing.isAir()) {
            return null;
        }
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        if (!level.getBlockState(pos.below()).isAir() && !context.isSecondaryUseActive()) {
            return null;
        }
        BlockPos wall = pos.relative(support);
        return LayeredMaterials.sideOf(this)
                .filter(side -> LayeredSideBlock.canStartOn(level, wall, level.getBlockState(wall), support))
                .map(side -> side.defaultBlockState().setValue(LayeredSideBlock.SUPPORT, support))
                .orElse(null);
    }

    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        if (!context.getItemInHand().is(asItem()) || !LayerMath.canAddLayer(state.getValue(LAYERS))) {
            return false;
        }
        if (!context.replacingClickedOnBlock()) {
            return true;
        }
        Direction growing = state.getValue(ANCHOR).isCeiling() ? Direction.DOWN : Direction.UP;
        return context.getClickedFace() == growing;
    }

    /**
     * The inherited fluid-specific overload considers non-solid states replaceable, even when
     * player placement refuses them. A thin layer is intentionally not a full solid cube,
     * but it is real material, not a washable plant or replaceable empty cell.
     */
    @Override
    protected boolean canBeReplaced(BlockState state, Fluid fluid) {
        return false;
    }

    /**
     * Vanilla's flowing-fluid hold check consults LiquidBlockContainer before its
     * blocksMotion heuristic. Explicitly decline fluid insertion rather than faking
     * full-cube collision/solidity or adding a waterlogged save property. This also
     * protects against bucket and fluid engines using the container placement API.
     */
    @Override
    public boolean canPlaceLiquid(Player player, BlockGetter level, BlockPos pos, BlockState state, Fluid fluid) {
        return false;
    }

    @Override
    public boolean placeLiquid(LevelAccessor level, BlockPos pos, BlockState state, FluidState fluid) {
        return false;
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return List.of(new ItemStack(this, state.getValue(LAYERS)));
    }
}
