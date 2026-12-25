package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;

/** Creative decorative layers only: no support gravity, no drops, vanilla unbreakable hardness. */
public final class LayeredBedrockBlock extends LayeredBlock {
    public static final MapCodec<LayeredBedrockBlock> CODEC=simpleCodec(LayeredBedrockBlock::new);
    public LayeredBedrockBlock(Properties properties) { super(properties); }
    @Override protected MapCodec<? extends Block> codec(){return CODEC;}
    @Override protected List<ItemStack> getDrops(BlockState state,LootParams.Builder params){return List.of();}
}
