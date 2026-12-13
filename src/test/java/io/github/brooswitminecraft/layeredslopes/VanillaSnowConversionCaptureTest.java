package io.github.brooswitminecraft.layeredslopes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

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

    /**
     * A real, minimal, no-boot {@code ChunkAccess}. Package-private helper, not a fake -- every
     * object here is the genuine vanilla class.
     */
    private static ChunkAccess newChunk() {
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

        LevelHeightAccessor heightAccessor = new LevelHeightAccessor() {
            @Override
            public int getHeight() {
                return 384;
            }

            @Override
            public int getMinBuildHeight() {
                return -64;
            }
        };

        return new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, heightAccessor, fakeBiomeRegistry, null);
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
}
