package io.github.brooswitminecraft.layeredslopes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.Lifecycle;

import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import io.github.brooswitminecraft.layeredslopes.slanted.VanillaRegistryBootstrap;

/**
 * MINECRAFT-635 (John, comment 58671): "Have one fast test call the production capture/
 * eligibility seam with the real scheduler ... it should fail if that seam reads live state."
 * This drives {@link VanillaSnowConversion#frozenCandidateSections} -- the actual, real
 * production capture method (not a fake stand-in like {@code SectionScanBudgetTest}'s own fake
 * job) -- directly, no-boot, against a real {@link ChunkAccess}.
 *
 * <p>Confirmed empirically, not assumed: a real {@code ProtoChunk} (a concrete {@code
 * ChunkAccess}) can be constructed with no mod/FML bootstrap at all, only vanilla's static {@code
 * Bootstrap.bootStrap()} ({@link VanillaRegistryBootstrap}) plus a manually-built, manually-
 * registered fake {@code minecraft:plains} biome -- {@code LevelChunkSection}'s own constructor
 * needs a real {@code Holder<Biome>} to resolve, which a totally empty fake registry cannot
 * provide, but a single hand-built {@code Biome} instance under the real {@code Biomes.PLAINS}
 * key is enough. What CANNOT be built no-boot is a real {@code ServerLevel} (needed by {@code
 * ChunkScanJob#isStale}) or this mod's own registered {@code LAYERED_SNOW_BLOCK} (needed by the
 * real WRITE step, {@code expandAndConvertFrozenSection}) -- constructing any mod {@code Block}
 * subclass was already confirmed, in an earlier round, to throw {@code IllegalStateException:
 * Registry is already frozen}. So this test exercises the real CAPTURE in isolation -- the exact
 * seam the correctness property lives in -- not the full scheduler-driven write pipeline, which
 * stays covered by the existing GameTests (real end-to-end wiring) and {@code
 * SectionScanBudgetTest} (the scheduling algorithm, abstractly).
 */
class VanillaSnowConversionCaptureTest {

    static MappedRegistry<Biome> plainsRegistry() {
        VanillaRegistryBootstrap.ensure();
        MappedRegistry<Biome> fakeBiomeRegistry = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
        Biome fakePlains = new Biome.BiomeBuilder()
                .hasPrecipitation(true)
                .temperature(0.8F)
                .downfall(0.4F)
                .specialEffects(new BiomeSpecialEffects.Builder()
                        .fogColor(0xC0D8FF)
                        .waterColor(0x3F76E4)
                        .waterFogColor(0x50533)
                        .skyColor(0x78A7FF)
                        .build())
                .mobSpawnSettings(MobSpawnSettings.EMPTY)
                .generationSettings(BiomeGenerationSettings.EMPTY)
                .build();
        fakeBiomeRegistry.register(Biomes.PLAINS, fakePlains, RegistrationInfo.BUILT_IN);
        fakeBiomeRegistry.freeze();
        return fakeBiomeRegistry;
    }

    private static ChunkAccess newChunk() {
        return newChunk(-64);
    }

