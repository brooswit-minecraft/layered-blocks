package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.MapCodec;
import net.minecraft.world.level.block.Block;

/** A layer-only leaf pile: even sixteen layers are not a living canopy block. */
public final class LeafLitterBlock extends GravityLayeredBlock {
    public static final MapCodec<LeafLitterBlock> CODEC=simpleCodec(LeafLitterBlock::new);

    public LeafLitterBlock(Properties properties) { super(properties); }

    @Override
    protected MapCodec<? extends Block> codec() { return CODEC; }
}
