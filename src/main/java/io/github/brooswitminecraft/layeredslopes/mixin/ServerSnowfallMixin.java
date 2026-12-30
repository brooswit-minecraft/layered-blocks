package io.github.brooswitminecraft.layeredslopes.mixin;

import io.github.brooswitminecraft.layeredslopes.NaturalSnowfall;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Replace only the snow placement branch; vanilla freezing and precipitation callbacks remain intact. */
@Mixin(ServerLevel.class)
abstract class ServerSnowfallMixin {
    @Redirect(method = "tickPrecipitation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldSnow(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean layeredslopes$naturalSnow(Biome biome, LevelReader level, BlockPos pos) {
        NaturalSnowfall.accumulate((ServerLevel) level, biome, pos);
        return false;
    }
}
