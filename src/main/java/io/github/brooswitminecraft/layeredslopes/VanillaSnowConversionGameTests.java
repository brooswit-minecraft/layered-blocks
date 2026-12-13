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
 *
 * <p>John (comment 58570): the new-chunk/future-snowfall exclusion (self-review 58565/58566) is
 * deliberately NOT a GameTest here. Neither {@code @GameTest(required = false)} nor {@code
 * manualOnly = true} actually removes a test from {@code runGameTestServer}'s own automatic run
 * or its total count -- confirmed against the real decompiled sources: {@code
 * net.minecraft.server.Main} feeds {@code GameTestServer.create} straight from {@code
 * GameTestRegistry.getAllTestFunctions()}, which applies neither filter (the {@code manualOnly}
 * exclusion only exists in {@code TestFinder}'s separate query path, used by the in-game {@code
 * /test} command, not this dedicated server). There is no clean "runs, but doesn't count"
 * annotation option in this harness, so that coverage instead lives where John's own comment
 * assigns it: the pure decision math ({@link VanillaSnowConversion#isEligibleForMigration}) in the
 * no-boot {@code VanillaSnowConversionTest} (including the exact "excluded as new, then reloaded
 * non-new" case), and the real event-wiring/persistence proof in the one disposable save/reopen
 * playtest ({@code docs/MINECRAFT-635-playtest-fixture.md}).
 */
@GameTestHolder(LayeredSlopesMod.MODID)
@PrefixGameTestTemplate(false)
public final class VanillaSnowConversionGameTests {
    private VanillaSnowConversionGameTests() {}

    private static BlockState vanillaSnow(int layers) {
        return Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers);
    }

    /**
     * A GameTest's own structure template chunk already goes through a REAL {@code
     * ChunkEvent.Load} as part of the GameTestServer's own bootstrap (pasting/preparing the test
     * structure), before a test body gets to post its own synthetic event -- which, under the
     * new durable attachment, may have already sealed this chunk's migration decision one way or
     * the other. Tests that want to deliberately exercise a specific {@code onChunkLoad} scenario
     * via a synthetic {@code ChunkEvent.Load} must first force the attachment back to "pending",
     * or they'd be testing against whatever the harness's own unrelated bootstrap load already
     * decided, not the scenario the test actually names.
     */
    private static void resetMigrationPending(ChunkAccess chunk) {
        chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_MIGRATION_PENDING.get(), true);
    }

    /**
     * A GameTest structure's absolute placement in the test world isn't chunk-aligned to its own
     * relative coordinates -- several positions that look close together in template-relative
     * terms (e.g. x=1, x=2, x=3) can land in two DIFFERENT real chunks depending on where this
     * test's structure happens to be placed this run. Fires a real, reset {@code ChunkEvent.Load}
     * (isNewChunk=false) for every DISTINCT chunk any of the given positions actually falls in,
     * then drains the deferred conversion queue once -- so a test that sprinkles snow across a
     * structure converts correctly regardless of where the harness placed it.
     */
    private static void loadAllChunksPendingFor(ServerLevel level, BlockPos... positions) {
        java.util.Set<ChunkPos> seen = new java.util.HashSet<>();
        for (BlockPos pos : positions) {
            ChunkAccess chunk = level.getChunk(pos);
            if (seen.add(chunk.getPos())) {
                resetMigrationPending(chunk);
                NeoForge.EVENT_BUS.post(new ChunkEvent.Load(chunk, false));
            }
        }
        NeoForge.EVENT_BUS.post(new LevelTickEvent.Post(() -> true, level));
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

        loadAllChunksPendingFor(level, helper.absolutePos(thinOne), helper.absolutePos(thinFour), helper.absolutePos(thinEight));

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

        // Force the attachment back to "pending" so this really exercises the full onChunkLoad ->
        // onLevelTick pipeline re-scanning an already-converted chunk, rather than being skipped
        // for the unrelated reason that the harness's own bootstrap load already sealed it.
        resetMigrationPending(chunk);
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

    /**
     * John, comment 58660 (source review), then 58663, then 58665: snow placed into THIS SAME
     * chunk after its job was constructed must never be swept up, no matter how many ticks the
     * job's own processing takes, and regardless of whether it lands in a section that already
     * had other pre-existing snow or one that was entirely snow-free. An intermediate version of
     * this fix only decided section CANDIDACY eagerly at construction, leaving per-position reads
     * within an already-candidate section deferred -- which closed the snow-free-section case but
     * NOT the same-section case (new snow added next to other pre-existing snow in a section
     * already flagged a candidate could still be picked up later). John's correction (58665): a
     * "saved-state source" is needed, not a narrower exclusion that merely reduces how likely the
     * race is. The actual fix ({@code VanillaSnowConversion.snapshotSnowPositions}) captures the
     * EXACT set of positions holding snow, synchronously, at construction (i.e. at {@code
     * ChunkEvent.Load} time) -- so BOTH cases below are closed by the same mechanism, not two
     * different ones.
     */
    @GameTest(template = "flat_platform")
    public static void snowPlacedAfterThisChunksJobWasConstructedStaysVanillaForever(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos existingOne = new BlockPos(1, 1, 1);
        BlockPos existingTwo = new BlockPos(2, 1, 1);
        // Same section as existingOne/existingTwo -- already a "candidate" (if candidacy were
        // decided at section granularity) purely because of the OTHER pre-existing snow next to
        // it. This is the case the intermediate (candidate-sections-only) fix did NOT close.
        BlockPos sameSectionLater = new BlockPos(3, 1, 1);

        helper.setBlock(existingOne.below(), Blocks.STONE.defaultBlockState());
        helper.setBlock(existingTwo.below(), Blocks.STONE.defaultBlockState());
        helper.setBlock(sameSectionLater.below(), Blocks.STONE.defaultBlockState());
        helper.setBlock(existingOne, vanillaSnow(3));
        helper.setBlock(existingTwo, vanillaSnow(5));
        // sameSectionLater starts as air -- genuinely absent at the moment this chunk's job is
        // constructed, even though its own section already has other real snow in it.

        ChunkAccess chunk = level.getChunk(helper.absolutePos(existingOne));
        resetMigrationPending(chunk);
        // A different section entirely (19 blocks above existingOne, guaranteed to cross a
        // 16-block section boundary) that is genuinely snow-free right now -- the case the
        // intermediate fix DID already close. Placed directly via the level, same technique
        // conversionNeverTouchesBlocksOutsideTheLoadingChunk already uses, since it is well
        // outside this GameTest structure's own small bounding box.
        BlockPos differentSectionLater = helper.absolutePos(existingOne).above(19);
        level.setBlock(differentSectionLater.below(), Blocks.STONE.defaultBlockState(), 0);

        // Constructs this chunk's ChunkScanJob right now -- its exact snapshot is captured
        // synchronously, from the chunk's CURRENT content, which does not yet include either
        // "later" position.
        NeoForge.EVENT_BUS.post(new ChunkEvent.Load(chunk, false));

        // Place new vanilla snow strictly AFTER the job's snapshot was already fixed: one in the
        // same section as other real snow, one in a section that had none at all.
        helper.setBlock(sameSectionLater, vanillaSnow(4));
        level.setBlock(differentSectionLater, vanillaSnow(4), 0);

        for (int i = 0; i < 20 && chunk.getData(LayeredSlopesAttachments.VANILLA_SNOW_MIGRATION_PENDING.get()); i++) {
            VanillaSnowConversion.runTick(level, 1);
        }
        helper.assertTrue(!chunk.getData(LayeredSlopesAttachments.VANILLA_SNOW_MIGRATION_PENDING.get()),
                "the chunk's scan job must have actually finished and sealed within 20 budget-1 ticks");

        BlockState firstResult = helper.getBlockState(existingOne);
        helper.assertTrue(firstResult.is(LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()) && firstResult.getValue(LayeredBlock.LAYERS) == 6,
                "pre-existing snow present when this job's snapshot was captured must still convert, got " + firstResult);
        BlockState secondResult = helper.getBlockState(existingTwo);
        helper.assertTrue(secondResult.is(LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()) && secondResult.getValue(LayeredBlock.LAYERS) == 10,
                "pre-existing snow present when this job's snapshot was captured must still convert, got " + secondResult);

        BlockState sameSectionResult = helper.getBlockState(sameSectionLater);
        helper.assertTrue(sameSectionResult.is(Blocks.SNOW),
                "snow placed after this job's snapshot, even into a section that already had OTHER pre-existing "
                        + "snow, must stay vanilla forever, got " + sameSectionResult);
        BlockState differentSectionResult = level.getBlockState(differentSectionLater);
        helper.assertTrue(differentSectionResult.is(Blocks.SNOW),
                "snow placed after this job's snapshot, into a section that had no snow at all, must stay vanilla "
                        + "forever, got " + differentSectionResult);

        helper.succeed();
    }

    /*
     * MINECRAFT-635 (self-review, comment 58581/58582): a GameTest proving the tagged-invalid-
     * support branch of LayeredSnowBlock#survivesOn (migrated snow on minecraft:ice must break)
     * was deliberately NOT added here. John's "no new boot gate" instruction (58570, 58572) is
     * absolute, not "unless the new behavior happens to need tag data" -- and this harness has no
     * way to run a test without it counting toward the required gate (confirmed in an earlier
     * round: neither `required = false` nor `manualOnly = true` excludes a test from
     * runGameTestServer's own total). The non-tag branches (face-full / no-support) are still
     * covered no-boot by LayeredSnowBlockSupportTest; the tag-dependent branch is covered by the
     * disposable playtest fixture instead (docs/MINECRAFT-635-playtest-fixture.md).
     */
}
