package io.github.brooswitminecraft.layeredsecondmod;

import io.github.brooswitminecraft.layeredslopes.Anchor;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredCells;
import io.github.brooswitminecraft.layeredslopes.LayeredCellsGameTests;
import io.github.brooswitminecraft.layeredslopes.LayeredForm;
import io.github.brooswitminecraft.layeredslopes.LayeredMaterials;
import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The layer API on a material that Layered Blocks knows nothing about, with both mods loaded. */
@GameTestHolder(SecondMod.MODID)
@PrefixGameTestTemplate(false)
public final class SecondModGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private SecondModGameTests() {}

    @GameTest(template = "flat_platform", templateNamespace = LayeredSlopesMod.MODID)
    public static void anotherModsLayersWorkThroughTheApi(GameTestHelper helper) {
        BlockPos pos = helper.absolutePos(new BlockPos(1, 2, 1));
        LayeredAshBlock ash = SecondMod.LAYERED_ASH.get();

        // This mod's one entry joined Layered Blocks' own instead of replacing them.
        LayeredForm form = LayeredMaterials.formOf(SecondMod.ASH_BLOCK.get().defaultBlockState()).orElse(null);
        helper.assertTrue(form != null && form.block() == ash && form.layers() == 16, "ash block leads to " + form);
        helper.assertTrue(LayeredMaterials.fullBlockOf(ash).orElse(null) == SecondMod.ASH_BLOCK.get(), "layered ash has no ordinary block");
        LayeredForm path = LayeredMaterials.formOf(Blocks.DIRT_PATH.defaultBlockState()).orElse(null);
        helper.assertTrue(path != null && path.block() == LayeredSlopesMod.LAYERED_DIRT_PATH.get() && path.layers() == 15,
                "dirt path leads to " + path);

        LayeredCellsGameTests.movesBetweenCells(helper, pos, ash);
        LayeredCellsGameTests.lastLayerCantHoldUpItsOwnTarget(helper, pos, ash);
        refusedChangesLoseNothing(helper, pos, ash);
        helper.succeed();
    }

    /** Whichever of the two cells refuses to change, the move fails and both keep what they had. */
    private static void refusedChangesLoseNothing(GameTestHelper helper, BlockPos pos, LayeredAshBlock ash) {
        ServerLevel level = helper.getLevel();
        BlockPos beside = pos.east();
        for (BlockPos below : new BlockPos[] {pos.below(), beside.below()}) {
            level.setBlock(below, Blocks.STONE.defaultBlockState(), QUIET);
        }
        BlockState one = ash.defaultBlockState();
        BlockState three = one.setValue(LayeredBlock.LAYERS, 3);
        for (BlockState source : new BlockState[] {one, three}) {
            for (BlockState target : new BlockState[] {Blocks.AIR.defaultBlockState(), three}) {
                level.setBlock(pos, source, QUIET);
                level.setBlock(beside, target, QUIET);
                for (BlockPos refusing : target.isAir() ? new BlockPos[] {pos} : new BlockPos[] {pos, beside}) {
                    LayeredAshBlock.refusesAt = refusing;
                    boolean moved = LayeredCells.moveLayer(level, pos, beside, ash, Anchor.FLOOR);
                    boolean taken = refusing == pos && LayeredCells.takeLayer(level, pos, ash);
                    boolean added = refusing == beside && LayeredCells.addLayer(level, beside, ash, Anchor.FLOOR);
                    LayeredAshBlock.refusesAt = null;
                    helper.assertTrue(!moved && !taken && !added
                            && level.getBlockState(pos) == source && level.getBlockState(beside) == target,
                            "a refused change still counted: " + level.getBlockState(pos) + ", " + level.getBlockState(beside));
                }
            }
        }
        helper.assertTrue(LayeredCells.moveLayer(level, pos, beside, ash, Anchor.FLOOR), "control: without a refusal it moves");
        for (BlockPos used : new BlockPos[] {pos, beside, pos.below(), beside.below()}) {
            level.setBlock(used, Blocks.AIR.defaultBlockState(), QUIET);
        }
    }

    /** A block that turns a change into another one, or a neighbor that does: the call answers no and undoes its part. */
    @GameTest(template = "flat_platform", templateNamespace = LayeredSlopesMod.MODID)
    public static void rewrittenChangesAreUndone(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(1, 2, 1));
        BlockPos beside = pos.east();
        LayeredAshBlock ash = SecondMod.LAYERED_ASH.get();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        for (Anchor anchor : Anchor.values()) {
            Anchor other = anchor.isCeiling() ? Anchor.FLOOR : Anchor.CEILING;
            for (BlockPos cell : new BlockPos[] {pos, beside}) {
                level.setBlock(cell.below(), anchor.isCeiling() ? air : stone, QUIET);
                level.setBlock(cell.above(), anchor.isCeiling() ? stone : air, QUIET);
            }
            // Thicker, thinner, on the other side, gone, or another block altogether.
            for (BlockState instead : new BlockState[] {layers(anchor, 6), layers(anchor, 1), layers(other, 3), layers(other, 2), air, stone}) {
                rewritesOneCell(helper, pos, ash, anchor, instead);
                rewritesTheTarget(helper, pos, beside, ash, anchor, instead);
                rewritesTheSource(helper, pos, beside, ash, anchor, instead);
                rewritesTheTargetAfterTheSource(helper, pos, beside, ash, anchor, instead);
                editsTheSourceDirectly(helper, pos, beside, ash, anchor, instead);
            }
            // Another mod's take or add from inside a move never works on a cell that may yet be put back.
            competingCalls(helper, pos, beside, ash, anchor);
        }

        editsTheSourceEveryTime(helper, pos, beside, ash);

        // A block that rewrites what is put back as well keeps its own result, and the answer is still no.
        level.setBlock(pos, layers(Anchor.CEILING, 2), QUIET);
        LayeredAshBlock.placed = (world, at, state) -> world.setBlock(at, layers(Anchor.CEILING, 9), QUIET);
        boolean added = LayeredCells.addLayer(level, pos, ash, Anchor.CEILING);
        LayeredAshBlock.placed = null;
        helper.assertTrue(!added && level.getBlockState(pos) == layers(Anchor.CEILING, 9), "a stubborn block: " + level.getBlockState(pos));

        for (BlockPos cell : new BlockPos[] {pos, beside}) {
            for (BlockPos used : new BlockPos[] {cell, cell.above(), cell.below()}) {
                level.setBlock(used, air, QUIET);
            }
        }
        helper.succeed();
    }

    private static BlockState layers(Anchor anchor, int layers) {
        return SecondMod.LAYERED_ASH.get().defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor).setValue(LayeredBlock.LAYERS, layers);
    }

    /** Ash that becomes {@code instead} as soon as it is placed as {@code asked} at {@code where}. */
    private static LayeredAshBlock.Reaction turns(BlockPos where, BlockState asked, BlockState instead) {
        return (level, pos, state) -> {
            if (pos.equals(where) && state == asked) {
                level.setBlock(pos, instead, Block.UPDATE_ALL);
            }
        };
    }

    private static void rewritesOneCell(GameTestHelper helper, BlockPos pos, LayeredAshBlock ash, Anchor anchor, BlockState instead) {
        ServerLevel level = helper.getLevel();
        for (int asked : new int[] {2, 4}) {
            level.setBlock(pos, layers(anchor, 3), QUIET);
            LayeredAshBlock.placed = turns(pos, layers(anchor, asked), instead);
            boolean done = asked == 2 ? LayeredCells.takeLayer(level, pos, ash) : LayeredCells.addLayer(level, pos, ash, anchor);
            LayeredAshBlock.placed = null;
            expect(helper, "three layers asked for " + asked + ", given " + instead, done, pos, layers(anchor, 3), pos, layers(anchor, 3));
        }
    }

    private static void rewritesTheTarget(GameTestHelper helper, BlockPos pos, BlockPos beside, LayeredAshBlock ash, Anchor anchor,
            BlockState instead) {
        ServerLevel level = helper.getLevel();
        level.setBlock(pos, layers(anchor, 1), QUIET);
        level.setBlock(beside, layers(anchor, 3), QUIET);
        LayeredAshBlock.placed = turns(beside, layers(anchor, 4), instead);
        boolean moved = LayeredCells.moveLayer(level, pos, beside, ash, anchor);
        LayeredAshBlock.placed = null;
        expect(helper, "the target became " + instead, moved, pos, layers(anchor, 1), beside, layers(anchor, 3));
    }

    private static void rewritesTheSource(GameTestHelper helper, BlockPos pos, BlockPos beside, LayeredAshBlock ash, Anchor anchor,
            BlockState instead) {
        ServerLevel level = helper.getLevel();
        for (BlockState target : new BlockState[] {Blocks.AIR.defaultBlockState(), layers(anchor, 3)}) {
            level.setBlock(pos, layers(anchor, 5), QUIET);
            level.setBlock(beside, target, QUIET);
            LayeredAshBlock.placed = turns(pos, layers(anchor, 4), instead);
            boolean moved = LayeredCells.moveLayer(level, pos, beside, ash, anchor);
            LayeredAshBlock.placed = null;
            expect(helper, "the source became " + instead, moved, pos, layers(anchor, 5), beside, target);
        }
    }

    /** The target is right at first, and changes itself when it hears that the source got thinner. */
    private static void rewritesTheTargetAfterTheSource(GameTestHelper helper, BlockPos pos, BlockPos beside, LayeredAshBlock ash,
            Anchor anchor, BlockState instead) {
        ServerLevel level = helper.getLevel();
        for (int left : new int[] {0, 4}) {
            BlockState thinner = left == 0 ? Blocks.AIR.defaultBlockState() : layers(anchor, left);
            level.setBlock(pos, layers(anchor, left + 1), QUIET);
            level.setBlock(beside, layers(anchor, 3), QUIET);
            boolean[] heard = {false};
            LayeredAshBlock.besideChanged = (world, at, state) -> {
                if (at.equals(beside) && !heard[0] && state == layers(anchor, 4) && world.getBlockState(pos) == thinner) {
                    heard[0] = true;
                    world.setBlock(at, instead, Block.UPDATE_ALL);
                }
            };
            boolean moved = LayeredCells.moveLayer(level, pos, beside, ash, anchor);
            LayeredAshBlock.besideChanged = null;
            helper.assertTrue(heard[0], "control: the target hears that the source changed");
            expect(helper, "the target became " + instead + " after the source changed", moved,
                    pos, layers(anchor, left + 1), beside, layers(anchor, 3));
        }
    }

    /**
     * The target edits the source itself, not through the API, before the move gets to it: while it takes
     * its layer, while it turns that layer into something else, and while it refuses it. Either way the
     * move answers no and that edit is undone too.
     */
    private static void editsTheSourceDirectly(GameTestHelper helper, BlockPos pos, BlockPos beside, LayeredAshBlock ash,
            Anchor anchor, BlockState instead) {
        ServerLevel level = helper.getLevel();
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int there : new int[] {0, 3}) {
            BlockState target = there == 0 ? air : layers(anchor, there);
            for (int had : new int[] {1, 5}) {
                BlockState source = layers(anchor, had);
                if (instead == source) {
                    continue;
                }
                for (BlockState targetBecomes : new BlockState[] {null, target, layers(anchor, 9)}) {
                    level.setBlock(pos, source, QUIET);
                    level.setBlock(beside, target, QUIET);
                    boolean[] edited = {false};
                    LayeredAshBlock.placed = (world, at, state) -> {
                        if (at.equals(beside) && state == layers(anchor, there + 1)) {
                            world.setBlock(pos, instead, Block.UPDATE_ALL);
                            edited[0] = world.getBlockState(pos) == instead;
                            if (targetBecomes != null) {
                                world.setBlock(at, targetBecomes, Block.UPDATE_ALL);
                            }
                        }
                    };
                    boolean moved = LayeredCells.moveLayer(level, pos, beside, ash, anchor);
                    LayeredAshBlock.placed = null;
                    helper.assertTrue(edited[0], "control: the target edits the source to " + instead);
                    expect(helper, "the target edited the source to " + instead + " and became " + targetBecomes, moved,
                            pos, source, beside, target);
                }
            }
        }
    }

    /** The target edits the source again when it is put back itself; the source is looked at once more after that. */
    private static void editsTheSourceEveryTime(GameTestHelper helper, BlockPos pos, BlockPos beside, LayeredAshBlock ash) {
        ServerLevel level = helper.getLevel();
        level.setBlock(pos, layers(Anchor.CEILING, 5), QUIET);
        level.setBlock(beside, layers(Anchor.CEILING, 3), QUIET);
        int[] edits = {0};
        LayeredAshBlock.placed = (world, at, state) -> {
            if (at.equals(beside)) {
                edits[0]++;
                world.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
        };
        boolean moved = LayeredCells.moveLayer(level, pos, beside, ash, Anchor.CEILING);
        LayeredAshBlock.placed = null;
        helper.assertTrue(edits[0] == 2, "control: once when the layer arrives and once when it is put back, not " + edits[0]);
        expect(helper, "the target kept emptying the source", moved, pos, layers(Anchor.CEILING, 5), beside, layers(Anchor.CEILING, 3));
    }

    private static void competingCalls(GameTestHelper helper, BlockPos pos, BlockPos beside, LayeredAshBlock ash, Anchor anchor) {
        ServerLevel level = helper.getLevel();
        for (boolean refused : new boolean[] {false, true}) {
            level.setBlock(pos, layers(anchor, 5), QUIET);
            level.setBlock(beside, layers(anchor, 3), QUIET);
            int[] tried = {0};
            int[] worked = {0};
            LayeredAshBlock.besideChanged = (world, at, state) -> {
                for (BlockPos cell : new BlockPos[] {pos, beside}) {
                    tried[0]++;
                    worked[0] += LayeredCells.canTakeLayer(level, cell, ash) || LayeredCells.takeLayer(level, cell, ash)
                            || LayeredCells.addLayer(level, cell, ash, anchor) || LayeredCells.moveLayer(level, cell, cell.west(), ash, anchor)
                            ? 1 : 0;
                }
            };
            LayeredAshBlock.refusesAt = refused ? pos : null;
            boolean moved = LayeredCells.moveLayer(level, pos, beside, ash, anchor);
            LayeredAshBlock.refusesAt = null;
            LayeredAshBlock.besideChanged = null;
            helper.assertTrue(tried[0] > 0 && worked[0] == 0 && moved != refused
                    && level.getBlockState(pos) == layers(anchor, refused ? 5 : 4)
                    && level.getBlockState(beside) == layers(anchor, refused ? 3 : 4),
                    worked[0] + " of " + tried[0] + " calls got into a move: " + level.getBlockState(pos) + ", " + level.getBlockState(beside));
            helper.assertTrue(LayeredCells.canTakeLayer(level, pos, ash) && LayeredCells.canTakeLayer(level, beside, ash),
                    "both cells are open again after a move");
        }
    }

    private static void expect(GameTestHelper helper, String what, boolean done, BlockPos first, BlockState firstBefore,
            BlockPos second, BlockState secondBefore) {
        ServerLevel level = helper.getLevel();
        helper.assertTrue(!done && level.getBlockState(first) == firstBefore && level.getBlockState(second) == secondBefore,
                what + (done ? ", and it counted: " : ", and wasn't undone: ") + level.getBlockState(first) + ", " + level.getBlockState(second));
    }
}
