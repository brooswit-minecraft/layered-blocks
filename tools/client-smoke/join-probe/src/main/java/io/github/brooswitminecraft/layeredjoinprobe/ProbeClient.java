package io.github.brooswitminecraft.layeredjoinprobe;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.model.data.ModelData;

import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;
import io.github.brooswitminecraft.layeredslopes.slanted.SlantedSlopesConfig;

/**
 * Client half of the join probe. Once the server's test cell has arrived, it records what this
 * client sees there: the synced {@code enableSlantedSlopes} value, the effective state its shape
 * and render paths read, the cell's client-side collision shape (what this client predicts
 * movement against) and the top of the cell's rendered geometry (the quads the chunk renderer
 * draws, from the block's real baked model and model data). Then it disconnects, reconnects to
 * the same server and records the same again, writes {@code joinprobe-client.json} and quits.
 *
 * <p>If the server disconnects it instead (the disconnect screen appears without this probe
 * having asked for it), it records that it was refused, with every text on that screen, and
 * quits; join_check.py decides whether a refusal was expected.
 */
@EventBusSubscriber(modid = LayeredJoinProbe.MODID, value = Dist.CLIENT)
public final class ProbeClient {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int JOINS = 2;
    private static final int SETTLE_TICKS = 40;
    private static final int READY_TIMEOUT_TICKS = 1200;
    private static final int RECONNECT_AFTER_TICKS = 60;
    private static final int RECONNECT_TIMEOUT_TICKS = 1800;
    private static final Direction[] SIDES = {null, Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH,
            Direction.WEST, Direction.EAST};

    private static final List<String> samples = new ArrayList<>();
    private static int ticksInWorld;
    private static int readyTicks;
    private static int ticksOut;
    private static boolean reconnecting;
    private static boolean finished;

