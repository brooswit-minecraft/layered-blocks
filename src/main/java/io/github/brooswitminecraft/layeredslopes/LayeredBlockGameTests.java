package io.github.brooswitminecraft.layeredslopes;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * MINECRAFT-499 acceptance evidence: real runtime proof (not just compile-time) that the
 * extracted layered block family loads and behaves correctly standalone, under this mod's own
 * {@code dynamicterrain} legacy registry namespace. {@code ci.yml}'s "Run GameTests" step runs
 * {@code ./gradlew runGameTestServer}, which boots a real NeoForge server with only this mod
 * installed -- the run succeeding at all is itself the standalone-load/classloading evidence;
 * {@code scripts/check_gametest_count.py} then fails closed unless every test below is named as
 * having actually run and passed, so a silently-empty or crashed run cannot read as success.
 */
@GameTestHolder(LayeredSlopesMod.MODID)
@PrefixGameTestTemplate(false)
public final class LayeredBlockGameTests {
    private LayeredBlockGameTests() {}

    /**
     * Placement and stacking through the REAL decision-making methods (not a direct state
     * mutation): each click builds a real {@link BlockPlaceContext} from a real right-click
     * simulation and calls this block's own {@code getStateForPlacement}/{@code canBeReplaced} --
     * the exact same methods {@link BlockItem#useOn} dispatches to -- rather than hardcoding
     * {@code LAYERS} via {@code setValue} (self-review 52615's finding on the original version).
     *
     * <p>Root cause of the recursion in earlier attempts (John's CI diagnostic on run
     * 42665888135's full stack trace): {@code DirectionalPlaceContext} overrides
     * {@code replacingClickedOnBlock()} to COMPUTE it by calling {@code canPlace()}, which calls
     * {@code state.canBeReplaced(this)} -- our override -- which calls
     * {@code context.replacingClickedOnBlock()} again. Regular {@code BlockPlaceContext} has no
     * such cycle: that flag is a plain field set once in the constructor.
     *
     * <p>Root cause of the position mismatch in every attempt, confirmed with real logged data
     * (not a guessed offset, per John's 52644) on run 42667344681: clicking an AIR cell directly
     * does NOT resolve the placement target to that same cell -- {@code BlockPlaceContext}
     * resolves it to {@code hitPos.relative(clickedFace)}, a clean single-axis shift, meaning air
     * is not treated as "replace in place" at construction. This is exactly the real interaction a
     * player performs anyway: to place the FIRST layer you click the solid floor BELOW the empty
     * cell, face up, and the game places the new block in the cell above. Every later click (the
     * cell now holds our own LayeredBlock, which {@code canBeReplaced} genuinely allows replacing
     * in place) targets the cell itself directly, face up, with no shift.
     */
    @GameTest(template = "flat_platform")
    public static void placingAndStackingLayersUpdatesTheLayersProperty(GameTestHelper helper) {
        LayeredBlock block = LayeredSlopesMod.LAYERED_STONE.get();
        BlockPos pos = new BlockPos(1, 1, 1);
        BlockPos absolute = helper.absolutePos(pos);
        ItemStack stack = new ItemStack(block.asItem());

        // Explicitly establish air before the fresh-placement scenario (John's 52644): don't
        // assume the template leaves this cell empty, assert it.
        helper.setBlock(pos, Blocks.AIR.defaultBlockState());
        log(helper, "scenario1-air", pos, absolute, helper.getLevel().getBlockState(absolute));

        // Scenario 1: click the solid floor below, face up -- the real interaction a player
        // performs to place the first layer. canBeReplaced/getStateForPlacement are called for
        // every one of the 16 layers below, not just once.
        //
        // Run 42667880916's logged data overturned the "click the neighbor below" theory: clicking
        // `absolute.below()` resolved getClickedPos() to exactly that input, with NO shift at all
        // (replacingClickedOnBlock=true even for that solid floor block) -- this BlockPlaceContext
        // construction path simply never shifts position away from whatever BlockHitResult is
        // given. So the correct, and simpler, click target for every layer is the cell itself.
        for (int expectedLayers = LayerMath.MIN_LAYERS; expectedLayers <= LayerMath.MAX_LAYERS; expectedLayers++) {
            BlockPlaceContext context = placeContextAt(helper, stack, absolute);
            BlockState existing = helper.getLevel().getBlockState(context.getClickedPos());
            LayeredSlopesMod.LOGGER.info(
                    "layer {}: clickedPos={} replacingClickedOnBlock={} existing={}",
                    expectedLayers, context.getClickedPos(), context.replacingClickedOnBlock(), existing);
            helper.assertTrue(context.getClickedPos().equals(absolute),
                    "layer " + expectedLayers + ": expected clicked pos " + absolute + ", got " + context.getClickedPos());
            if (expectedLayers > LayerMath.MIN_LAYERS) {
                helper.assertTrue(block.canBeReplaced(existing, context),
                        "layer " + expectedLayers + ": expected to be able to stack onto " + (expectedLayers - 1) + " existing layers");
            }
            BlockState placed = block.getStateForPlacement(context);
            helper.assertTrue(placed != null && placed.getValue(LayeredBlock.LAYERS) == expectedLayers,
                    "layer " + expectedLayers + ": expected getStateForPlacement to report " + expectedLayers
                            + " layers, got " + (placed == null ? "null" : placed.getValue(LayeredBlock.LAYERS)));
            helper.getLevel().setBlock(absolute, placed, 3);
        }

        // One more click at full height must be rejected: the block stays unchanged.
        BlockPlaceContext rejectedContext = placeContextAt(helper, stack, absolute);
        BlockState existingFull = helper.getLevel().getBlockState(absolute);
        helper.assertTrue(!block.canBeReplaced(existingFull, rejectedContext),
                "a full 16-layer block must reject further stacking");
        helper.assertTrue(existingFull.getValue(LayeredBlock.LAYERS) == LayerMath.MAX_LAYERS,
                "the full block must stay at " + LayerMath.MAX_LAYERS + " layers after the rejected click");

        helper.assertTrue(existingFull.getCollisionShape(helper.getLevel(), absolute).bounds().maxY >= 0.99,
                "a full 16-layer block's collision shape must reach the top of the cell");
        helper.succeed();
    }

