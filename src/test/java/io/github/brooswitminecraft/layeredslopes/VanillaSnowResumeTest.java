package io.github.brooswitminecraft.layeredslopes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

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
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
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

    @Test
    void resumeWritesOnlyTheRemainingOriginalSnow() {
        var chunk = new CountingChunk();
        var registry = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;
        registry.unfreeze();
        try {
            Registry.register(registry, ResourceLocation.parse("dynamicterrain:layered_snow_block"),
                    new LayeredSnowBlock(Block.Properties.ofFullCopy(Blocks.SNOW_BLOCK).noOcclusion().randomTicks()));
        } finally {
            registry.freeze();
        }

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

    private static void assertMapped(ProtoChunk chunk, BlockPos pos, int height) {
        var state = chunk.getBlockState(pos);
        assertTrue(state.getValue(LayeredSnowBlock.MIGRATED));
        assertEquals(Anchor.FLOOR, state.getValue(LayeredBlock.ANCHOR));
        assertEquals(height, state.getValue(LayeredBlock.LAYERS));
        assertEquals(height, state.getShape(chunk, pos).max(Direction.Axis.Y) * 16);
        assertEquals(height - 2, state.getCollisionShape(chunk, pos).max(Direction.Axis.Y) * 16);
    }
}
