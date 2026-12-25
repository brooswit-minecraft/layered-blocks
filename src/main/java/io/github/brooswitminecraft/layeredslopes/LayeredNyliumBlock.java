package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.NetherFeatures;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.lighting.LightEngine;

/** A nylium layer retains its material on exposure, decays to matching layered netherrack under cover. */
public final class LayeredNyliumBlock extends GravityLayeredBlock implements BonemealableBlock {
    public static final MapCodec<LayeredNyliumBlock> CODEC=simpleCodec(LayeredNyliumBlock::new);
    public LayeredNyliumBlock(Properties properties) { super(properties); }
    @Override protected MapCodec<? extends Block> codec() { return CODEC; }
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        Direction face=state.getValue(ANCHOR)==Anchor.FLOOR?Direction.UP:Direction.DOWN;
        BlockPos neighbor=pos.relative(face);BlockState cover=level.getBlockState(neighbor);
        if(LightEngine.getLightBlockInto(level,state,pos,cover,neighbor,face,cover.getLightBlock(level,neighbor))>=level.getMaxLightLevel())
            level.setBlockAndUpdate(pos,LayeredSlopesMod.LAYERED_NETHERRACK.get().defaultBlockState().setValue(ANCHOR,state.getValue(ANCHOR)).setValue(LAYERS,state.getValue(LAYERS)));
    }
    @Override public boolean isValidBonemealTarget(LevelReader level,BlockPos pos,BlockState state) {
        // Vanilla plants occupy the whole cell above their support; no floating vegetation on partial or inverted layers.
        return state.getValue(ANCHOR)==Anchor.FLOOR&&state.getValue(LAYERS)==LayerMath.MAX_LAYERS&&level.getBlockState(pos.above()).isAir();
    }
    @Override public boolean isBonemealSuccess(Level level,RandomSource random,BlockPos pos,BlockState state) { return true; }
    @Override public void performBonemeal(ServerLevel level,RandomSource random,BlockPos pos,BlockState state) {
        if(!isValidBonemealTarget(level,pos,state))return;
        Registry<ConfiguredFeature<?,?>> registry=level.registryAccess().registryOrThrow(Registries.CONFIGURED_FEATURE);
        var generator=level.getChunkSource().getGenerator();BlockPos above=pos.above();
        if(state.is(LayeredSlopesMod.LAYERED_CRIMSON_NYLIUM.get())) {
            registry.getHolder(NetherFeatures.CRIMSON_FOREST_VEGETATION_BONEMEAL).ifPresent(feature->feature.value().place(level,generator,random,above));
            return;
        }
        registry.getHolder(NetherFeatures.WARPED_FOREST_VEGETATION_BONEMEAL).ifPresent(feature->feature.value().place(level,generator,random,above));
        registry.getHolder(NetherFeatures.NETHER_SPROUTS_BONEMEAL).ifPresent(feature->feature.value().place(level,generator,random,above));
        if(random.nextInt(8)==0)registry.getHolder(NetherFeatures.TWISTING_VINES_BONEMEAL).ifPresent(feature->feature.value().place(level,generator,random,above));
    }
    @Override protected List<ItemStack> getDrops(BlockState state,LootParams.Builder params) {
        if(LayeredSculkBlock.silk(params.getLevel(),params.getOptionalParameter(LootContextParams.TOOL)))return super.getDrops(state,params);
        return List.of(new ItemStack(LayeredSlopesMod.LAYERED_NETHERRACK.get(),state.getValue(LAYERS)));
    }
    @Override public Type getType(){return Type.NEIGHBOR_SPREADER;}
}
