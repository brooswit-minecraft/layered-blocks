package io.github.brooswitminecraft.layeredslopes.slanted;

import java.util.Map;

import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;

import io.github.brooswitminecraft.layeredslopes.LayerMath;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;

/**
 * MINECRAFT-625: wraps the baked model of EVERY {@link BlockState} of EVERY registered {@link
 * LayeredBlock} (walking the live block registry, not a fixed list, so this automatically covers
 * every material -- native dirt/grass included -- with no per-material registration step) in
 * {@link SlantedLayeredBakedModel}, so each one can redraw its cap/side faces from shared corner
 * heights once {@link SlantedSlopesConfig#isEnabled()}. This never adds, removes, or renames a
 * model/blockstate JSON on disk -- it only swaps which {@code BakedModel} INSTANCE the existing
 * baked model location maps to at runtime, entirely client-side.
 */
@EventBusSubscriber(modid = LayeredSlopesMod.MODID, value = Dist.CLIENT)
public final class SlantedLayeredClientEvents {
    private SlantedLayeredClientEvents() {}

    @SubscribeEvent
    public static void modifyBakingResult(ModelEvent.ModifyBakingResult event) {
        Map<ModelResourceLocation, BakedModel> models = event.getModels();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (!(block instanceof LayeredBlock)) {
                continue;
            }
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                ModelResourceLocation key = BlockModelShaper.stateToModelLocation(state);
                BakedModel existing = models.get(key);
                if (existing != null && !(existing instanceof SlantedLayeredBakedModel)) {
                    BakedModel nearlyFull = state.getValue(LayeredBlock.LAYERS) < LayerMath.MAX_LAYERS ? null
                            : models.get(BlockModelShaper.stateToModelLocation(
                                    state.setValue(LayeredBlock.LAYERS, LayerMath.MAX_LAYERS - 1)));
                    models.put(key, new SlantedLayeredBakedModel(existing, nearlyFull));
                }
            }
        }
    }
}