    private static void log(GameTestHelper helper, String label, BlockPos relative, BlockPos absolute, BlockState state) {
        LayeredSlopesMod.LOGGER.info("{}: relative={} absolute={} state={}", label, relative, absolute, state);
    }

    private static BlockPlaceContext placeContextAt(GameTestHelper helper, ItemStack stack, BlockPos hitPos) {
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(hitPos), Direction.UP, hitPos, false);
        UseOnContext useOnContext = new UseOnContext(helper.getLevel(), null, InteractionHand.MAIN_HAND, stack, hit);
        return new BlockPlaceContext(useOnContext);
    }

    /** Drops: breaking a layered block drops exactly as many items as it had layers. */
    @GameTest(template = "flat_platform")
    public static void breakingALayeredBlockDropsOneItemPerLayer(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        int layers = 5;
        helper.setBlock(pos, LayeredSlopesMod.LAYERED_STONE.get().defaultBlockState()
                .setValue(LayeredBlock.LAYERS, layers));
        // helper.destroyBlock(pos) passes dropBlock=false (it's meant for test-prep cleanup, not
        // simulating a player mining); call the level directly with dropBlock=true to actually
        // get loot, confirmed live by the first CI run of this test: "got 0" with destroyBlock.
        helper.getLevel().destroyBlock(helper.absolutePos(pos), true);

        helper.succeedWhen(() -> {
            BlockPos absolute = helper.absolutePos(pos);
            int totalDropped = helper.getLevel().getEntitiesOfClass(ItemEntity.class,
                            new AABB(absolute).inflate(1.5))
                    .stream()
                    .filter(e -> e.getItem().is(LayeredSlopesMod.LAYERED_STONE.get().asItem()))
                    .mapToInt(e -> e.getItem().getCount())
                    .sum();
            helper.assertTrue(totalDropped == layers,
                    "expected " + layers + " dropped layered-stone items, got " + totalDropped);
        });
    }

    /**
     * Pathfinding regression (Wroosbit review 52656): a thin layered block (below the walkable
     * threshold) must stay pathfindable for land mobs, exactly like vanilla snow; a thick one must
     * not, matching {@link LayeredBlock}'s own documented contract (mirrors vanilla
     * {@code SnowLayerBlock}'s {@code layers < 5} of 8, scaled to 16). Calls the real
     * {@code isPathfindable} override through a live {@code BlockState} in a running level, not a
     * synthetic mock.
     */
    @GameTest(template = "flat_platform")
    public static void thinLayersStayPathfindableThickOnesDoNot(GameTestHelper helper) {
        LayeredBlock block = LayeredSlopesMod.LAYERED_STONE.get();
        BlockPos pos = new BlockPos(1, 1, 1);

        helper.setBlock(pos, block.defaultBlockState().setValue(LayeredBlock.LAYERS, 7));
        BlockState thin = helper.getBlockState(pos);
        helper.assertTrue(LayerMath.isWalkable(7), "LayerMath should consider 7 layers walkable");
        helper.assertTrue(thin.isPathfindable(PathComputationType.LAND),
                "7 layers (below the walkable threshold) must stay pathfindable for land mobs");

        helper.setBlock(pos, block.defaultBlockState().setValue(LayeredBlock.LAYERS, 9));
        BlockState thick = helper.getBlockState(pos);
        helper.assertTrue(!LayerMath.isWalkable(9), "LayerMath should consider 9 layers not walkable");
        helper.assertTrue(!thick.isPathfindable(PathComputationType.LAND),
                "9 layers (at/above the walkable threshold) must not be pathfindable for land mobs");

        helper.assertTrue(!thick.isPathfindable(PathComputationType.WATER),
                "a layered block must never be water-pathfindable");
        helper.assertTrue(!thick.isPathfindable(PathComputationType.AIR),
                "a layered block must never be air-pathfindable");
        helper.succeed();
    }

    /** Actual bucket and scheduled vanilla flow must never replace a layered cell. */
    @GameTest(template = "flat_platform")
    public static void fluidCannotWashAwayLayeredBlocks(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos pos = new BlockPos(2, 2, 2);
        BlockPos absolute = helper.absolutePos(pos);
        var block = LayeredSlopesMod.LAYERED_STONE.get();
        for (Anchor anchor : Anchor.values()) {
            helper.setBlock(pos.below(), anchor == Anchor.FLOOR ? Blocks.STONE : Blocks.AIR);
            helper.setBlock(pos.above(), anchor == Anchor.CEILING ? Blocks.STONE : Blocks.AIR);
            for (int layers : new int[] {1, 7, 16}) {
                BlockState before = block.defaultBlockState().setValue(LayeredBlock.LAYERS, layers)
                        .setValue(LayeredBlock.ANCHOR, anchor);
                helper.setBlock(pos, before);
                helper.assertTrue(!((BucketItem) Items.WATER_BUCKET).emptyContents(null, level, absolute, null),
                        "water bucket must not replace " + anchor + " layer " + layers);
                helper.assertTrue(!((BucketItem) Items.LAVA_BUCKET).emptyContents(null, level, absolute, null),
                        "lava bucket must not replace " + anchor + " layer " + layers);
                helper.assertTrue(!before.canBeReplaced(Fluids.WATER) && !before.canBeReplaced(Fluids.LAVA),
                        "fluid replacement overload must reject " + anchor + " layer " + layers);
                helper.assertTrue(helper.getBlockState(pos).equals(before),
                        "bucket interactions must preserve the full block state");
            }
        }
        helper.setBlock(pos.below(), Blocks.STONE);
        helper.setBlock(pos.above(), Blocks.AIR);
        BlockState thin = block.defaultBlockState().setValue(LayeredBlock.LAYERS, 1);
        helper.setBlock(pos, thin);
        BlockPos source = pos.west();
        helper.setBlock(source.below(), Blocks.STONE);
        BlockPos control = source.north();
        helper.setBlock(control.below(), Blocks.STONE);
        helper.setBlock(control, Blocks.AIR);
        helper.setBlock(source.south(), Blocks.STONE);
        helper.setBlock(source.west(), Blocks.STONE);
        helper.setBlock(source, Blocks.WATER);
        // Real scheduled flow, not an artificial block replacement.
        level.scheduleTick(helper.absolutePos(source), Fluids.WATER, 1);
        helper.runAfterDelay(15, () -> {
            helper.assertTrue(!level.getFluidState(helper.absolutePos(control)).isEmpty(),
                    "ordinary nearby air must actually receive flowing water (positive control)");
            helper.assertTrue(helper.getBlockState(pos).equals(thin), "advancing water must not wash away a thin floor layer");
            helper.succeed();
        });
    }

    /** Compatibility contract (MINECRAFT-499): the pre-split registry name must still resolve, now to this mod's block. */
    @GameTest(template = "flat_platform")
    public static void legacyDynamicterrainRegistryNameStillResolves(GameTestHelper helper) {
        ResourceLocation legacyId = ResourceLocation.fromNamespaceAndPath(
                LayeredSlopesMod.LEGACY_NAMESPACE, "layered_dirt");
        Block resolved = BuiltInRegistries.BLOCK.get(legacyId);
        helper.assertTrue(resolved == LayeredSlopesMod.LAYERED_DIRT.get(),
                "dynamicterrain:layered_dirt must resolve to this mod's LAYERED_DIRT for existing saves to keep working");
        helper.assertTrue(resolved instanceof LayeredBlock, "the resolved block must actually be a LayeredBlock");
        helper.succeed();
    }

    @GameTest(template = "flat_platform")
    public static void dirtPathConversionPreservesItsFifteenLayerStartingHeight(GameTestHelper helper) {
        BlockState path = Blocks.DIRT_PATH.defaultBlockState();
        var layered = LayeredSlopesMod.LAYERED_DIRT_PATH.get();
        var id = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("dynamicterrain", "layered_dirt_path");
        helper.assertTrue(net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(id) == layered,
                "additive path registry ID must exist without moving other terrain IDs");
        helper.assertTrue(LayeredBlock.floorLayerCount(path) == 15, "a vanilla path is not a full block");
        helper.assertTrue(LayeredBlock.floorLayerCount(Blocks.DIRT.defaultBlockState()) == 16,
                "ordinary full bases must retain their original semantics");
        helper.assertTrue(layered.withFloorLayerDelta(path, 0) == path, "no-op must preserve vanilla dirt path");
        BlockPos relative = new BlockPos(2, 2, 2);
        BlockPos absolute = helper.absolutePos(relative);
        helper.setBlock(relative.below(), Blocks.STONE.defaultBlockState());
        for (int delta : new int[] {-1, 0, 1}) {
            int layers = 15 + delta;
            BlockState result = layered.withFloorLayerDelta(path, delta);
            helper.setBlock(relative, result);
            // MINECRAFT-626 round 3: with Slanted enabled, an EMPTY (air) neighbor at any of the
            // four corners (including a diagonal) now overrides that corner to zero height
            // outright -- this test's own point is the layer-count/collision-height conversion
            // math, not Slanted geometry, so surround with the SAME material at the SAME height
            // on all eight sides to keep every corner purely LAYERED (average of matching
            // heights == that same height, leaving the assertion below valid regardless of
            // whether Slanted is enabled).
            if (delta != 0) {
                for (BlockPos neighborPos : new BlockPos[] {
                    relative.north(), relative.south(), relative.east(), relative.west(),
                    relative.north().east(), relative.north().west(), relative.south().east(), relative.south().west(),
                }) {
                    helper.setBlock(neighborPos, result);
                }
            }
            BlockState placed = helper.getLevel().getBlockState(absolute);
            if (delta != 0) {
                helper.assertTrue(placed.is(layered) && placed.getValue(LayeredBlock.LAYERS) == layers
                        && placed.getValue(LayeredBlock.ANCHOR) == Anchor.FLOOR, "wrong converted path state");
            } else {
                helper.assertTrue(placed.is(Blocks.DIRT_PATH), "no-op path must stay vanilla");
            }
            double collisionTop = placed.getCollisionShape(helper.getLevel(), absolute).max(Direction.Axis.Y);
            helper.assertTrue(Math.abs(collisionTop - layers / 16.0) < 1e-8, "path collision height must match layers");
        }
        helper.succeed();
    }

    /**
     * MINECRAFT-633 sampler: a small, representative subset of the new natural/weathered
     * materials (not all 21 -- {@code check_layered_resources.py} already covers every
     * registered material's resources, and the shared behavior itself is already exercised
     * end-to-end by {@link #placingAndStackingLayersUpdatesTheLayersProperty}/{@link
     * #breakingALayeredBlockDropsOneItemPerLayer} above for {@code LAYERED_STONE}; this is real
     * runtime proof that a few representative NEW registrations -- including the two with a
     * documented intentional vanilla-behavior difference, Obsidian and Magma Block -- actually
     * resolve under this mod's namespace and go through the exact same placement/drop path).
     * Podzol and mossy cobblestone are here because a player asked for them: both must also be in
     * the creative inventory, where they are picked from.
     */
    @GameTest(template = "flat_platform")
    public static void sampleOfNewMaterialsResolvesPlacesAndDrops(GameTestHelper helper) {
        requestedNaturalMaterialsKeepTheirBehavior(helper);
        LayeredBlock[] sample = {
            LayeredSlopesMod.LAYERED_OBSIDIAN.get(),
            LayeredSlopesMod.LAYERED_MAGMA_BLOCK.get(),
            LayeredSlopesMod.LAYERED_MOSS_BLOCK.get(),
            LayeredSlopesMod.LAYERED_CRACKED_NETHER_BRICKS.get(),
            LayeredSlopesMod.LAYERED_PODZOL.get(),
            LayeredSlopesMod.LAYERED_MOSSY_COBBLESTONE.get(),
            LayeredSlopesMod.LAYERED_POLISHED_BLACKSTONE_BRICKS.get(),
            LayeredSlopesMod.LAYERED_CRACKED_POLISHED_BLACKSTONE_BRICKS.get(),
            LayeredSlopesMod.LAYERED_SLIME_BLOCK.get(),
        };
        CreativeModeTab naturalBlocks = BuiltInRegistries.CREATIVE_MODE_TAB.getOrThrow(CreativeModeTabs.NATURAL_BLOCKS);
        naturalBlocks.buildContents(new CreativeModeTab.ItemDisplayParameters(
                helper.getLevel().enabledFeatures(), false, helper.getLevel().registryAccess()));
        for (int i = 0; i < sample.length; i++) {
            LayeredBlock block = sample[i];
            // Rows of four: the drop search below must stay inside this test's own plot.
            BlockPos pos = new BlockPos(1 + i % 4, 1, 1 + i / 4);
            BlockPos absolute = helper.absolutePos(pos);

            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            helper.assertTrue(id.getNamespace().equals(LayeredSlopesMod.LEGACY_NAMESPACE),
                    block + " must be registered under the legacy " + LayeredSlopesMod.LEGACY_NAMESPACE + " namespace, got " + id);
            helper.assertTrue(naturalBlocks.contains(new ItemStack(block.asItem())),
                    id + " must be in the Natural Blocks creative tab");

            helper.setBlock(pos, Blocks.AIR.defaultBlockState());
            BlockPlaceContext context = placeContextAt(helper, new ItemStack(block.asItem()), absolute);
            BlockState placed = block.getStateForPlacement(context);
            helper.assertTrue(placed != null && placed.getValue(LayeredBlock.LAYERS) == LayerMath.MIN_LAYERS,
                    id + ": expected a fresh single-layer placement, got " + placed);
            helper.getLevel().setBlock(absolute, placed.setValue(LayeredBlock.LAYERS, LayerMath.MAX_LAYERS), 3);

            BlockState full = helper.getLevel().getBlockState(absolute);
            helper.assertTrue(full.getCollisionShape(helper.getLevel(), absolute).bounds().maxY >= 0.99,
                    id + ": a full 16-layer block must reach the top of the cell");
            helper.getLevel().destroyBlock(absolute, true);
        }

        helper.succeedWhen(() -> {
            long droppedKinds = helper.getLevel()
                    .getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(new BlockPos(1, 1, 1))).inflate(5.5))
                    .stream()
                    .map(e -> e.getItem().getItem())
                    .distinct()
                    .count();
            helper.assertTrue(droppedKinds == sample.length,
                    "expected " + sample.length + " distinct dropped item kinds from the sample, got " + droppedKinds);
        });
    }
    /** Added to the existing real runtime material test, without another boot/test-count slot. */
    private static void requestedNaturalMaterialsKeepTheirBehavior(GameTestHelper helper) {
        var level=helper.getLevel();
        var sculk=LayeredSlopesMod.LAYERED_SCULK.get();var nylium=LayeredSlopesMod.LAYERED_WARPED_NYLIUM.get();
        var soulSand=LayeredSlopesMod.LAYERED_SOUL_SAND.get();var soulSoil=LayeredSlopesMod.LAYERED_SOUL_SOIL.get();
        var basalt=LayeredSlopesMod.LAYERED_BASALT.get();var crimson=LayeredSlopesMod.LAYERED_CRIMSON_NYLIUM.get();var glow=LayeredSlopesMod.LAYERED_GLOWSTONE.get();var bedrock=LayeredSlopesMod.LAYERED_BEDROCK.get();
        var silk=new ItemStack(Items.DIAMOND_HOE);silk.enchant(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SILK_TOUCH),1);
        var plain=new ItemStack(Items.DIAMOND_HOE);
        BlockPos p=helper.absolutePos(new BlockPos(0,2,0));
        for(var material:List.of(sculk,nylium,crimson,soulSand,soulSoil,basalt,glow,bedrock))for(Anchor anchor:Anchor.values()) {
            BlockState state=material.defaultBlockState().setValue(LayeredBlock.ANCHOR,anchor).setValue(LayeredBlock.LAYERS,8);
            level.setBlock(p,state,2);var shape=state.getCollisionShape(level,p);
            helper.assertTrue(!shape.isEmpty()&&(anchor==Anchor.FLOOR?shape.bounds().minY==0:shape.bounds().maxY==1),"requested material loses anchored shape: "+state);
        }
        BlockState full=sculk.defaultBlockState().setValue(LayeredBlock.LAYERS,16);level.setBlock(p,full,2);
        var noSilk=new net.minecraft.world.level.storage.loot.LootParams.Builder(level).withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL,plain);
        var silkLoot=new net.minecraft.world.level.storage.loot.LootParams.Builder(level).withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL,silk);
        helper.assertTrue(full.getDrops(noSilk).isEmpty(),"normal sculk does not drop sculk blocks");
        helper.assertTrue(full.getDrops(silkLoot).size()==1&&full.getDrops(silkLoot).getFirst().getCount()==16,"silk retains exact sculk mass");
        helper.assertTrue(sculk.getExpDrop(full,level,p,null,null,plain)==1&&sculk.getExpDrop(full,level,p,null,null,silk)==0,"full sculk XP parity");
        var behavior=(net.minecraft.world.level.block.SculkBehaviour)sculk;
        var vanilla=(net.minecraft.world.level.block.SculkBehaviour)Blocks.SCULK;
        var spread=net.minecraft.world.level.block.SculkSpreader.createLevelSpreader();
        var cursor=new net.minecraft.world.level.block.SculkSpreader.ChargeCursor(p,50);
        for(int seed=0;seed<40;seed++)helper.assertTrue(behavior.attemptUseCharge(cursor,level,p,net.minecraft.util.RandomSource.create(seed),spread,true)==vanilla.attemptUseCharge(cursor,level,p,net.minecraft.util.RandomSource.create(seed),spread,true),"full sculk charge must match vanilla");
        helper.assertFalse(behavior.canChangeBlockStateOnSpread(),"sculk charge does not overwrite its own material");
        for(var fungus:List.of(nylium,crimson)) {
            var n=fungus.defaultBlockState().setValue(LayeredBlock.LAYERS,8);level.setBlock(p,n,2);level.setBlock(p.above(),Blocks.STONE.defaultBlockState(),2);
            ((LayeredNyliumBlock)fungus).randomTick(n,level,p,level.random);
            helper.assertTrue(level.getBlockState(p).is(LayeredSlopesMod.LAYERED_NETHERRACK.get())&&level.getBlockState(p).getValue(LayeredBlock.LAYERS)==8,"covered nylium decays without changing thickness");
            helper.assertTrue(n.getDrops(noSilk).getFirst().is(LayeredSlopesMod.LAYERED_NETHERRACK.get().asItem())&&n.getDrops(silkLoot).getFirst().is(fungus.asItem()),"nylium loot distinguishes silk touch");
        }
        for(Anchor anchor:Anchor.values()) {
            BlockState tiny=glow.defaultBlockState().setValue(LayeredBlock.ANCHOR,anchor),fullGlow=tiny.setValue(LayeredBlock.LAYERS,16);
            helper.assertTrue(tiny.getLightEmission(level,p)==1&&fullGlow.getLightEmission(level,p)==15,"glowstone brightness respects amount and anchor");
            var glowLoot=new net.minecraft.world.level.storage.loot.LootParams.Builder(level).withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL,plain).withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_STATE,fullGlow).withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN,Vec3.atCenterOf(p));
            var dust=fullGlow.getDrops(glowLoot);helper.assertTrue(dust.size()==1&&dust.getFirst().is(Items.GLOWSTONE_DUST)&&dust.getFirst().getCount()>=2&&dust.getFirst().getCount()<=4,"full glowstone vanilla dust loot");
            var fortune=new ItemStack(Items.DIAMOND_PICKAXE);fortune.enchant(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.FORTUNE),3);
            var fortuneLoot=new net.minecraft.world.level.storage.loot.LootParams.Builder(level).withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL,fortune).withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_STATE,fullGlow).withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN,Vec3.atCenterOf(p));
            for(int i=0;i<16;i++)helper.assertTrue(fullGlow.getDrops(fortuneLoot).getFirst().getCount()<=4,"vanilla Fortune cap");
            helper.assertTrue(fullGlow.getDrops(silkLoot).getFirst().is(glow.asItem())&&fullGlow.getDrops(silkLoot).getFirst().getCount()==16,"silk retains full glowstone mass");
            BlockState barrier=bedrock.defaultBlockState().setValue(LayeredBlock.ANCHOR,anchor);
            helper.assertTrue(barrier.getDestroySpeed(level,p)==-1&&bedrock.getExplosionResistance()==Blocks.BEDROCK.getExplosionResistance()&&barrier.getDrops(silkLoot).isEmpty(),"bedrock layers unbreakable/no drops");
        }
        helper.assertTrue(!(bedrock instanceof GravityLayeredBlock),"bedrock layers must not fall or reanchor and open barriers");
        helper.assertTrue(Blocks.BEDROCK.defaultBlockState().getDestroySpeed(level,p)==-1&&Blocks.GLOWSTONE.defaultBlockState().getLightEmission(level,p)==15,"vanilla materials unchanged");
        helper.assertTrue(soulSand.getSpeedFactor()==Blocks.SOUL_SAND.getSpeedFactor()&&soulSand.getSpeedFactor()<soulSoil.getSpeedFactor(),"soul sand slows, soul soil does not");
        var soulSpeed=net.minecraft.tags.BlockTags.SOUL_SPEED_BLOCKS;
        helper.assertTrue(soulSand.defaultBlockState().is(soulSpeed)&&soulSoil.defaultBlockState().is(soulSpeed),"Soul Speed recognizes both distinct layered materials");
        level.setBlock(p,Blocks.AIR.defaultBlockState(),2);level.setBlock(p.above(),Blocks.AIR.defaultBlockState(),2);
    }

}
