package io.github.brooswitminecraft.layeredslopes;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(LayeredSlopesMod.MODID)
@PrefixGameTestTemplate(false)
public final class NaturalSnowfallGameTests {
    private NaturalSnowfallGameTests() {}

    @GameTest(template = "snowfall_platform", timeoutTicks = 160)
    public static void fallingSnowAccumulatesCustomLayers(GameTestHelper helper) {
        var level = helper.getLevel();
        var rule = level.getGameRules().getRule(GameRules.RULE_SNOW_ACCUMULATION_HEIGHT);
        int previous = rule.get();
        float rain = level.getRainLevel(1);
        BlockPos pos = new BlockPos(6, 4, 6);
        BlockPos absolute = helper.absolutePos(pos);
        helper.setBiome(Biomes.SNOWY_PLAINS);
        helper.setBlock(pos.below(), Blocks.STONE);
        helper.setBlock(pos, Blocks.AIR);
        helper.setBlock(pos.above(), Blocks.AIR);
        // GameTest structures add an artificial barrier roof. Open just the tested natural
        // precipitation column, leaving the rest of the harness intact.
        BlockPos roof = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, absolute).below();
        if (roof.getY() > absolute.getY()) {
            helper.assertTrue(level.getBlockState(roof).is(Blocks.BARRIER), "unexpected roof over weather fixture");
            level.setBlockAndUpdate(roof, Blocks.AIR.defaultBlockState());
        }
        helper.assertTrue(level.canSeeSky(absolute), "weather fixture needs an open sky column");
        try {
            rule.set(3, level.getServer());
            level.setRainLevel(1);
            helper.assertTrue(level.isRaining(), "fixture must be raining");
            helper.assertTrue(level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, absolute).equals(absolute),
                    "fixture surface must be the snow target, got " + level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, absolute));
            helper.assertTrue(level.isAreaLoaded(absolute, 1), "fixture column must be loaded");
            helper.assertTrue(level.getBiome(absolute).is(Biomes.SNOWY_PLAINS), "fixture must have cold biome, got " + level.getBiome(absolute));
            helper.assertTrue(level.getBiome(absolute).value().shouldSnow(level, absolute),
                    "fixture must permit vanilla snow: block light " + level.getBrightness(LightLayer.BLOCK, absolute));
            level.tickPrecipitation(absolute);
            assertSnow(helper, pos, 2);
            level.tickPrecipitation(absolute);
            assertSnow(helper, pos, 4);
            level.tickPrecipitation(absolute);
            assertSnow(helper, pos, 6);
            level.tickPrecipitation(absolute);
            assertSnow(helper, pos, 6);
            helper.assertTrue(helper.getBlockState(pos.above()).isAir(), "cap must not create a second layer block");
            helper.setBlock(pos, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 2));
            level.tickPrecipitation(absolute);
            assertSnow(helper, pos, 6);
            helper.setBlock(pos, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3));
            level.tickPrecipitation(absolute);
            assertSnow(helper, pos, 6);
            helper.setBlock(pos, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 5));
            level.tickPrecipitation(absolute);
            assertSnow(helper, pos, 10);
            rule.set(8, level.getServer());
            helper.setBlock(pos, LayeredSlopesMod.LAYERED_SNOW_BLOCK.get().defaultBlockState()
                    .setValue(LayeredBlock.LAYERS, 14));
            level.tickPrecipitation(absolute);
            assertSnow(helper, pos, 16);
            level.tickPrecipitation(absolute);
            assertSnow(helper, pos, 16);
            helper.assertTrue(helper.getBlockState(pos.above()).isAir(), "full cap must not create a second layer block");
            helper.setBlock(pos, LayeredSlopesMod.LAYERED_SNOW_BLOCK.get().defaultBlockState()
                    .setValue(LayeredSnowBlock.MIGRATED, true).setValue(LayeredBlock.LAYERS, 2));
            level.tickPrecipitation(absolute);
            helper.assertTrue(helper.getBlockState(pos).getValue(LayeredSnowBlock.MIGRATED)
                    && helper.getBlockState(pos).getValue(LayeredBlock.LAYERS) == 4,
                    "weather must preserve migrated snow behavior");
            helper.setBlock(pos, Blocks.AIR);
            rule.set(0, level.getServer());
            level.tickPrecipitation(absolute);
            helper.assertTrue(helper.getBlockState(pos).isAir(), "zero gamerule must prevent snow");
            rule.set(3, level.getServer());
            helper.setBiome(Biomes.DESERT);
            level.tickPrecipitation(absolute);
            helper.assertTrue(helper.getBlockState(pos).isAir(), "warm biome must prevent snow");
            helper.assertTrue(level.getBiome(absolute).is(Biomes.DESERT), "fixture must have warm biome");
            helper.setBiome(Biomes.SNOWY_PLAINS);
            helper.setBlock(pos.below(), Blocks.PACKED_ICE);
            helper.assertTrue(!Blocks.SNOW.defaultBlockState().canSurvive(level, absolute), "fixture must reject snow support");
            level.tickPrecipitation(absolute);
            helper.assertTrue(helper.getBlockState(pos).isAir(), "unsupported snow must not be placed");
            helper.setBlock(pos.below(), Blocks.STONE);
            helper.setBlock(pos.east(), Blocks.GLOWSTONE);
        } finally {
            rule.set(previous, level.getServer());
            level.setRainLevel(rain);
        }
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(level.getBrightness(LightLayer.BLOCK, absolute) >= 10,
                        "waiting for actual nearby block light"))
                .thenExecute(() -> {
                    int currentRule = rule.get();
                    float currentRain = level.getRainLevel(1);
                    try {
                        rule.set(3, level.getServer());
                        level.setRainLevel(1);
                        level.tickPrecipitation(absolute);
                        helper.assertTrue(helper.getBlockState(pos).isAir(), "bright column must prevent snow");
                        helper.setBlock(pos, LayeredSlopesMod.LAYERED_SNOW_BLOCK.get().defaultBlockState()
                                .setValue(LayeredBlock.LAYERS, 2));
                        level.tickPrecipitation(absolute);
                        assertSnow(helper, pos, 2);
                    } finally {
                        rule.set(currentRule, level.getServer());
                        level.setRainLevel(currentRain);
                    }
                }).thenSucceed();
    }

    private static void assertSnow(GameTestHelper helper, BlockPos pos, int expected) {
        var state = helper.getBlockState(pos);
        helper.assertTrue(state.is(LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()), "Expected custom snow, got " + state);
        helper.assertTrue(state.getValue(LayeredBlock.ANCHOR) == Anchor.FLOOR
                && state.getValue(LayeredBlock.LAYERS) == expected
                && !state.getValue(LayeredSnowBlock.MIGRATED), "Wrong natural snow state: " + state);
    }
}
