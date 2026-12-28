package io.github.brooswitminecraft.layeredslopes;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The API other mods move layers with: {@link LayeredMaterials} and {@link LayeredCells}, on a real server. */
@GameTestHolder(LayeredSlopesMod.MODID)
@PrefixGameTestTemplate(false)
public final class LayeredCellsGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private LayeredCellsGameTests() {}

    @GameTest(template = "flat_platform")
    public static void layersMoveOneAtATimeAndAreNeverLostOrDoubled(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(1, 2, 1));
        everyMaterialHasItsOrdinaryBlock(helper);
        speciesSpecificLeafLitter(helper,level,pos);
        for (Anchor anchor : Anchor.values()) {
            support(level, pos, anchor);
            for (Block full : new Block[] {Blocks.GLOWSTONE, Blocks.SLIME_BLOCK}) {
                LayeredBlock layered = LayeredMaterials.formOf(full.defaultBlockState()).orElseThrow().block();
                drains(helper, level, pos, layered, anchor, full.defaultBlockState(), 16);
                fills(helper, level, pos, layered, anchor);
                drains(helper, level, pos, layered, anchor, level.getBlockState(pos), 16);
            }
        }
        support(level, pos, Anchor.FLOOR);
        // Dirt path is one sixteenth lower than a full block, so it only holds fifteen layers.
        drains(helper, level, pos, LayeredSlopesMod.LAYERED_DIRT_PATH.get(), Anchor.FLOOR,
                Blocks.DIRT_PATH.defaultBlockState(), 15);
        keepsSharedProperties(helper, level, pos);
        grassLosesItsSnowCover(helper, level, pos);
        twoTakersShareOneLayer(helper, level, pos);
        refusalsChangeNothing(helper, level, pos);
        clearAround(level, pos);
        helper.succeed();
    }

    private static void everyMaterialHasItsOrdinaryBlock(GameTestHelper helper) {
        for (var holder : LayeredSlopesMod.BLOCKS.getEntries()) {
            if (!(holder.get() instanceof LayeredBlock layered)) {
                continue;
            }
            if (layered instanceof LeafLitterBlock) {
                helper.assertTrue(LayeredMaterials.fullBlockOf(layered).isEmpty(), holder.getId() + " must not convert to living leaves");
                continue;
            }
            Block full = LayeredMaterials.fullBlockOf(layered).orElse(null);
            helper.assertTrue(full != null, holder.getId() + " names no ordinary block");
            LayeredForm form = LayeredMaterials.formOf(full.defaultBlockState()).orElseThrow();
            helper.assertTrue(form.block() == layered && form.layers() == (full == Blocks.DIRT_PATH ? 15 : 16),
                    BuiltInRegistries.BLOCK.getKey(full) + " must lead back to " + holder.getId() + ", got " + form);
        }
    }

    private static void speciesSpecificLeafLitter(GameTestHelper helper, ServerLevel level, BlockPos pos) {
        Block[] leaves={Blocks.OAK_LEAVES,Blocks.SPRUCE_LEAVES,Blocks.BIRCH_LEAVES,Blocks.JUNGLE_LEAVES,
            Blocks.ACACIA_LEAVES,Blocks.DARK_OAK_LEAVES,Blocks.MANGROVE_LEAVES,Blocks.CHERRY_LEAVES,
            Blocks.AZALEA_LEAVES,Blocks.FLOWERING_AZALEA_LEAVES};
        var unique=new java.util.HashSet<LayeredBlock>();
        for(Block leaf:leaves) {
            helper.assertTrue(LayeredMaterials.formOf(leaf.defaultBlockState()).isEmpty(),"living canopy is not a layer form");
            LayeredBlock pile=LeafLitterMaterials.litterOf(leaf.defaultBlockState()).orElseThrow();
            helper.assertTrue(pile instanceof LeafLitterBlock && unique.add(pile),"each leaf species needs its own pile");
            String species=BuiltInRegistries.BLOCK.getKey(leaf).getPath().replace("_leaves","");
            helper.assertTrue(BuiltInRegistries.BLOCK.getKey(pile).getPath().equals("layered_"+species+"_leaf_litter"),
                "mismatched litter species");
            for(Anchor anchor:Anchor.values()) {
                support(level,pos,anchor);
                helper.assertTrue(LayeredCells.addLayer(level,pos,pile,anchor),"initial litter placement refused");
                for(LayeredBlock other:unique) if(other!=pile) {
                    helper.assertFalse(LayeredCells.addLayer(level,pos,other,anchor),"mixed species changed a partial pile");
                    helper.assertFalse(LayeredCells.takeLayer(level,pos,other),"other species drained a pile");
                }
                helper.assertTrue(level.getBlockState(pos).is(pile)&&level.getBlockState(pos).getValue(LayeredBlock.LAYERS)==1,
                    "refused mixed species changed the first layer");
                helper.assertTrue(LayeredCells.takeLayer(level,pos,pile),"first layer not removable");
                fills(helper,level,pos,pile,anchor);
                for(int layers=1;layers<=16;layers++) {
                    var state=pile.defaultBlockState().setValue(LayeredBlock.ANCHOR,anchor).setValue(LayeredBlock.LAYERS,layers);
                    var drops=state.getDrops(new net.minecraft.world.level.storage.loot.LootParams.Builder(level));
                    helper.assertTrue(drops.size()==1&&drops.getFirst().is(pile.asItem())&&drops.getFirst().getCount()==layers,
                        "leaf litter must drop identical species and exact layer count");
                }
                drains(helper,level,pos,pile,anchor,level.getBlockState(pos),16);
            }
        }
        helper.assertTrue(LeafLitterMaterials.litterOf(Blocks.STONE.defaultBlockState()).isEmpty(),"nonleaf mapped to litter");
        clearAround(level,pos);
    }

    /** Something below for a floor stack; something above and nothing below for a ceiling stack. */
    private static void support(ServerLevel level, BlockPos pos, Anchor anchor) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        level.setBlock(pos.below(), anchor.isCeiling() ? air : stone, QUIET);
        level.setBlock(pos.above(), anchor.isCeiling() ? stone : air, QUIET);
        level.setBlock(pos, air, QUIET);
    }

    private static void drains(GameTestHelper helper, ServerLevel level, BlockPos pos, LayeredBlock material,
            Anchor anchor, BlockState start, int layers) {
        level.setBlock(pos, start, QUIET);
        for (int left = layers - 1; left >= 0; left--) {
            helper.assertTrue(LayeredCells.takeLayer(level, pos, material), "no layer taken with " + (left + 1) + " left of " + start);
            BlockState now = level.getBlockState(pos);
            helper.assertTrue(left == 0 ? now.isAir() : now.equals(material.defaultBlockState()
                    .setValue(LayeredBlock.ANCHOR, anchor).setValue(LayeredBlock.LAYERS, left)),
                    "expected " + left + " " + anchor + " layers of " + material + ", got " + now);
        }
        helper.assertFalse(LayeredCells.takeLayer(level, pos, material), "took a layer from nothing");
    }

    private static void fills(GameTestHelper helper, ServerLevel level, BlockPos pos, LayeredBlock material, Anchor anchor) {
        BlockState above = level.getBlockState(pos.above());
        BlockState below = level.getBlockState(pos.below());
        for (int layers = 1; layers <= 16; layers++) {
            helper.assertTrue(LayeredCells.addLayer(level, pos, material, anchor), "layer " + layers + " refused");
            BlockState now = level.getBlockState(pos);
            helper.assertTrue(now.is(material) && now.getValue(LayeredBlock.LAYERS) == layers
                    && now.getValue(LayeredBlock.ANCHOR) == anchor, "expected " + layers + " " + anchor + " layers, got " + now);
        }
        helper.assertFalse(LayeredCells.addLayer(level, pos, material, anchor), "a full stack took a seventeenth layer");
        helper.assertTrue(level.getBlockState(pos.above()).equals(above) && level.getBlockState(pos.below()).equals(below),
                "adding spilled into another cell");
    }

    private static void keepsSharedProperties(GameTestHelper helper, ServerLevel level, BlockPos pos) {
        level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState().setValue(BlockStateProperties.SNOWY, true), QUIET);
        for (int left = 15; left >= 14; left--) {
            helper.assertTrue(LayeredCells.takeLayer(level, pos, LayeredSlopesMod.LAYERED_GRASS.get()), "no layer of snowy grass");
            BlockState now = level.getBlockState(pos);
            helper.assertTrue(now.getValue(LayeredBlock.LAYERS) == left && now.getValue(BlockStateProperties.SNOWY),
                    "snowy grass lost its snow or a layer: " + now);
        }
    }

    /** The snow falls off a block that is no longer full, and the grass reacts: that is still the layer asked for. */
    private static void grassLosesItsSnowCover(GameTestHelper helper, ServerLevel level, BlockPos pos) {
        level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState().setValue(BlockStateProperties.SNOWY, true), QUIET);
        level.setBlock(pos.above(), Blocks.SNOW.defaultBlockState(), QUIET);
        helper.assertTrue(LayeredCells.takeLayer(level, pos, LayeredSlopesMod.LAYERED_GRASS.get()), "no layer of grass under snow");
        BlockState now = level.getBlockState(pos);
        helper.assertTrue(level.getBlockState(pos.above()).isAir() && now.getValue(LayeredBlock.LAYERS) == 15
                && !now.getValue(BlockStateProperties.SNOWY), "grass under fallen snow: " + now + " under " + level.getBlockState(pos.above()));
    }

    private static void twoTakersShareOneLayer(GameTestHelper helper, ServerLevel level, BlockPos pos) {
        LayeredBlock glowstone = LayeredSlopesMod.LAYERED_GLOWSTONE.get();
        level.setBlock(pos, glowstone.defaultBlockState(), QUIET);
        helper.assertTrue(LayeredCells.canTakeLayer(level, pos, glowstone), "first taker sees the layer");
        helper.assertTrue(LayeredCells.canTakeLayer(level, pos, glowstone), "second taker sees the same layer");
        boolean first = LayeredCells.takeLayer(level, pos, glowstone);
        boolean second = LayeredCells.takeLayer(level, pos, glowstone);
        helper.assertTrue(first && !second, "one layer was spent twice");
    }

    private static void refusalsChangeNothing(GameTestHelper helper, ServerLevel level, BlockPos pos) {
        LayeredBlock dirt = LayeredSlopesMod.LAYERED_DIRT.get();
        BlockState[] others = {
            Blocks.STONE.defaultBlockState(), Blocks.SLIME_BLOCK.defaultBlockState(), Blocks.OAK_PLANKS.defaultBlockState(),
            Blocks.SHORT_GRASS.defaultBlockState(), Blocks.SNOW.defaultBlockState(), Blocks.WATER.defaultBlockState(),
            LayeredSlopesMod.LAYERED_SAND.get().defaultBlockState(),
            dirt.defaultBlockState().setValue(LayeredBlock.ANCHOR, Anchor.CEILING),
        };
        for (BlockState other : others) {
            level.setBlock(pos, other, QUIET);
            boolean moved = LayeredCells.addLayer(level, pos, dirt, Anchor.FLOOR)
                    || !other.is(dirt) && LayeredCells.takeLayer(level, pos, dirt);
            helper.assertTrue(!moved && level.getBlockState(pos).equals(other), "changed " + other);
        }
        // Nothing to rest on or hang from, and a ceiling with a floor right below it.
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), QUIET);
        helper.assertFalse(LayeredCells.addLayer(level, pos, dirt, Anchor.CEILING), "a ceiling layer over a floor would drop to it");
        level.setBlock(pos.below(), Blocks.AIR.defaultBlockState(), QUIET);
        for (Anchor anchor : Anchor.values()) {
            helper.assertFalse(LayeredCells.addLayer(level, pos, dirt, anchor), "a layer started in mid air");
        }
        BlockPos unloaded = pos.offset(1_000_000, 0, 0);
        helper.assertFalse(LayeredCells.addLayer(level, unloaded, dirt, Anchor.FLOOR)
                || LayeredCells.takeLayer(level, unloaded, dirt) || level.isLoaded(unloaded), "touched an unloaded chunk");
    }

    @GameTest(template = "flat_platform")
    public static void movingALayerNeverLosesIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(1, 2, 1));
        LayeredBlock dirt = LayeredSlopesMod.LAYERED_DIRT.get();
        movesBetweenCells(helper, pos, dirt);
        lastLayerCantHoldUpItsOwnTarget(helper, pos, dirt);
        movesAtTheEdgesOfTheWorld(helper, pos, dirt);
        unbreakableMaterialsAreRecognizable(helper, pos);
        clearAround(level, pos);
        helper.succeed();
    }

    /**
     * Moves a full ordinary block layer by layer to the cell beside it and back, on the floor and on the
     * ceiling, counting both cells after every step. Public so that a second mod's test can run it on
     * its own material.
     */
    public static void movesBetweenCells(GameTestHelper helper, BlockPos pos, LayeredBlock material) {
        ServerLevel level = helper.getLevel();
        BlockPos beside = pos.east();
        BlockState full = LayeredMaterials.fullBlockOf(material).orElseThrow().defaultBlockState();
        for (Anchor anchor : Anchor.values()) {
            support(level, pos, anchor);
            support(level, beside, anchor);
            level.setBlock(pos, full, QUIET);
            for (int moved = 1; moved <= 16; moved++) {
                helper.assertTrue(LayeredCells.canMoveLayer(level, pos, beside, material, anchor)
                        && LayeredCells.moveLayer(level, pos, beside, material, anchor), "layer " + moved + " didn't move");
                expectLayers(helper, level, pos, material, anchor, 16 - moved);
                expectLayers(helper, level, beside, material, anchor, moved);
            }
            refusesToMove(helper, pos, beside, material, anchor, "a layer out of an empty cell");
            level.setBlock(pos, material.defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor), QUIET);
            refusesToMove(helper, pos, beside, material, anchor, "a layer onto a full stack");
            refusesToMove(helper, pos, pos, material, anchor, "a layer onto itself");
            level.setBlock(beside, Blocks.WATER.defaultBlockState(), QUIET);
            refusesToMove(helper, pos, beside, material, anchor, "a layer into water");
            level.setBlock(beside, Blocks.AIR.defaultBlockState(), QUIET);
            refusesToMove(helper, pos, pos.offset(1_000_000, 0, 0), material, anchor, "a layer into an unloaded chunk");
        }
        clearAround(level, beside);
        clearAround(level, pos);
    }

    /**
     * A floor layer with the target right above it, and a ceiling layer with the target right below. The
     * target only has support while that layer is there, so the last one stays where it is; with a layer
     * to spare the move works and both cells keep still afterwards.
     */
    public static void lastLayerCantHoldUpItsOwnTarget(GameTestHelper helper, BlockPos pos, LayeredBlock material) {
        ServerLevel level = helper.getLevel();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        for (Anchor anchor : Anchor.values()) {
            BlockPos target = anchor.isCeiling() ? pos.below() : pos.above();
            BlockPos beyond = anchor.isCeiling() ? target.below() : target.above();
            BlockState beyondBefore = level.getBlockState(beyond);
            support(level, pos, anchor);
            level.setBlock(beyond, air, QUIET);
            BlockState one = material.defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor);
            level.setBlock(pos, one, QUIET);
            helper.assertTrue(LayeredCells.canAddLayer(level, target, material, anchor),
                    "control: with the last layer still there, its target looks fine on the " + anchor);
            refusesToMove(helper, pos, target, material, anchor, "the last layer to a place only it holds up");

            level.setBlock(pos, one.setValue(LayeredBlock.LAYERS, 2), QUIET);
            helper.assertTrue(LayeredCells.moveLayer(level, pos, target, material, anchor), "one of two layers should move");
            expectLayers(helper, level, pos, material, anchor, 1);
            expectLayers(helper, level, target, material, anchor, 1);
            // The scheduled tick after a neighbor change, at once: the moved layer must not fall.
            level.getBlockState(target).tick(level, target, level.random);
            expectLayers(helper, level, target, material, anchor, 1);

            // A stack that is there already needs the last layer just as much, also with something on its
            // other side, where it would turn over.
            for (BlockState far : new BlockState[] {air, stone}) {
                for (int there : new int[] {1, 3, 15}) {
                    level.setBlock(beyond, far, QUIET);
                    level.setBlock(target, one.setValue(LayeredBlock.LAYERS, there), QUIET);
                    level.setBlock(pos, one, QUIET);
                    helper.assertTrue(LayeredCells.canAddLayer(level, target, material, anchor),
                            "control: a stack of " + there + " has room for a layer from elsewhere");
                    refusesToMove(helper, pos, target, material, anchor, "the last layer onto the stack that it holds up");
                    level.setBlock(pos, one.setValue(LayeredBlock.LAYERS, 2), QUIET);
                    helper.assertTrue(LayeredCells.moveLayer(level, pos, target, material, anchor), "one of two layers should join the stack");
                    if (far.isAir() || !anchor.isCeiling()) {
                        // Not with a block right under a ceiling stack: that turns over by itself, move or no move.
                        level.getBlockState(target).tick(level, target, level.random);
                    }
                    expectLayers(helper, level, pos, material, anchor, 1);
                    expectLayers(helper, level, target, material, anchor, there + 1);
                }
            }

            // The same place held up from the side that stays is fine for the last layer.
            level.setBlock(target, air, QUIET);
            level.setBlock(pos, one, QUIET);
            level.setBlock(beyond, stone, QUIET);
            Anchor other = anchor.isCeiling() ? Anchor.FLOOR : Anchor.CEILING;
            boolean otherWasPossible = LayeredCells.canAddLayer(level, target, material, other);
            helper.assertTrue(LayeredCells.moveLayer(level, pos, target, material, other),
                    "the last layer should move to the far side, which holds it without the source");
            helper.assertTrue(anchor.isCeiling() || !otherWasPossible,
                    "control: over a floor layer a ceiling layer has no place until that layer is gone");
            expectLayers(helper, level, pos, material, anchor, 0);
            expectLayers(helper, level, target, material, other, 1);
            level.setBlock(target, air, QUIET);
            level.setBlock(beyond, beyondBefore, QUIET);
        }
        clearAround(level, pos);
    }

    /** The highest and lowest cells of the world take layers; the ones beyond them never do. */
    private static void movesAtTheEdgesOfTheWorld(GameTestHelper helper, BlockPos pos, LayeredBlock material) {
        ServerLevel level = helper.getLevel();
        for (Anchor anchor : Anchor.values()) {
            BlockPos last = pos.atY(anchor.isCeiling() ? level.getMinBuildHeight() : level.getMaxBuildHeight() - 1);
            BlockPos inside = anchor.isCeiling() ? last.above() : last.below();
            BlockPos outside = anchor.isCeiling() ? last.below() : last.above();
            BlockState lastBefore = level.getBlockState(last);
            BlockState insideBefore = level.getBlockState(inside);
            BlockState stack = material.defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor).setValue(LayeredBlock.LAYERS, 3);
            level.setBlock(last, Blocks.AIR.defaultBlockState(), QUIET);
            level.setBlock(inside, stack, QUIET);
            helper.assertTrue(LayeredCells.moveLayer(level, inside, last, material, anchor), "the last cell of the world refused a layer");
            expectLayers(helper, level, inside, material, anchor, 2);
            expectLayers(helper, level, last, material, anchor, 1);
            refusesToMove(helper, last, outside, material, anchor, "a layer out of the world");
            refusesToMove(helper, outside, last, material, anchor, "a layer in from outside the world");
            level.setBlock(last, lastBefore, QUIET);
            level.setBlock(inside, insideBefore, QUIET);
        }
    }

    /**
     * The calls protect nothing, so a caller has to: what the docs tell it to look at must pick out
     * bedrock, as a block and as layers, and nothing else. And a call for one material never touches another.
     */
    private static void unbreakableMaterialsAreRecognizable(GameTestHelper helper, BlockPos pos) {
        ServerLevel level = helper.getLevel();
        LayeredBlock bedrock = LayeredSlopesMod.LAYERED_BEDROCK.get();
        for (Block block : BuiltInRegistries.BLOCK) {
            BlockState state = block.defaultBlockState();
            LayeredForm form = LayeredMaterials.formOf(state).orElse(null);
            if (form != null) {
                helper.assertTrue(state.getDestroySpeed(level, pos) < 0 == (form.block() == bedrock),
                        BuiltInRegistries.BLOCK.getKey(block) + " has hardness " + state.getDestroySpeed(level, pos));
            }
        }
        support(level, pos, Anchor.FLOOR);
        support(level, pos.east(), Anchor.FLOOR);
        for (BlockState state : new BlockState[] {Blocks.BEDROCK.defaultBlockState(), bedrock.defaultBlockState()}) {
            level.setBlock(pos, state, QUIET);
            refusesToMove(helper, pos, pos.east(), LayeredSlopesMod.LAYERED_STONE.get(), Anchor.FLOOR, "bedrock as stone");
        }
        clearAround(level, pos.east());
    }

    /** Asserts that the move is refused, says so beforehand, and leaves both cells exactly as they were. */
    public static void refusesToMove(GameTestHelper helper, BlockPos from, BlockPos to, LayeredBlock material,
            Anchor anchor, String what) {
        ServerLevel level = helper.getLevel();
        BlockState source = level.getBlockState(from);
        BlockState target = level.isLoaded(to) ? level.getBlockState(to) : null;
        helper.assertFalse(LayeredCells.canMoveLayer(level, from, to, material, anchor), "promised to move " + what);
        helper.assertFalse(LayeredCells.moveLayer(level, from, to, material, anchor), "moved " + what + " on the " + anchor);
        helper.assertTrue(level.getBlockState(from) == source
                && (target == null ? !level.isLoaded(to) : level.getBlockState(to) == target),
                "refusing to move " + what + " still changed a cell");
    }

    private static void expectLayers(GameTestHelper helper, ServerLevel level, BlockPos pos, LayeredBlock material,
            Anchor anchor, int layers) {
        BlockState now = level.getBlockState(pos);
        BlockState expected = layers == 0 ? Blocks.AIR.defaultBlockState() : material.defaultBlockState()
                .setValue(LayeredBlock.ANCHOR, anchor).setValue(LayeredBlock.LAYERS, layers);
        helper.assertTrue(now == expected, "expected " + expected + ", got " + now);
    }

    private static void clearAround(ServerLevel level, BlockPos pos) {
        for (BlockPos used : new BlockPos[] {pos.above(), pos, pos.below()}) {
            level.setBlock(used, Blocks.AIR.defaultBlockState(), QUIET);
        }
    }
}
