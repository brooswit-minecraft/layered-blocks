package io.github.brooswitminecraft.layeredsecondmod;

import javax.annotation.Nullable;

import com.mojang.serialization.MapCodec;

import io.github.brooswitminecraft.layeredslopes.GravityLayeredBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Ash that can be told how to react to changes, like a block that another mod protects or rewrites. */
public final class LayeredAshBlock extends GravityLayeredBlock {
    public static final MapCodec<LayeredAshBlock> CODEC = simpleCodec(LayeredAshBlock::new);

    @Nullable
    static BlockPos refusesAt;

    /** Runs when ash is placed (also one stack over another), with what is there now. */
    @Nullable
    static Reaction placed;

    /** Runs when a block right beside ash changes, with the ash itself. */
    @Nullable
    static Reaction besideChanged;

    interface Reaction {
        void run(Level level, BlockPos pos, BlockState state);
    }

    public LayeredAshBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        Reaction reaction = placed;
        if (reaction != null) {
            placed = null;
            reaction.run(level, pos, state);
            placed = reaction;
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock, BlockPos neighborPos,
            boolean movedByPiston) {
        super.neighborChanged(state, level, pos, neighborBlock, neighborPos, movedByPiston);
        if (besideChanged != null) {
            besideChanged.run(level, pos, state);
        }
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
