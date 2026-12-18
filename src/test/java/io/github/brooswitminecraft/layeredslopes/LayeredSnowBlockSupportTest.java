package io.github.brooswitminecraft.layeredslopes;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;

import org.junit.jupiter.api.Test;

import io.github.brooswitminecraft.layeredslopes.slanted.VanillaRegistryBootstrap;

/**
 * MINECRAFT-635 (self-review, comment 58578): no-boot coverage for {@link
 * LayeredSnowBlock#survivesOn}'s branches that don't depend on data-pack tag content.
 *
 * <p>{@code BlockTags.SNOW_LAYER_CANNOT_SURVIVE_ON}/{@code SNOW_LAYER_CAN_SURVIVE_ON} are loaded
 * from real data-pack JSON ({@code data/minecraft/tags/block/snow_layer_*.json}) by a server's
 * actual tag-reload machinery -- {@link VanillaRegistryBootstrap#ensure} only runs vanilla's
 * static {@code Bootstrap.bootStrap()} (populates {@code Blocks}/{@code Items}/registries), which
 * does NOT load that tag data. Confirmed empirically: querying either tag here reads back empty.
 * So this test covers only the face-full and no-support branches (real vanilla block/collision
 * properties, no tag lookup involved); the actual tagged-rejection behavior (migrated snow on
 * {@code minecraft:ice} must break, matching vanilla, where this class's old plain "is it air"
 * check would have wrongly left it standing) is proven by {@code
 * VanillaSnowConversionGameTests#migratedSnowBreaksOnATaggedInvalidSupport} instead, since that
 * needs a real loaded server's tag data -- not expressible no-boot.
 */
class LayeredSnowBlockSupportTest {
    @Test
    void faceFullBlockSupports() {
        VanillaRegistryBootstrap.ensure();
        assertTrue(LayeredSnowBlock.survivesOn(Blocks.STONE.defaultBlockState(), EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
    }

    @Test
    void airDoesNotSupport() {
        VanillaRegistryBootstrap.ensure();
        assertFalse(LayeredSnowBlock.survivesOn(Blocks.AIR.defaultBlockState(), EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
    }
}
