package io.github.brooswitminecraft.layeredslopes.mixin;

import java.util.Optional;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import io.github.brooswitminecraft.layeredslopes.LayeredSlimeBlock;

/**
 * Vanilla takes friction from the block half a block below the feet. On a slime layer thinner than
 * that it would be the friction of whatever the slime lies on, so slime wouldn't be slippery. Changes
 * the answer only for an entity that is standing on layered slime.
 */
@Mixin(Entity.class)
abstract class EntitySlimeFrictionMixin {
    @Inject(method = "getBlockPosBelowThatAffectsMyMovement", at = @At("HEAD"), cancellable = true)
    private void layeredslopes$standOnSlimeLayer(CallbackInfoReturnable<BlockPos> callback) {
        Entity self = (Entity) (Object) this;
        Optional<BlockPos> support = self.mainSupportingBlockPos;
        if (support.isPresent() && self.level().getBlockState(support.get()).getBlock() instanceof LayeredSlimeBlock) {
            callback.setReturnValue(support.get());
        }
    }
}
