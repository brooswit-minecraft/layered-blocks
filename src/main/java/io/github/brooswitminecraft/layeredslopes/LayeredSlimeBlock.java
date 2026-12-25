package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Slime as layers. The surface is slime at any thickness: slippery, and slow to walk on. Bounce and
 * the fall it softens grow with the slime there is, and sixteen layers behave like a vanilla slime
 * block ({@link LayerMath#slimeBounce}, {@link LayerMath#slimeFallDamage}). All of it belongs to the
 * top of the slime, for floor and ceiling layers alike; hitting a ceiling layer from below is an
 * ordinary bump, as with vanilla slime.
 *
 * <p>Vanilla looks up the block an entity stands on a little below its feet, which for a thin layer is
 * the block underneath. {@link #collisionExtendsVertically} corrects that for landing and walking, and
 * {@code EntitySlimeFrictionMixin} for friction.
 */
public final class LayeredSlimeBlock extends GravityLayeredBlock {
    public static final MapCodec<LayeredSlimeBlock> CODEC = simpleCodec(LayeredSlimeBlock::new);

    public LayeredSlimeBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    public boolean collisionExtendsVertically(BlockState state, BlockGetter level, BlockPos pos, Entity entity) {
        return true;
    }

    @Override
    public void fallOn(Level level, BlockState state, BlockPos pos, Entity entity, float fallDistance) {
        if (entity.isSuppressingBounce()) {
            super.fallOn(level, state, pos, entity, fallDistance);
        } else {
            entity.causeFallDamage(fallDistance, LayerMath.slimeFallDamage(state.getValue(LAYERS)),
                    level.damageSources().fall());
        }
    }

    @Override
    public void updateEntityAfterFallOn(BlockGetter level, Entity entity) {
        if (landedOn(this, level, entity) && !entity.isSuppressingBounce()) {
            bounce(entity, level.getBlockState(entity.getOnPos()).getValue(LAYERS));
        } else {
            super.updateEntityAfterFallOn(level, entity);
        }
    }

    /** Same as vanilla slime. */
    @Override
    public void stepOn(Level level, BlockPos pos, BlockState state, Entity entity) {
        slowDown(entity);
        super.stepOn(level, pos, state, entity);
    }

    /**
     * Whether an entity came down on top of {@code slime}. The game also calls
     * {@link #updateEntityAfterFallOn} when an entity bumps its head: a small one still has its feet in the
     * open part of the cell that a ceiling layer hangs in. Only a landing on top bounces.
     */
    static boolean landedOn(Block slime, BlockGetter level, Entity entity) {
        return entity.onGround() && entity.getDeltaMovement().y < 0 && level.getBlockState(entity.getOnPos()).is(slime);
    }

    static void bounce(Entity entity, int layers) {
        Vec3 movement = entity.getDeltaMovement();
        double share = LayerMath.slimeBounce(layers) * (entity instanceof LivingEntity ? 1.0 : 0.8);
        entity.setDeltaMovement(movement.x, -movement.y * share, movement.z);
    }

    static void slowDown(Entity entity) {
        double vertical = Math.abs(entity.getDeltaMovement().y);
        if (vertical < 0.1 && !entity.isSteppingCarefully()) {
            double share = 0.4 + vertical * 0.2;
            entity.setDeltaMovement(entity.getDeltaMovement().multiply(share, 1.0, share));
        }
    }
}
