package io.github.brooswitminecraft.layeredsecondmod;

import io.github.brooswitminecraft.layeredslopes.LayeredMaterials;
import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.RegisterEvent;

/** A mod with a layered material of its own, made only from what docs/layer-api.md offers other mods. */
@Mod(SecondMod.MODID)
public final class SecondMod {
    public static final String MODID = "layeredsecondmod";

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);

    public static final DeferredBlock<Block> ASH_BLOCK =
            BLOCKS.registerSimpleBlock("ash_block", BlockBehaviour.Properties.ofFullCopy(Blocks.GRAVEL));
    public static final DeferredBlock<LayeredAshBlock> LAYERED_ASH = BLOCKS.registerBlock("layered_ash",
            LayeredAshBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.GRAVEL).noOcclusion());
    public static final DeferredBlock<LayeredAshSideBlock> LAYERED_ASH_SIDE = BLOCKS.registerBlock("layered_ash_side",
            properties -> new LayeredAshSideBlock(LAYERED_ASH, properties), BlockBehaviour.Properties.ofFullCopy(Blocks.GRAVEL).noOcclusion());

    static {
        ITEMS.registerSimpleBlockItem(ASH_BLOCK);
        ITEMS.registerSimpleBlockItem(LAYERED_ASH);
    }

    /** Whether {@link #lookUpTooEarly} ran, for the test about it. */
    static boolean lookedUpEarly;

    public SecondMod(IEventBus modBus) {
        // Before the registers below, so it runs after Layered Blocks' blocks and before this mod's.
        modBus.addListener(SecondMod::lookUpTooEarly);
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
    }

    /** Asks for a wall form before this mod's own blocks are registered, as a careless mod might. */
    private static void lookUpTooEarly(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            lookedUpEarly = LayeredMaterials.sideOf(LayeredSlopesMod.LAYERED_DIRT.get()).isPresent()
                    && !BuiltInRegistries.BLOCK.containsKey(LAYERED_ASH_SIDE.getId());
        }
    }
}
