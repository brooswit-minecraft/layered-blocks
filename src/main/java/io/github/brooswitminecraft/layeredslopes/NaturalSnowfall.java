package io.github.brooswitminecraft.layeredslopes;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/** The weather placement path only; never scans chunks or changes the saved-snow migration. */
public final class NaturalSnowfall {
    private NaturalSnowfall() {}

    public static void accumulate(ServerLevel level, Biome biome, BlockPos surface) {
        // The motion-blocking heightmap may point above a custom snow cell instead of at it.
        // Only extend a floor stack in that column; never overwrite other material.
        if (!level.isInWorldBounds(surface) || !level.isAreaLoaded(surface, 1)) return;
        var snow = LayeredSlopesMod.LAYERED_SNOW_BLOCK.get();
        BlockPos pos = surface;
        BlockState old = level.getBlockState(pos);
        if (old.isAir() && level.isInWorldBounds(pos.below())) {
            BlockState below = level.getBlockState(pos.below());
            if (below.is(snow) && below.getValue(LayeredBlock.ANCHOR) == Anchor.FLOOR) {
                pos = pos.below();
                old = below;
            }
        }
        if (!level.isInWorldBounds(pos) || !level.isAreaLoaded(pos, 1)
                || !old.getFluidState().isEmpty()) return;
        int cap = Math.min(level.getGameRules().getInt(GameRules.RULE_SNOW_ACCUMULATION_HEIGHT), 8) * 2;
        if (cap <= 0) return;
        final BlockState next;
        if (old.is(snow)) {
            if (old.getValue(LayeredBlock.ANCHOR) != Anchor.FLOOR
                    || biome.warmEnoughToRain(pos)
                    || level.getBrightness(LightLayer.BLOCK, pos) >= 10
                    || !Blocks.SNOW.defaultBlockState().canSurvive(level, pos)) return;
            int height = old.getValue(LayeredBlock.LAYERS);
            if (height >= cap) return;
            next = old.setValue(LayeredBlock.LAYERS, Math.min(cap, height + 2));
        } else {
            if (!biome.shouldSnow(level, pos)) return;
            int height = old.is(Blocks.SNOW) ? LayerMath.fromVanillaSnowLayers(old.getValue(SnowLayerBlock.LAYERS)) : 0;
            int amount = Math.max(height, Math.min(cap, height + 2));
            next = snow.defaultBlockState().setValue(LayeredBlock.ANCHOR, Anchor.FLOOR)
                    .setValue(LayeredBlock.LAYERS, amount);
        }
        if (!next.canSurvive(level, pos)) return;
        Block.pushEntitiesUp(old, next, level, pos);
        level.setBlockAndUpdate(pos, next);
    }
}
