package io.github.brooswitminecraft.layeredslopes;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * MINECRAFT-635 acceptance evidence: real runtime proof that existing vanilla thin snow already
 * sitting in a chunk converts to this mod's {@code LAYERED_SNOW_BLOCK} as that chunk loads,
 * correctly mapped, excluding every other material, safe to repeat, and bounded to the one
 * loading chunk. See {@code scripts/check_gametest_count.py}, which fails closed unless every
 * test in this suite (plus {@link LayeredBlockGameTests}'s own) is named as having actually run
 * and passed.
 */
@GameTestHolder(LayeredSlopesMod.MODID)
@PrefixGameTestTemplate(false)
public final class VanillaSnowConversionGameTests {
    private VanillaSnowConversionGameTests() {}

    private static BlockState vanillaSnow(int layers) {
        return Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers);
    }

    /**
     * Exercises the real production entry points ({@link VanillaSnowConversion#onChunkLoad}/
     * {@link VanillaSnowConversion#onLevelTick}, posted exactly as NeoForge would), not just the
     * inner scan directly, to prove the whole wire-up actually converts a loading chunk. Three
     * vanilla snow heights (1, 4, 8 of 8) map to this mod's 2x-scaled FLOOR layers (2, 8, 16);
     * a full snow block and plain dirt alongside them must be left completely untouched -- the
     * generic full-block converter path never applies to vanilla thin snow (John's review note,
     * comment 58119).
     */
    @GameTest(template = "flat_platform")
    public static void vanillaSnowThicknessMapsAndOnlyThinSnowConverts(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos thinOne = new BlockPos(1, 1, 1);
        BlockPos thinFour = new BlockPos(2, 1, 1);
        BlockPos thinEight = new BlockPos(3, 1, 1);
        BlockPos fullSnow = new BlockPos(4, 1, 1);
        BlockPos plainDirt = new BlockPos(5, 1, 1);

        // Vanilla SnowLayerBlock.canSurvive requires a solid block below -- don't assume the
        // template leaves one there (same reasoning as dirtPathConversionPreservesItsFifteenLayerStartingHeight
        // above), establish it explicitly for every snow position.
        for (BlockPos snowPos : new BlockPos[] {thinOne, thinFour, thinEight}) {
            helper.setBlock(snowPos.below(), Blocks.STONE.defaultBlockState());
        }
        helper.setBlock(thinOne, vanillaSnow(1));
        helper.setBlock(thinFour, vanillaSnow(4));
        helper.setBlock(thinEight, vanillaSnow(8));
        helper.setBlock(fullSnow, Blocks.SNOW_BLOCK.defaultBlockState());
        helper.setBlock(plainDirt, Blocks.DIRT.defaultBlockState());

        ChunkAccess chunk = level.getChunk(helper.absolutePos(thinOne));
        NeoForge.EVENT_BUS.post(new ChunkEvent.Load(chunk, false));
        NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));

        assertMapped(helper, thinOne, 2);
        assertMapped(helper, thinFour, 8);
        assertMapped(helper, thinEight, 16);

        BlockState stillFullSnow = helper.getBlockState(fullSnow);
        helper.assertTrue(stillFullSnow.is(Blocks.SNOW_BLOCK),
                "a full SNOW_BLOCK must never be touched by this thin-snow-only conversion, got " + stillFullSnow);
        BlockState stillDirt = helper.getBlockState(plainDirt);
        helper.assertTrue(stillDirt.is(Blocks.DIRT), "an unrelated material must never be touched, got " + stillDirt);

        helper.succeed();
    }

    private static void assertMapped(GameTestHelper helper, BlockPos pos, int expectedLayers) {
        BlockState converted = helper.getBlockState(pos);
        helper.assertTrue(converted.is(LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()),
                pos + ": expected the converted LAYERED_SNOW_BLOCK material, got " + converted);
        helper.assertTrue(converted.getValue(LayeredBlock.ANCHOR) == Anchor.FLOOR,
                pos + ": a converted thin-snow cell must be FLOOR-anchored, got " + converted.getValue(LayeredBlock.ANCHOR));
        helper.assertTrue(converted.getValue(LayeredBlock.LAYERS) == expectedLayers,
                pos + ": expected " + expectedLayers + " mapped layers, got " + converted.getValue(LayeredBlock.LAYERS));
    }

    /**
     * Repeat-safety (ticket requirement): running the real load-triggered conversion twice over
     * the same already-converted chunk -- once via the direct scan, once more through the full
     * {@code ChunkEvent.Load}/{@code LevelTickEvent.Post} pipeline a second real load would fire
     * -- must leave the already-converted cell exactly as it was, since a converted cell is no
     * longer {@code Blocks.SNOW} for the second pass to find.
     */
    @GameTest(template = "flat_platform")
    public static void repeatedConversionOfAnAlreadyConvertedChunkIsANoOp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos.below(), Blocks.STONE.defaultBlockState());
        helper.setBlock(pos, vanillaSnow(5));

        ChunkAccess chunk = level.getChunk(helper.absolutePos(pos));
        VanillaSnowConversion.convertChunk(chunk);
        BlockState afterFirst = helper.getBlockState(pos);
        helper.assertTrue(afterFirst.is(LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()) && afterFirst.getValue(LayeredBlock.LAYERS) == 10,
                "expected the first conversion to map 5 vanilla layers to 10, got " + afterFirst);

        VanillaSnowConversion.convertChunk(chunk);
        BlockState afterSecondDirectCall = helper.getBlockState(pos);
        helper.assertTrue(afterSecondDirectCall == afterFirst,
                "a second direct conversion of an already-converted cell must be a pure no-op, got " + afterSecondDirectCall);

        NeoForge.EVENT_BUS.post(new ChunkEvent.Load(chunk, false));
        NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
        BlockState afterSecondRealLoad = helper.getBlockState(pos);
        helper.assertTrue(afterSecondRealLoad == afterFirst,
                "a second real ChunkEvent.Load/tick cycle over an already-converted chunk must leave it unchanged, got "
                        + afterSecondRealLoad);

        helper.succeed();
    }

    /**
     * Bounded-processing (ticket requirement): converting one chunk must never read or alter a
     * block belonging to a different chunk. Places vanilla snow in a column that is, by
     * construction, outside the loading chunk's own 16x16 bounds, then proves the conversion of
     * that chunk left it untouched -- the loop in {@link VanillaSnowConversion#convertChunk}
     * is scoped to {@code chunk.getPos()}'s own min block X/Z, so this snow was never visited.
     */
    @GameTest(template = "flat_platform")
    public static void conversionNeverTouchesBlocksOutsideTheLoadingChunk(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos insidePos = new BlockPos(1, 1, 1);
        helper.setBlock(insidePos.below(), Blocks.STONE.defaultBlockState());
        helper.setBlock(insidePos, vanillaSnow(3));

        ChunkAccess chunk = level.getChunk(helper.absolutePos(insidePos));
        ChunkPos chunkPos = chunk.getPos();
        // One full chunk width east: guaranteed to belong to a different chunk column than `chunk`.
        BlockPos outsidePos = new BlockPos(chunkPos.getMinBlockX() + 20, helper.absolutePos(insidePos).getY(), chunkPos.getMinBlockZ() + 2);
        level.setBlock(outsidePos, vanillaSnow(6), 0);

        VanillaSnowConversion.convertChunk(chunk);

        BlockState insideResult = helper.getBlockState(insidePos);
        helper.assertTrue(insideResult.is(LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()),
                "the snow actually inside the loading chunk must still convert, got " + insideResult);

        BlockState outsideResult = level.getBlockState(outsidePos);
        helper.assertTrue(outsideResult.is(Blocks.SNOW),
                "snow belonging to a different chunk must never be touched by this chunk's own conversion, got " + outsideResult);

        helper.succeed();
    }
}
