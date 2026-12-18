package io.github.brooswitminecraft.layeredslopes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import io.github.brooswitminecraft.layeredslopes.slanted.VanillaRegistryBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Isolated by snowResumeTest. Exercises NBT and real conversion writes, not server callbacks. */
class VanillaSnowResumeTest {
    private static final class CountingChunk extends ProtoChunk {
        int writes;

        CountingChunk() {
            super(new ChunkPos(0, 0), UpgradeData.EMPTY, LevelHeightAccessor.create(-256, 384),
                    VanillaSnowConversionCaptureTest.plainsRegistry(), null);
        }

        @Override
        public BlockState setBlockState(BlockPos pos, BlockState state, boolean moving) {
            writes++;
            return super.setBlockState(pos, state, moving);
        }
    }

    @BeforeAll
    static void registerLayeredSnow() {
        VanillaRegistryBootstrap.ensure();
        var registry = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;
        registry.unfreeze();
        try {
            Registry.register(registry, ResourceLocation.parse("dynamicterrain:layered_snow_block"),
                    new LayeredSnowBlock(Block.Properties.ofFullCopy(Blocks.SNOW_BLOCK).noOcclusion().randomTicks()));
        } finally {
            registry.freeze();
        }
    }

    @Test
    void resumeWritesOnlyTheRemainingOriginalSnow() {
        var chunk = new CountingChunk();

        var first = new BlockPos(2, -200, 2);
        var pending = new BlockPos(2, -180, 2);
        var fresh = new BlockPos(4, -180, 2);
        var snow = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 4);
        for (var pos : List.of(first, pending, fresh)) {
            chunk.setBlockState(pos.below(), Blocks.STONE.defaultBlockState(), false);
        }
        chunk.setBlockState(first, snow, false);
        chunk.setBlockState(pending, snow.setValue(SnowLayerBlock.LAYERS, 8), false);
        var capture = VanillaSnowConversion.frozenCandidateSections(chunk);
        assertEquals(2, capture.size());
        var codec = VanillaSnowConversion.FrozenSection.CODEC.listOf();
        var saved = codec.encodeStart(NbtOps.INSTANCE, capture).getOrThrow();
        chunk.writes = 0;
        VanillaSnowConversion.expandAndConvertFrozenSection(chunk, capture.getFirst());
        assertEquals(1, chunk.writes);
        assertMapped(chunk, first, 8);
        assertTrue(chunk.getBlockState(pending).is(Blocks.SNOW));
        chunk.setBlockState(fresh, snow, false);

