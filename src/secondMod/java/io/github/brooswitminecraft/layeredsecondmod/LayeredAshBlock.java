package io.github.brooswitminecraft.layeredsecondmod;

import javax.annotation.Nullable;

import com.mojang.serialization.MapCodec;

import io.github.brooswitminecraft.layeredslopes.GravityLayeredBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Ash that can be told to refuse every change at one place, like a block that another mod protects. */
public final class LayeredAshBlock extends GravityLayeredBlock {
    public static final MapCodec<LayeredAshBlock> CODEC = simpleCodec(LayeredAshBlock::new);

    @Nullable
    static BlockPos refusesAt;

    public LayeredAshBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        super.onRemove(state, level, pos, newState, movedByPiston);
        if (pos.equals(refusesAt)) {
            refusesAt = null;
            level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            refusesAt = pos.immutable();
        }
    }
}
