package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

/** Retains vanilla glowstone's dust/fortune table and Silk Touch layer conservation. */
public final class LayeredGlowstoneBlock extends GravityLayeredBlock {
    public static final MapCodec<LayeredGlowstoneBlock> CODEC=simpleCodec(LayeredGlowstoneBlock::new);
    public LayeredGlowstoneBlock(Properties properties) { super(properties); }
    @Override protected MapCodec<? extends Block> codec(){return CODEC;}
    public static int emission(BlockState state) { return (15*state.getValue(LAYERS)+15)/16; }
    @Override protected List<ItemStack> getDrops(BlockState state,LootParams.Builder params) {
        if(LayeredSculkBlock.silk(params.getLevel(),params.getOptionalParameter(LootContextParams.TOOL)))return super.getDrops(state,params);
        int layers=state.getValue(LAYERS);List<ItemStack> result=new ArrayList<>();
        // Vanilla table handles Fortune's 4-dust cap and explosion decay. Round fractions stochastically,
        // so harvesting sixteen one-layer blocks doesn't multiply a full block's dust yield.
        for(ItemStack drop:Blocks.GLOWSTONE.defaultBlockState().getDrops(params)) {
            int scaled=drop.getCount()*layers,count=scaled/16;
            if(params.getLevel().random.nextInt(16)<scaled%16)count++;
            if(count>0)result.add(drop.copyWithCount(count));
        }
        return result;
    }
}