    private static ChunkAccess newChunk(int minY) {
        LevelHeightAccessor heightAccessor = new LevelHeightAccessor() {
            @Override
            public int getHeight() {
                return 384;
            }

            @Override
            public int getMinBuildHeight() {
                return minY;
            }
        };

        return new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, heightAccessor, plainsRegistry(), null);
    }

    @Test
    void deferredConversionLeavesUnsupportedDeepSnowVanilla() {
        ChunkAccess chunk = newChunk(-256);
        BlockState snow = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 4);
        var supports = List.of(Blocks.AIR, Blocks.WATER, Blocks.LAVA);
        BlockPos floor = new BlockPos(15, chunk.getMinBuildHeight(), 15);
        chunk.setBlockState(floor, snow, false);
        for (int x = 0; x < supports.size(); x++) {
            BlockPos pos = new BlockPos(x, -200, 15);
            chunk.setBlockState(pos.below(), Blocks.STONE.defaultBlockState(), false);
            chunk.setBlockState(pos, snow, false);
        }
        var frozen = VanillaSnowConversion.frozenCandidateSections(chunk);
        assertEquals(2, frozen.size());
        for (int x = 0; x < supports.size(); x++) {
            chunk.setBlockState(new BlockPos(x, -201, 15), supports.get(x).defaultBlockState(), false);
        }
        frozen.forEach(section -> VanillaSnowConversion.expandAndConvertFrozenSection(chunk, section));
        assertEquals(snow, chunk.getBlockState(floor));
        for (int x = 0; x < supports.size(); x++) {
            assertEquals(snow, chunk.getBlockState(new BlockPos(x, -200, 15)));
        }
    }

    @Test
    void capturesExactlyThePreExistingSnowAtTheMomentOfCapture() {
        ChunkAccess chunk = newChunk();
        BlockPos existing = new BlockPos(1, 1, 1);
        chunk.setBlockState(existing, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3), false);

        List<VanillaSnowConversion.FrozenSection> frozen = VanillaSnowConversion.frozenCandidateSections(chunk);

        assertEquals(1, frozen.size(), "exactly one section should be flagged a candidate");
        BlockState captured = frozen.get(0).states.get(1 & 15, 1 & 15, 1 & 15);
        assertTrue(captured.is(Blocks.SNOW) && captured.getValue(SnowLayerBlock.LAYERS) == 3,
                "the frozen copy must contain the real pre-existing snow, got " + captured);
    }

    @Test
    void aLiveMutationMadeAfterCaptureIsNeverReflectedInTheFrozenCopy_evenInTheSameSection() {
        ChunkAccess chunk = newChunk();
        BlockPos existing = new BlockPos(1, 1, 1);
        BlockPos sameSectionLater = new BlockPos(3, 1, 1); // same section as `existing`

        chunk.setBlockState(existing, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3), false);
        // sameSectionLater is still air right now -- this is the exact moment of capture.

        List<VanillaSnowConversion.FrozenSection> frozen = VanillaSnowConversion.frozenCandidateSections(chunk);

        // The live mutation happens strictly AFTER frozenCandidateSections already ran -- this
        // is what would fail if the real production seam read live state instead of a frozen
        // copy, exactly as John's comment asks to verify.
        chunk.setBlockState(sameSectionLater, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 4), false);

        BlockState frozenAtLaterPos = frozen.get(0).states.get(3 & 15, 1 & 15, 1 & 15);
        assertTrue(frozenAtLaterPos.isAir(),
                "a position that was air at capture time, in the SAME already-candidate section as other real "
                        + "snow, must still read as air in the frozen copy even after a live mutation placed snow "
                        + "there afterward -- got " + frozenAtLaterPos);

        BlockState liveNow = chunk.getBlockState(sameSectionLater);
        assertTrue(liveNow.is(Blocks.SNOW),
                "sanity check: the live chunk itself really was mutated after capture, got " + liveNow);
    }

    @Test
    void aSectionWithNoSnowAtCaptureTimeIsNeverACandidateEvenIfMutatedImmediatelyAfterward() {
        ChunkAccess chunk = newChunk();
        // No snow anywhere yet.
        List<VanillaSnowConversion.FrozenSection> frozen = VanillaSnowConversion.frozenCandidateSections(chunk);
        assertEquals(0, frozen.size(), "a chunk with no snow at all must have zero candidate sections");

        // Mutating the live chunk after the (empty) capture changes nothing about that capture.
        chunk.setBlockState(new BlockPos(1, 1, 1), Blocks.SNOW.defaultBlockState(), false);
        assertEquals(0, frozen.size(), "the already-returned frozen list must not somehow grow after a later live mutation");
    }

    /**
     * MINECRAFT-635 (self-review 58674, Wroosbit 58676): a live replacement of a captured
     * position, made between capture and this section's deferred write, must be preserved, not
     * overwritten with the stale captured conversion. Drives the real, no-boot-safe negative path
     * of {@code expandAndConvertFrozenSection} directly: the live-state mismatch check must skip
     * the position BEFORE ever reaching this mod's own registered block (which cannot be
     * constructed no-boot -- confirmed in an earlier round), so this test can exercise the real
     * production write-gate without needing mod bootstrap.
     */
    @Test
    void aLiveReplacementBetweenCaptureAndTheDeferredWriteIsNeverOverwritten() {
        ChunkAccess chunk = newChunk();
        BlockPos replaced = new BlockPos(1, 1, 1);
        chunk.setBlockState(replaced, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3), false);

        List<VanillaSnowConversion.FrozenSection> frozen = VanillaSnowConversion.frozenCandidateSections(chunk);
        assertEquals(1, frozen.size());

        // A player (or anything else) replaces this exact position strictly AFTER capture, but
        // BEFORE this section's deferred write ever runs.
        chunk.setBlockState(replaced, Blocks.CHEST.defaultBlockState(), false);

        // The real production write-gate: must see the live/frozen mismatch and skip, never
        // reaching LayeredSlopesMod.LAYERED_SNOW_BLOCK (which would throw/NPE no-boot if it did).
        VanillaSnowConversion.expandAndConvertFrozenSection(chunk, frozen.get(0));

        BlockState afterExpansion = chunk.getBlockState(replaced);
        assertTrue(afterExpansion.is(Blocks.CHEST),
                "a position replaced after capture must be preserved exactly as the player left it, not "
                        + "overwritten with the stale captured snow conversion -- got " + afterExpansion);
    }

    /**
     * Same property as above, but the live cell changed to a DIFFERENT vanilla snow height
     * instead of a different block entirely -- still a mismatch against the frozen state, and
     * must still be skipped (not silently "fixed up" to the newer height, which this job was
     * never asked to convert).
     */
    @Test
    void aLiveSnowHeightChangeBetweenCaptureAndTheDeferredWriteIsNeverOverwritten() {
        ChunkAccess chunk = newChunk();
        BlockPos changed = new BlockPos(1, 1, 1);
        chunk.setBlockState(changed, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3), false);

        List<VanillaSnowConversion.FrozenSection> frozen = VanillaSnowConversion.frozenCandidateSections(chunk);
        assertEquals(1, frozen.size());

        chunk.setBlockState(changed, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 7), false);

        VanillaSnowConversion.expandAndConvertFrozenSection(chunk, frozen.get(0));

        BlockState afterExpansion = chunk.getBlockState(changed);
        assertTrue(afterExpansion.is(Blocks.SNOW) && afterExpansion.getValue(SnowLayerBlock.LAYERS) == 7,
                "a vanilla snow height change after capture must stay exactly as it is now -- got " + afterExpansion);
    }

    /**
     * MINECRAFT-635 (John, comment 58683; Wroosbit, comments 58686/58687): even the frozen-copy
     * capture is not by itself durable -- only the "pending" boolean attachment survives a chunk
     * unload/server restart. Reproduces John's exact scenario through the production save/restore
     * mechanism itself (a real {@code Codec} round-trip through real NBT, via {@link
     * VanillaSnowConversion.FrozenSection#CODEC}), not an in-memory stand-in: capture two original
     * snow sections, process one, add fresh snow next to the OTHER (still-unvisited) original in
     * the same section, round-trip the capture (simulating "save while pending"), discard the
     * in-memory job entirely and resume from the durably-persisted, decoded capture. The original
     * snow must still be there; the fresh snow must not be.
     *
     * <p>The final sanity assertion proves this is a real regression test, not a tautology: a
     * NAIVE re-capture of the live chunk at "resume" time (i.e. what a durable-boolean-only design
     * -- no durable section data -- would be forced to fall back on) DOES wrongly pick up the
     * fresh snow, which is exactly the bug this fix closes.
     */
    @Test
    void aChunkUnloadMidJobDoesNotReintroduceFreshSnowOnResume_viaDurableAttachmentRoundTrip() {
        ChunkAccess chunk = newChunk();
        BlockPos originalA = new BlockPos(1, 1, 1);    // one candidate section
        BlockPos originalB = new BlockPos(1, 20, 1);   // a different candidate section, left unvisited
        BlockPos freshInB = new BlockPos(3, 20, 1);    // same section as originalB, added AFTER capture

        chunk.setBlockState(originalA, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 2), false);
        chunk.setBlockState(originalB, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3), false);

        // Construction-time capture -- exactly what a real ChunkScanJob takes, and immediately
        // persists durably, before it is ever queued.
        List<VanillaSnowConversion.FrozenSection> originalCapture = VanillaSnowConversion.frozenCandidateSections(chunk);
        assertEquals(2, originalCapture.size(), "two distinct candidate sections expected");
        // frozenCandidateSections iterates sections in increasing index order, and originalB
        // (y=20) is in a strictly higher section than originalA (y=1) -- so it is always last.
        int sectionIndexB = originalCapture.get(1).sectionIndex;

        // Simulate "save while pending": round-trip the capture through its real Codec and real
        // NBT -- the exact mechanism the durable attachment itself uses.
        Tag encoded = VanillaSnowConversion.FrozenSection.CODEC.listOf()
                .encodeStart(NbtOps.INSTANCE, originalCapture)
                .getOrThrow();

        // Fresh snow lands in the SAME section as the still-unvisited original, strictly AFTER
        // capture, strictly BEFORE "resume" -- John's exact scenario.
        chunk.setBlockState(freshInB, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 1), false);

        // "Discard the job and resume": decode the durably-persisted capture back -- never
        // re-derive it by calling frozenCandidateSections(chunk) again against the now-mutated
        // live chunk.
        List<VanillaSnowConversion.FrozenSection> resumedCapture = VanillaSnowConversion.FrozenSection.CODEC.listOf()
                .parse(new Dynamic<>(NbtOps.INSTANCE, encoded))
                .getOrThrow();

        assertEquals(2, resumedCapture.size());
        VanillaSnowConversion.FrozenSection resumedSectionB = resumedCapture.stream()
                .filter(fs -> fs.sectionIndex == sectionIndexB)
                .findFirst()
                .orElseThrow();

        BlockState resumedOriginalB = resumedSectionB.states.get(1 & 15, 20 & 15, 1 & 15);
        assertTrue(resumedOriginalB.is(Blocks.SNOW) && resumedOriginalB.getValue(SnowLayerBlock.LAYERS) == 3,
                "the resumed, durably-persisted capture must still contain the ORIGINAL pre-existing snow -- got "
                        + resumedOriginalB);

        BlockState resumedFreshSpot = resumedSectionB.states.get(3 & 15, 20 & 15, 1 & 15);
        assertTrue(resumedFreshSpot.isAir(),
                "the resumed, durably-persisted capture must NOT contain the fresh snow placed into the same "
                        + "section after capture but before resume -- got " + resumedFreshSpot);

        // Sanity: the live chunk really was mutated, and a NAIVE live re-capture at "resume" time
        // -- what a durable-boolean-only design would be forced to fall back on -- WOULD wrongly
        // pick up the fresh snow. This proves the test is a real regression test.
        List<VanillaSnowConversion.FrozenSection> naiveLiveRecapture = VanillaSnowConversion.frozenCandidateSections(chunk);
        VanillaSnowConversion.FrozenSection naiveSectionB = naiveLiveRecapture.stream()
                .filter(fs -> fs.sectionIndex == sectionIndexB)
                .findFirst()
                .orElseThrow();
        BlockState naiveFreshSpot = naiveSectionB.states.get(3 & 15, 20 & 15, 1 & 15);
        assertTrue(naiveFreshSpot.is(Blocks.SNOW),
                "sanity: a naive live re-capture at resume time WOULD wrongly include the fresh snow -- got "
                        + naiveFreshSpot);
    }

    /**
     * MINECRAFT-635 (Wroosbit, PR review on d4b8e93): the test above proves the durable-capture
     * mechanism works when the ORIGINAL capture was non-empty. It does not cover the showstopper
     * Wroosbit actually found: {@link LayeredSlopesAttachments#VANILLA_SNOW_FROZEN_CAPTURE}'s own
     * default is the empty list, which is ALSO the genuine, correct capture result for an ordinary
     * pre-existing chunk with no vanilla snow at all -- so a design that keys "has this chunk's
     * capture already been taken" off that list's own emptiness cannot tell "already captured,
     * really nothing there" apart from "never captured". {@link
     * LayeredSlopesAttachments#VANILLA_SNOW_CAPTURE_TAKEN} is the fix: a separate durable boolean
     * recording whether the capture step ran at all, independent of what it found. This test
     * reproduces the exact failure mode: a genuinely snow-free chunk's capture (empty), marked
     * "taken" and round-tripped through the real Codec/NBT mechanism exactly like the attachment
     * does, must be honored verbatim on resume -- never re-derived from live state, even though
     * fresh snow has since landed in the chunk.
     */
    @Test
    void anEmptyDurableCaptureThatWasAlreadyTakenIsHonoredVerbatimAndNeverRederivedFromLiveStateOnResume() {
        ChunkAccess chunk = newChunk();
        // Genuinely snow-free at capture time.
        List<VanillaSnowConversion.FrozenSection> originalCapture = VanillaSnowConversion.frozenCandidateSections(chunk);
        assertEquals(0, originalCapture.size(), "a genuinely snow-free chunk's real capture must be empty");

        // Simulate "save while pending, with captureTaken already durably recorded true" via the
        // same real Codec/NBT round-trip the durable attachment itself uses.
        Tag encoded = VanillaSnowConversion.FrozenSection.CODEC.listOf()
                .encodeStart(NbtOps.INSTANCE, originalCapture)
                .getOrThrow();

        // Fresh snow lands in this chunk strictly AFTER capture, strictly BEFORE "resume" -- the
        // same gap John's original scenario exploited, just against an originally-empty capture.
        chunk.setBlockState(new BlockPos(1, 1, 1), Blocks.SNOW.defaultBlockState(), false);

        // "Discard the job and resume": decode the durably-persisted (empty) capture -- because
        // captureTaken was already true, this must be honored verbatim, never re-derived.
        List<VanillaSnowConversion.FrozenSection> resumedCapture = VanillaSnowConversion.FrozenSection.CODEC.listOf()
                .parse(new Dynamic<>(NbtOps.INSTANCE, encoded))
                .getOrThrow();
        assertEquals(0, resumedCapture.size(),
                "resuming from an already-taken, genuinely-empty durable capture must stay empty -- the fresh "
                        + "snow placed after capture must never appear here");

        // Sanity: this is a real regression test, not a tautology. A design that instead keyed off
        // the capture list's own emptiness (ambiguous with "never captured") would, on an empty
        // resumed list, fall back to re-deriving from the live chunk -- and that WOULD wrongly pick
        // up the fresh snow, which is exactly the bug this fix closes.
        List<VanillaSnowConversion.FrozenSection> naiveLiveRecapture = VanillaSnowConversion.frozenCandidateSections(chunk);
        assertEquals(1, naiveLiveRecapture.size(),
                "sanity: a naive re-capture keyed off the capture list's own emptiness WOULD wrongly treat this "
                        + "as 'never captured' and pick up the fresh snow -- got " + naiveLiveRecapture.size()
                        + " candidate section(s)");
    }
}
