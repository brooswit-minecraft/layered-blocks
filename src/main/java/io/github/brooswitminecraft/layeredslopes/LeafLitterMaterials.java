package io.github.brooswitminecraft.layeredslopes;

import java.util.Optional;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.registries.datamaps.DataMapType;

/**
 * Decay products, not ordinary material conversion. Mapping a living leaf here does not make it a
 * LayeredMaterials.fullBlockOf/formOf target. Mods/datapacks may add their own source and litter.
 */
public final class LeafLitterMaterials {
    public static final DataMapType<Block,LayeredBlock> LEAF_LITTER=DataMapType.builder(
        ResourceLocation.fromNamespaceAndPath(LayeredSlopesMod.MODID,"leaf_litter"),
        Registries.BLOCK,LayeredForm.BLOCK_CODEC).synced(LayeredForm.BLOCK_CODEC,false).build();

    private LeafLitterMaterials() {}

    public static Optional<LayeredBlock> litterOf(BlockState leaves) {
        return Optional.ofNullable(leaves.getBlockHolder().getData(LEAF_LITTER));
    }
}