        // Restore the live cells separately from the original frozen candidate list.
        var restored = new CountingChunk();
        for (var pos : List.of(first, pending, fresh, first.below(), pending.below(), fresh.below())) {
            var tag = BlockState.CODEC.encodeStart(NbtOps.INSTANCE, chunk.getBlockState(pos)).getOrThrow();
            restored.setBlockState(pos, BlockState.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow(), false);
        }
        var resumed = codec.parse(NbtOps.INSTANCE, saved).getOrThrow();
        restored.writes = 0;
        VanillaSnowConversion.expandAndConvertFrozenSection(restored, resumed.getFirst());
        assertEquals(0, restored.writes, "already converted section");
        VanillaSnowConversion.expandAndConvertFrozenSection(restored, resumed.getLast());
        assertEquals(1, restored.writes, "pending section");
        restored.writes = 0;
        resumed.forEach(section -> VanillaSnowConversion.expandAndConvertFrozenSection(restored, section));
        assertEquals(0, restored.writes, "second replay");
        assertEquals(snow, restored.getBlockState(fresh));
        assertMapped(restored, first, 8);
        assertMapped(restored, pending, 16);
    }

    /**
     * PR #17 review: a chunk that unloads and loads again before its queued job runs must be
     * migrated in the newly loaded instance, never in the detached one.
     */
    @Test
    void reloadBeforeServiceMigratesTheActiveChunkInstance() {
        var snowPos = new BlockPos(3, -150, 3);
        var snow = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 2);
        var detached = new CountingChunk();
        var active = new CountingChunk();
        for (var chunk : List.of(detached, active)) {
            chunk.setBlockState(snowPos.below(), Blocks.STONE.defaultBlockState(), false);
            chunk.setBlockState(snowPos, snow, false);
        }
        // The capture taken on the first load is what the reloaded instance reads back durably.
        var capture = VanillaSnowConversion.frozenCandidateSections(detached);
        assertEquals(1, capture.size());
        var loaded = new AtomicReference<ChunkAccess>(detached);
        var pos = detached.getPos();

        var jobs = new ArrayDeque<VanillaSnowConversion.ChunkScanJob>();
        var queued = new HashSet<ChunkPos>();
        var firstJob = new VanillaSnowConversion.ChunkScanJob(p -> loaded.get(), pos, detached, capture);
        VanillaSnowConversion.enqueue(jobs, queued, firstJob);
        VanillaSnowConversion.enqueue(jobs, queued, firstJob);
        assertEquals(1, jobs.size(), "the same instance is queued once");

        // Unload and reload at the same position before the job is serviced.
        loaded.set(active);
        assertTrue(firstJob.isStale(), "a job holding the detached instance is stale");
        var reloadJob = new VanillaSnowConversion.ChunkScanJob(p -> loaded.get(), pos, active, capture);
        VanillaSnowConversion.enqueue(jobs, queued, reloadJob);
        assertEquals(1, jobs.size());
        assertTrue(jobs.peekFirst() == reloadJob, "the reload replaces the queued job");

        detached.writes = 0;
        active.writes = 0;
        var removed = new ArrayList<VanillaSnowConversion.ChunkScanJob>();
        SectionScanBudget.runTick(jobs, 64, removed::add);
        assertTrue(jobs.isEmpty());
        assertEquals(List.of(reloadJob), removed);
        assertEquals(0, detached.writes, "the detached instance is never written");
        assertEquals(snow, detached.getBlockState(snowPos));
        assertEquals(1, active.writes);
        assertMapped(active, snowPos, 4);
    }

    /** A job whose chunk was reloaded is dropped without writing, even with no replacement queued. */
    @Test
    void staleInstanceIsDroppedWithoutWrites() {
        var snowPos = new BlockPos(5, -150, 5);
        var snow = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3);
        var detached = new CountingChunk();
        detached.setBlockState(snowPos.below(), Blocks.STONE.defaultBlockState(), false);
        detached.setBlockState(snowPos, snow, false);
        var capture = VanillaSnowConversion.frozenCandidateSections(detached);
        ChunkAccess active = new CountingChunk();

        var jobs = new ArrayDeque<VanillaSnowConversion.ChunkScanJob>();
        VanillaSnowConversion.enqueue(jobs, new HashSet<>(),
                new VanillaSnowConversion.ChunkScanJob(p -> active, detached.getPos(), detached, capture));
        detached.writes = 0;
        SectionScanBudget.runTick(jobs, 64, job -> {});
        assertTrue(jobs.isEmpty());
        assertEquals(0, detached.writes);
        assertEquals(snow, detached.getBlockState(snowPos));
    }

    private static void assertMapped(ProtoChunk chunk, BlockPos pos, int height) {
        var state = chunk.getBlockState(pos);
        assertTrue(state.getValue(LayeredSnowBlock.MIGRATED));
        assertEquals(Anchor.FLOOR, state.getValue(LayeredBlock.ANCHOR));
        assertEquals(height, state.getValue(LayeredBlock.LAYERS));
        assertEquals(height, state.getShape(chunk, pos).max(Direction.Axis.Y) * 16);
        assertEquals(height - 2, state.getCollisionShape(chunk, pos).max(Direction.Axis.Y) * 16);
    }
}
