package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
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
 *   <li><b>Melt in light.</b> Vanilla's {@code randomTick} removes the block outright, in one
 *       tick, once block light exceeds the threshold -- not a gradual per-layer decay, and with
 *       no drop (see {@link #randomTick}'s own doc, confirmed by Tayne's playtest, comment
 *       58648). See {@link LayerMath#shouldMeltInLight}. Firing at all requires
 *       {@code BlockBehaviour.Properties#randomTicks()} at registration (see {@code
 *       LayeredSlopesMod#registerLayeredSnow}); a non-migrated stack is registered the exact same
 *       way as every other layered material (no {@code randomTicks()}), so it is never even
 *       random-ticked, let alone melted.</li>
 * </ul>
 *
 * <p>The collision/melt overrides fall back to the unmodified {@link GravityLayeredBlock}/{@link
 * LayeredBlock} behavior whenever {@code MIGRATED} is {@code false}, or {@link
 * SlantedSlopesConfig#isEnabled()} (fine-tuning the slanted-ramp collision grid for this one
 * material is "checked separately" per the ticket, not this class's job).
 *
 * <p><b>Support/removal (John, comment 58572): a migrated cell never falls, merges, or
 * re-anchors under a ceiling -- it just breaks, exactly like vanilla.</b> An earlier version of
 * this class relied on the inherited {@link GravityLayeredBlock#tick} (settle/fall) mechanic
 * unconditionally, which has two problems for a migrated cell: (1) its {@code fall} path rebuilds
 * the landed/overflow state from {@code defaultBlockState()}, which silently resets {@code
 * MIGRATED} to {@code false} -- a converted stack that ever loses support would quietly start
 * behaving like hand-crafted snow afterward; (2) more fundamentally, real vanilla {@code
 * SnowLayerBlock} has no falling/merging/re-anchoring concept at all to begin with -- its own
 * {@code updateShape} just replaces an unsupported layer with {@code Blocks.AIR} directly (no
 * drop: the AIR state is returned straight from {@code updateShape}, {@code dropResources} is
 * never called on that path -- confirmed against the real decompiled source; only {@code
 * randomTick}'s melt path there ever drops anything). So preserving {@code MIGRATED} through the
 * existing fall mechanic would have been the wrong fix even without the reset bug: a migrated
 * cell needs its OWN support rule, not a patched-up version of the generic one. {@link #tick}
 * below implements that: for {@code MIGRATED == true} it checks only whether the cell directly
 * below is non-air (same check {@code GravityLayeredBlock#settle} already uses) and removes the
 * block outright, with no drop, the moment that is false; for {@code MIGRATED == false} it
 * defers to {@code super.tick}, so a hand-crafted {@code layered_snow_block} stack keeps today's
 * existing fall/merge/re-anchor behavior completely unchanged -- this distinction is intentionally
 * narrower than the generic mechanic every OTHER layered material (including crafted snow) still
 * gets. {@code GravityLayeredBlock#updateShape} (not overridden here) is what schedules this
 * tick on a support-relevant (UP/DOWN) neighbor change, so this override fires at exactly the
 * same trigger the generic mechanic already used.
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

    /**
     * MINECRAFT-635 (Tayne's playtest, comment 58648; self-review 58652): melt drops nothing,
     * matching vanilla's actual observed behavior -- gated on {@link LayerMath#MELT_DROPS_RESOURCES}
     * (see that constant's own doc for why it's a real, no-boot-tested decision point, not just
     * documentation). Real vanilla {@code SnowLayerBlock#randomTick} also calls {@code
     * dropResources} unconditionally, but vanilla snow's own loot table requires a tool (a
     * shovel) to produce anything -- a tick-driven removal has no tool/player context, so that
     * condition is never met and nothing drops in practice (confirmed by Tayne's side-by-side
     * comparison: matched vanilla 4-layer snow melted with no drop at the same light level). Our
     * own {@link LayeredBlock#getDrops} override has no such tool gate -- it unconditionally
     * returns an item stack for ANY removal -- so calling {@code dropResources} from here, as an
     * earlier round did, melted a migrated stack into 8 items instead of silently vanishing.
     * Deliberate player harvest/break is a completely separate code path (the normal destroy
     * flow, which still calls {@code getDrops()}) and is NOT affected by this -- breaking a
     * migrated stack by hand still drops {@code layered_snow_block} items exactly as before.
     */
    @Override
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!state.getValue(MIGRATED)) {
            return;
        }
        if (LayerMath.shouldMeltInLight(level.getBrightness(LightLayer.BLOCK, pos))) {
            if (LayerMath.MELT_DROPS_RESOURCES) {
                Block.dropResources(state, level, pos);
            }
            level.removeBlock(pos, false);
        }
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(MIGRATED);
    }

    /**
     * See this class's own doc for why a migrated cell gets this instead of the inherited
     * {@code GravityLayeredBlock} fall/re-anchor mechanic: vanilla thin snow just breaks when
     * unsupported, it never falls, merges, or hangs from a ceiling.
     */
    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!state.getValue(MIGRATED)) {
            super.tick(state, level, pos, random);
            return;
        }
        BlockState current = level.getBlockState(pos);
        if (!current.is(this) || !current.getValue(MIGRATED)) {
            return;
        }
        if (!survivesOn(level.getBlockState(pos.below()), level, pos.below())) {
            level.removeBlock(pos, false);
        }
    }

    /**
     * MINECRAFT-635 (self-review, comment 58578): the exact vanilla {@code
     * SnowLayerBlock#canSurvive} predicate, not a plain "is it air" check -- that was too
     * permissive, since vanilla rejects some solid blocks ({@code BlockTags
     * .SNOW_LAYER_CANNOT_SURVIVE_ON}: ice, packed ice, barrier) outright and accepts some
     * non-face-full ones ({@code BlockTags.SNOW_LAYER_CAN_SURVIVE_ON}: honey block, soul sand,
     * mud) regardless of shape. Otherwise it falls back to an upward face-full collision check,
     * OR the below block being another snow-layer stack at ITS OWN max height -- vanilla needs
     * that fallback because an 8-layer {@code SnowLayerBlock}'s own collision shape ({@code
     * SHAPE_BY_LAYER[7]}, 14 of 16) is deliberately not face-full either (see this class's own
     * collision-lag doc above), so without it a full vanilla snow stack could never support
     * another layer placed on top of it. A migrated {@link LayeredSnowBlock} at {@link
     * LayerMath#MAX_LAYERS} has the exact same shape-not-face-full problem ({@link
     * LayerMath#snowCollisionHeight} of 16 is 14, not 16), so this mirrors that fallback
     * unconditionally too -- matching vanilla's own {@code blockstate.is(this) &&
     * blockstate.getValue(LAYERS) == 8}, which doesn't care about any OTHER property of that
     * other cell either (anchor, or in our case {@code MIGRATED}).
     *
     * <p>Package-private, not {@code private}: {@code LayeredSnowBlockSupportTest} drives this
     * directly with real vanilla {@code BlockState}s (no mod {@code Block} construction needed,
     * so no-boot-testable via {@code VanillaRegistryBootstrap}) for the face-full/no-support
     * branches that don't depend on data-pack tag content; see that test's own doc for why the
     * two {@code BlockTags} branches above still need a real GameTest instead.
     */
    static boolean survivesOn(BlockState below, BlockGetter level, BlockPos belowPos) {
        if (below.is(BlockTags.SNOW_LAYER_CANNOT_SURVIVE_ON)) {
            return false;
        }
        if (below.is(BlockTags.SNOW_LAYER_CAN_SURVIVE_ON)) {
            return true;
        }
        if (Block.isFaceFull(below.getCollisionShape(level, belowPos), Direction.UP)) {
            return true;
        }
        return below.getBlock() instanceof LayeredSnowBlock && below.getValue(LAYERS) == LayerMath.MAX_LAYERS;
    }
}
