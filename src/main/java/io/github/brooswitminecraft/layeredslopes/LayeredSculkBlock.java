package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.MapCodec;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SculkBehaviour;
import net.minecraft.world.level.block.SculkSpreader;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import org.jetbrains.annotations.Nullable;

/** Sculk remains a charge-carrying substrate; only its physical cell height is layered. */
public final class LayeredSculkBlock extends GravityLayeredBlock implements SculkBehaviour {
    public static final MapCodec<LayeredSculkBlock> CODEC=simpleCodec(LayeredSculkBlock::new);
    public LayeredSculkBlock(Properties properties) { super(properties); }
    @Override protected MapCodec<? extends Block> codec() { return CODEC; }
    @Override public boolean canChangeBlockStateOnSpread() { return false; }
    @Override public int attemptUseCharge(SculkSpreader.ChargeCursor cursor, LevelAccessor level, BlockPos root,
            RandomSource random,SculkSpreader spreader,boolean convert) {
        // Reuse real vanilla sculk charge decay and sensor/shrieker growth logic, not a new spreader.
        // A floor partial cannot support a vanilla growth at the next whole-cell boundary.
        BlockState state=level.getBlockState(cursor.getPos());
        if(state.is(this)&&state.getValue(ANCHOR)==Anchor.FLOOR&&state.getValue(LAYERS)<LayerMath.MAX_LAYERS) {
            if(cursor.getCharge()!=0&&random.nextInt(spreader.chargeDecayRate())==0&&random.nextInt(spreader.additionalDecayRate())==0) {
                boolean near=cursor.getPos().closerThan(root,spreader.noGrowthRadius());
                double d=Math.sqrt(cursor.getPos().distSqr(root))-spreader.noGrowthRadius();
                double max=24-spreader.noGrowthRadius();
                int penalty=near?1:Math.max(1,(int)(cursor.getCharge()*Math.min(1,d*d/(max*max))*.5));
                return Math.max(0,cursor.getCharge()-penalty);
            }
            return cursor.getCharge();
        }
        return ((SculkBehaviour)Blocks.SCULK).attemptUseCharge(cursor,level,root,random,spreader,convert);
    }
    static boolean silk(LevelAccessor level,@Nullable ItemStack tool) {
        return tool!=null&&tool.getEnchantmentLevel(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH))>0;
    }
    @Override protected List<ItemStack> getDrops(BlockState state,LootParams.Builder params) {
        return silk(params.getLevel(),params.getOptionalParameter(LootContextParams.TOOL))?super.getDrops(state,params):List.of();
    }
    @Override public int getExpDrop(BlockState state,LevelAccessor level,BlockPos pos,@Nullable BlockEntity blockEntity,@Nullable Entity breaker,ItemStack tool) {
        // One XP per complete vanilla block on average; splitting into 16 items cannot multiply XP.
        if(silk(level,tool))return 0;
        return level.getRandom().nextInt(LayerMath.MAX_LAYERS)<state.getValue(LAYERS)?1:0;
    }
}
