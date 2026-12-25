package io.github.brooswitminecraft.layeredslopes;

import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.common.util.TriState;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GrassColor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Only compiled with -PclientAcceptance, never part of a normal release. Separate test JVM from
 * {@link AcceptanceServer}; proves two things a server-only GameTest cannot: the real client
 * actually classloads with Layered Slopes (reaching "joined the game" at all is that proof), and
 * {@link ClientEvents}' grass-tint color handler actually fires at render time against a real
 * block/level/pos rather than falling back to the no-level default branch.
 */
@EventBusSubscriber(modid = LayeredSlopesMod.MODID, value = Dist.CLIENT)
public final class AcceptanceClient {
    private static int ticks;

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        ticks++;
        if (ticks == 45) { mc.options.hideGui = true; mc.getToasts().clear(); }
        // Give chunks/biomes time to load around the player before sampling the tint.
        if (ticks != 60) return;
        try {
            var pos = new BlockPos(2, 100, 0);
            var state = mc.level.getBlockState(pos);
            if (state.getBlock() != LayeredSlopesMod.LAYERED_GRASS.get()) {
                throw new IllegalStateException(
                        "LAYERED_GRASS never resolved client-side at the prepared position: " + state);
            }
            int color = mc.getBlockColors().getColor(state, mc.level, pos, 0);
            int defaultColor = GrassColor.getDefaultColor();
            if (color == defaultColor) {
                throw new IllegalStateException(
                        "grass tint handler returned the no-level default color (0x"
                                + Integer.toHexString(defaultColor) + ") instead of a real biome color");
            }
            int green = (color >> 8) & 0xFF, red = (color >> 16) & 0xFF, blue = color & 0xFF;
            if (green <= red && green <= blue) {
                throw new IllegalStateException(
                        "resolved tint is not green-dominant, unlikely to be a real grass color: 0x"
                                + Integer.toHexString(color));
            }
            var dirtState = mc.level.getBlockState(new BlockPos(0, 100, 0));
            if (dirtState.getBlock() != LayeredSlopesMod.LAYERED_DIRT.get()) {
                throw new IllegalStateException(
                        "LAYERED_DIRT never resolved client-side at the prepared position: " + dirtState);
            }
            var stoneState = mc.level.getBlockState(new BlockPos(4, 100, 0));
            if (stoneState.getBlock() != LayeredSlopesMod.LAYERED_STONE.get()) {
                throw new IllegalStateException(
                        "LAYERED_STONE never resolved client-side at the prepared position: " + stoneState);
            }
            verifySlopeLighting(mc);
            // Test-only screenshot of the real rendered fixture, not a mockup.
            try (var screenshot = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                screenshot.writeToFile(Path.of("client-acceptance-slopes.png"));
            }
            Files.writeString(Path.of("client-acceptance-result.json"),
                    "{\"passed\":true,\"client_classloading\":true,\"grass_tint_rendered\":true,\"continuous_slope_lighting\":true,"
                            + "\"tint_color\":\"0x" + Integer.toHexString(color) + "\"}");
            LayeredSlopesMod.LOGGER.info("LAYERED_ACCEPTANCE_PASS color=0x{}", Integer.toHexString(color));
            mc.stop();
        } catch (Exception failure) {
            LayeredSlopesMod.LOGGER.error("LAYERED_ACCEPTANCE_FAIL", failure);
            try {
                Files.writeString(Path.of("client-acceptance-failure.txt"), failure.toString());
            } catch (Exception ignored) {
                // best-effort evidence only
            }
            mc.stop();
        }
    }
    private record Point(int x, int y, int z) {}
    private record Light(int color, int normal) {}

    private static Map<Point, Light> actualCap(Minecraft mc, BlockPos pos) {
        var state = mc.level.getBlockState(pos);
        if (state.getBlock() != LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()) {
            throw new IllegalStateException("Missing real snow slope at " + pos + ": " + state);
        }
        var model = mc.getBlockRenderer().getBlockModel(state);
        var data = model.getModelData(mc.level,pos,state,ModelData.EMPTY);
        if (model.useAmbientOcclusion(state,data,null) != TriState.FALSE) {
            throw new IllegalStateException("Sloped cap path still uses rectangular ambient occlusion");
        }
        var quads = model.getQuads(state,Direction.UP,RandomSource.create(1),data,null);
        if (quads.size() != 8) throw new IllegalStateException("Expected 8 real cap triangles, got "+quads.size());
        Map<Point, Light> samples = new HashMap<>();
        for (var quad : quads) {
            if (quad.hasAmbientOcclusion()) throw new IllegalStateException("Cap triangle uses rectangular AO");
            int[] vertices = quad.getVertices();
            for (int i=0;i<4;i++) {
                int offset = i*IQuadTransformer.STRIDE;
                int p = offset+IQuadTransformer.POSITION;
                Point point = new Point(Math.round((pos.getX()+Float.intBitsToFloat(vertices[p]))*10000),
                        Math.round((pos.getY()+Float.intBitsToFloat(vertices[p+1]))*10000),
                        Math.round((pos.getZ()+Float.intBitsToFloat(vertices[p+2]))*10000));
                Light light = new Light(vertices[offset+IQuadTransformer.COLOR],vertices[offset+IQuadTransformer.NORMAL]);
                Light previous = samples.putIfAbsent(point,light);
                if (previous != null && !previous.equals(light)) {
                    throw new IllegalStateException("Triangle fan emits incompatible lighting at "+point);
                }
            }
        }
        if (samples.size() != 9) throw new IllegalStateException("Expected one center and eight perimeter vertices");
        return samples;
    }

    private static void verifySlopeLighting(Minecraft mc) {
        Map<Point,Light> left = actualCap(mc,new BlockPos(8,100,0));
        Map<Point,Light> right = actualCap(mc,new BlockPos(9,100,0));
        int shared=0;
        for (var entry : left.entrySet()) {
            Light opposite = right.get(entry.getKey());
            if (opposite == null) continue;
            if (!opposite.equals(entry.getValue())) {
                throw new IllegalStateException("Adjacent slopes disagree at world vertex "+entry.getKey());
            }
            shared++;
        }
        if (shared != 3) throw new IllegalStateException("Expected three shared edge lighting samples, got "+shared);
        LayeredSlopesMod.LOGGER.info("LAYERED_SLOPE_LIGHTING_PASS sharedPoints={}",shared);
    }
}
