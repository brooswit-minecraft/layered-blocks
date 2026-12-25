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
}