    private ProbeClient() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (finished) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        try {
            if (mc.player == null || mc.level == null) {
                ticksInWorld = 0;
                readyTicks = 0;
                if (mc.screen instanceof DisconnectedScreen screen && (!reconnecting || ticksOut > RECONNECT_AFTER_TICKS)) {
                    finished = true;
                    List<String> texts = screenTexts(screen);
                    LOGGER.info("LAYERED_JOIN_PROBE_CLIENT refused at join {}: {}", samples.size() + 1, texts);
                    writeReport(true, samples.size() + 1, texts);
                    mc.stop();
                    return;
                }
                if (reconnecting) {
                    ticksOut++;
                    if (ticksOut == RECONNECT_AFTER_TICKS) {
                        LOGGER.info("LAYERED_JOIN_PROBE_CLIENT reconnecting");
                        ServerData server = new ServerData("joinprobe", LayeredJoinProbe.ADDRESS, ServerData.Type.OTHER);
                        ConnectScreen.startConnecting(new TitleScreen(), mc,
                                ServerAddress.parseString(LayeredJoinProbe.ADDRESS), server, false, null);
                    } else if (ticksOut > RECONNECT_TIMEOUT_TICKS) {
                        throw new IllegalStateException("reconnect to the server never completed");
                    }
                }
                return;
            }
            reconnecting = false;
            ticksOut = 0;
            if (++ticksInWorld > READY_TIMEOUT_TICKS) {
                throw new IllegalStateException("the server's test cell never arrived on the client: "
                        + mc.level.getBlockState(LayeredJoinProbe.CELL));
            }
            BlockState state = mc.level.getBlockState(LayeredJoinProbe.CELL);
            boolean ready = state.getBlock() == LayeredSlopesMod.LAYERED_DIRT.get()
                    && mc.level.getBlockState(LayeredJoinProbe.CELL.east()).getBlock() == Blocks.STONE;
            if (!ready || ++readyTicks < SETTLE_TICKS) {
                return;
            }
            samples.add(sample(mc, state, samples.size() + 1));
            if (samples.size() < JOINS) {
                reconnecting = true;
                ticksOut = 0;
                LOGGER.info("LAYERED_JOIN_PROBE_CLIENT disconnecting");
                mc.getConnection().getConnection().disconnect(Component.literal("join probe: reconnect check"));
                return;
            }
            finished = true;
            writeReport(false, samples.size(), List.of());
            LOGGER.info("LAYERED_JOIN_PROBE_CLIENT_DONE");
            mc.stop();
        } catch (Throwable failure) {
            finished = true;
            LOGGER.error("LAYERED_JOIN_PROBE_CLIENT_FAIL", failure);
            try {
                Files.writeString(Path.of("joinprobe-client-failure.txt"), failure.toString());
            } catch (Exception ignored) {
                // best-effort evidence only
            }
            mc.stop();
        }
    }

    private static void writeReport(boolean refused, int join, List<String> texts) throws java.io.IOException {
        List<String> quoted = new ArrayList<>();
        for (String text : texts) {
            quoted.add(LayeredJoinProbe.quote(text));
        }
        Files.writeString(Path.of("joinprobe-client.json"), "{\"refused\":" + refused + ",\"join\":" + join
                + ",\"texts\":[" + String.join(",", quoted) + "],\"samples\":[" + String.join(",", samples) + "]}");
    }

    /**
     * Every text the disconnect screen shows: its title, its widgets' messages (the reason is a
     * text widget) and, in case a widget hides it, any {@link Component} the screen holds directly
     * or inside a record such as the disconnection details. Read by field type, so no field names.
     */
    private static List<String> screenTexts(Screen screen) {
        List<String> texts = new ArrayList<>();
        texts.add(screen.getTitle().getString());
        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget widget) {
                texts.add(widget.getMessage().getString());
            }
        }
        for (Class<?> type = screen.getClass(); type != null && type != Screen.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(screen);
                    if (value instanceof Component component) {
                        texts.add(component.getString());
                    } else if (value != null && value.getClass().isRecord()) {
                        for (RecordComponent part : value.getClass().getRecordComponents()) {
                            Object partValue = part.getAccessor().invoke(value);
                            if (partValue instanceof Component component) {
                                texts.add(component.getString());
                            }
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // best-effort: the widgets above usually carry the reason already
                }
            }
        }
        return texts;
    }

    private static String sample(Minecraft mc, BlockState state, int join) {
        boolean enabled = SlantedSlopesConfig.isEnabled();
        String configured;
        try {
            configured = String.valueOf(SlantedSlopesConfig.ENABLE_SLANTED_SLOPES.get());
        } catch (RuntimeException notSynced) {
            configured = "null";
        }
        VoxelShape collision = state.getCollisionShape(mc.level, LayeredJoinProbe.CELL);

        BakedModel model = mc.getBlockRenderer().getBlockModel(state);
        ModelData data = model.getModelData(mc.level, LayeredJoinProbe.CELL, state, ModelData.EMPTY);
        RandomSource random = RandomSource.create(42L);
        double renderTop = Double.NEGATIVE_INFINITY;
        int quads = 0;
        for (RenderType type : model.getRenderTypes(state, random, data)) {
            for (Direction side : SIDES) {
                for (BakedQuad quad : model.getQuads(state, side, random, data, type)) {
                    int[] vertices = quad.getVertices();
                    int stride = vertices.length / 4;
                    for (int i = 0; i < 4; i++) {
                        renderTop = Math.max(renderTop, Float.intBitsToFloat(vertices[i * stride + 1]));
                    }
                    quads++;
                }
            }
        }
        String line = String.format(Locale.ROOT,
                "{\"join\":%d,\"block\":%s,\"configured\":%s,\"enabled\":%s,\"collision\":%s,\"collisionTop\":%.5f,"
                        + "\"renderTop\":%.5f,\"quads\":%d}",
                join, LayeredJoinProbe.quote(String.valueOf(state)), configured, enabled,
                LayeredJoinProbe.quote(LayeredJoinProbe.describe(collision)), LayeredJoinProbe.top(collision),
                quads == 0 ? -1.0 : renderTop, quads);
        LOGGER.info("LAYERED_JOIN_PROBE_CLIENT {}", line);
        return line;
    }
}
