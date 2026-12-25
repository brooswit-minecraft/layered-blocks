package io.github.brooswitminecraft.layeredslopes;

import java.util.function.Supplier;

import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Slime on a wall. As with a vanilla slime block, only its top edge bounces, slows and slides; running
 * into its side does nothing special. That edge has a whole block of slime under it however thin the
 * layers are, so it softens a fall completely, like sixteen layers on the floor.
 */
public final class LayeredSlimeSideBlock extends LayeredSideBlock {
    public static final MapCodec<LayeredSlimeSideBlock> CODEC = sideCodec(LayeredSlimeSideBlock::new);

    public LayeredSlimeSideBlock(Supplier<? extends LayeredBlock> material, Properties properties) {
        super(material, properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    public void fallOn(Level level, BlockState state, BlockPos pos, Entity entity, float fallDistance) {
        if (entity.isSuppressingBounce()) {
            super.fallOn(level, state, pos, entity, fallDistance);
        } else {
            entity.causeFallDamage(fallDistance, LayerMath.slimeFallDamage(LayerMath.MAX_LAYERS),
                    level.damageSources().fall());
        }
    }

    @Override
    public void updateEntityAfterFallOn(BlockGetter level, Entity entity) {
        if (LayeredSlimeBlock.landedOn(this, level, entity) && !entity.isSuppressingBounce()) {
            LayeredSlimeBlock.bounce(entity, LayerMath.MAX_LAYERS);
        } else {
            super.updateEntityAfterFallOn(level, entity);
        }
    }

    @Override
    public void stepOn(Level level, BlockPos pos, BlockState state, Entity entity) {
        LayeredSlimeBlock.slowDown(entity);
        super.stepOn(level, pos, state, entity);
    }
}
