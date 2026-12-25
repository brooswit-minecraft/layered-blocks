package io.github.brooswitminecraft.layeredsecondmod;

import java.util.function.Supplier;

import com.mojang.serialization.MapCodec;

import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSideBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Ash on a wall, with the same reactions as {@link LayeredAshBlock}. */
public final class LayeredAshSideBlock extends LayeredSideBlock {
    public static final MapCodec<LayeredAshSideBlock> CODEC = sideCodec(LayeredAshSideBlock::new);

    public LayeredAshSideBlock(Supplier<? extends LayeredBlock> material, Properties properties) {
        super(material, properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        LayeredAshBlock.reactToPlacing(level, pos, state);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock, BlockPos neighborPos,
            boolean movedByPiston) {
        super.neighborChanged(state, level, pos, neighborBlock, neighborPos, movedByPiston);
        LayeredAshBlock.reactToNeighbor(level, pos, state);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        super.onRemove(state, level, pos, newState, movedByPiston);
        LayeredAshBlock.refuse(level, pos, state);
    }
}
