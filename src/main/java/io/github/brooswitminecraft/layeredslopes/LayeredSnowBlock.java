package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import io.github.brooswitminecraft.layeredslopes.slanted.SlantedSlopesConfig;

/**
 * MINECRAFT-635 (John, comment 58562): the {@code layered_snow_block} material, specialized so a
 * cell {@link VanillaSnowConversion} actually migrated from real vanilla thin snow ({@code
 * Blocks.SNOW}) gets vanilla {@code SnowLayerBlock}'s physical quirks, WITHOUT changing the
 * behavior of a hand-placed/crafted {@code layered_snow_block} stack of the same thickness.
 * John's explicit requirement (reversing an earlier "apply to the whole material" draft of this
 * class): "distinguish migrated thin snow from previously crafted layered snow with the same
 * visible thickness so existing custom layers keep their behavior." {@link #MIGRATED} is that
 * distinction -- a {@code BlockState} property, default {@code false}, flipped to {@code true}
 * ONLY by {@link VanillaSnowConversion#convertChunk}. Every path inherited from {@link
 * LayeredBlock}/{@link GravityLayeredBlock} (placement, stacking via {@code
 * getStateForPlacement}, falling/support via {@code GravityLayeredBlock#settle}) carries whatever
 * {@code MIGRATED} value the state already had forward unchanged -- {@code setValue(LAYERS, ...)}
 * and {@code setValue(ANCHOR, ...)} never touch an unrelated property -- and {@link
 * LayeredBlock#defaultBlockState()} itself defaults {@code MIGRATED} to {@code false}, so ordinary
 * placement of a fresh stack (or a fallen/merged one -- {@code GravityLayeredBlock#fall} builds
 * its result from {@code defaultBlockState()}) is never accidentally migrated.
 *
 * <p>The two quirks this gates on {@code MIGRATED}, both pulled from the real decompiled vanilla
 * {@code SnowLayerBlock} (NeoForge sources jar, {@code net/minecraft/world/level/block/
 * SnowLayerBlock.java}):
 * <ul>
 *   <li><b>Collision lag.</b> Vanilla's collision shape is always one vanilla layer (2 of our
 *       sixteenths, since this mod's {@code LAYERS} is vanilla's 1-8 scaled 2x) shorter than its
 *       visual shape ({@code getCollisionShape} returns {@code SHAPE_BY_LAYER[layers - 1]} against
 *       {@code getShape}'s {@code SHAPE_BY_LAYER[layers]}) -- not merely a special case at one
     *   layer. See {@link LayerMath#snowCollisionHeight}, confirmed against John's own numbers
     *   (vanilla layers 1/4/8 -> visual 2/8/16, collision 0/6/14). A migrated single layer is
     *   therefore fully non-colliding ({@code Shapes.empty()}), exactly like vanilla's.</li>
 *   <li><b>Melt in light.</b> Vanilla's {@code randomTick} drops the whole stack's loot and
 *       removes the block outright, in one tick, once block light exceeds the threshold -- not a
 *       gradual per-layer decay. See {@link LayerMath#shouldMeltInLight}. Firing at all requires
 *       {@code BlockBehaviour.Properties#randomTicks()} at registration (see {@code
 *       LayeredSlopesMod#registerLayeredSnow}); a non-migrated stack is registered the exact same
 *       way as every other layered material (no {@code randomTicks()}), so it is never even
 *       random-ticked, let alone melted.</li>
 * </ul>
 *
 * <p>Both overrides fall back to the unmodified {@link GravityLayeredBlock}/{@link LayeredBlock}
 * behavior whenever {@code MIGRATED} is {@code false}, the anchor is {@link Anchor#CEILING}
 * (migrated vanilla thin snow is never ceiling-anchored -- {@code SnowLayerBlock} has no such
 * concept, and {@code GravityLayeredBlock}'s own re-anchoring path is explicitly out of scope
 * here), or {@link SlantedSlopesConfig#isEnabled()} (fine-tuning the slanted-ramp collision grid
 * for this one material is "checked separately" per the ticket, not this class's job).
 */
public class LayeredSnowBlock extends GravityLayeredBlock {
    public static final MapCodec<LayeredSnowBlock> CODEC = simpleCodec(LayeredSnowBlock::new);
    public static final BooleanProperty MIGRATED = BooleanProperty.create("migrated");

    private static final VoxelShape[] MIGRATED_FLOOR_COLLISION = buildMigratedFloorCollisionShapes();

    public LayeredSnowBlock(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(MIGRATED, false));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    private static VoxelShape[] buildMigratedFloorCollisionShapes() {
        VoxelShape[] shapes = new VoxelShape[LayerMath.MAX_LAYERS + 1];
        for (int layers = LayerMath.MIN_LAYERS; layers <= LayerMath.MAX_LAYERS; layers++) {
            int height = LayerMath.snowCollisionHeight(layers);
            shapes[layers] = height == 0 ? Shapes.empty() : Block.box(0, 0, 0, 16, height, 16);
        }
        return shapes;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (!state.getValue(MIGRATED) || state.getValue(ANCHOR) != Anchor.FLOOR || SlantedSlopesConfig.isEnabled()) {
            return super.getCollisionShape(state, level, pos, context);
        }
        return MIGRATED_FLOOR_COLLISION[state.getValue(LAYERS)];
    }

    @Override
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!state.getValue(MIGRATED)) {
            return;
        }
        if (LayerMath.shouldMeltInLight(level.getBrightness(LightLayer.BLOCK, pos))) {
            Block.dropResources(state, level, pos);
            level.removeBlock(pos, false);
        }
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(MIGRATED);
    }
}
