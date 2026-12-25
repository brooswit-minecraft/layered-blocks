package io.github.brooswitminecraft.layeredslopes;

import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;

import javax.annotation.Nullable;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapType;

/**
 * Which ordinary block and which layered block are the same material. The pairs are data, not code:
 * the block data map {@code layeredslopes:layered_form}. A mod adds its own by shipping
 * {@code data/layeredslopes/data_maps/block/layered_form.json} with only its own entries; NeoForge
 * merges the files of every mod and data pack. Nothing in this mod lists material names in Java for it.
 *
 * <p>Being listed says only that the two are one material. It never converts anything by itself:
 * a caller decides which blocks in a world it may touch.
 *
 * <p>Data maps are loaded with the world's data and sent to clients, so these methods find nothing
 * before a world is open (for example during mod setup).
 */
public final class LayeredMaterials {
    public static final DataMapType<Block, LayeredForm> LAYERED_FORM = DataMapType.builder(
                    ResourceLocation.fromNamespaceAndPath(LayeredSlopesMod.MODID, "layered_form"),
                    Registries.BLOCK, LayeredForm.CODEC)
            // Not mandatory: a client that doesn't know the map may still join.
            .synced(LayeredForm.CODEC, false)
            .build();

    /** Filled on first use, but not before every mod's blocks are registered. */
    @Nullable
    private static volatile Map<LayeredBlock, LayeredSideBlock> sides;
    private static volatile boolean blocksRegistered;

    private LayeredMaterials() {}

    /** The game sends this once all registration is over. */
    static void onCommonSetup(FMLCommonSetupEvent event) {
        blocksRegistered = true;
    }

    /**
     * The layered material in {@code state} and how many layers of it: a layered block's own count on the
     * floor, the ceiling or a wall, or the amount an ordinary block is worth. Empty for air and for every
     * block without a layered form.
     */
    public static Optional<LayeredForm> formOf(BlockState state) {
        if (state.getBlock() instanceof LayeredBlock layered) {
            return Optional.of(new LayeredForm(layered, state.getValue(LayeredBlock.LAYERS)));
        }
        if (state.getBlock() instanceof LayeredSideBlock side) {
            return Optional.of(new LayeredForm(side.material(), state.getValue(LayeredSideBlock.LAYERS)));
        }
        return Optional.ofNullable(state.getBlockHolder().getData(LAYERED_FORM));
    }

    /**
     * The block that holds {@code layered}'s material on walls. Any mod gives a material one by registering
     * a {@link LayeredSideBlock} for it; if several did, this is the one registered first. Empty if the
     * material only lies on floors and hangs from ceilings. While mods still register their blocks this
     * finds only the ones registered so far, and remembers nothing.
     */
    public static Optional<LayeredSideBlock> sideOf(LayeredBlock layered) {
        Map<LayeredBlock, LayeredSideBlock> known = sides;
        if (known == null) {
            boolean complete = blocksRegistered;
            known = new IdentityHashMap<>();
            for (Block block : BuiltInRegistries.BLOCK) {
                if (block instanceof LayeredSideBlock side) {
                    known.putIfAbsent(side.material(), side);
                }
            }
            if (complete) {
                sides = known;
            }
        }
        return Optional.ofNullable(known.get(layered));
    }

    /**
     * The ordinary block made of the same material as {@code layered}. If data names several, the one
     * registered first. Empty if there is none, as for a material that only exists as layers.
     */
    public static Optional<Block> fullBlockOf(LayeredBlock layered) {
        return BuiltInRegistries.BLOCK.getDataMap(LAYERED_FORM).entrySet().stream()
                .filter(entry -> entry.getValue().block() == layered)
                .map(entry -> BuiltInRegistries.BLOCK.getOrThrow(entry.getKey()))
                .min(Comparator.comparingInt((Block block) -> BuiltInRegistries.BLOCK.getId(block)));
    }
}
