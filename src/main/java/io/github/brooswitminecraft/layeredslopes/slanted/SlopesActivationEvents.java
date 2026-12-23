package io.github.brooswitminecraft.layeredslopes.slanted;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;

/**
 * Wires {@link SlopesActivationState} to the game: the logical server captures its activations on
 * start and tells each client on login; a client applies what its server said. Lives in this
 * package (registered by annotation) so the hook stays self-contained in the slanted feature.
 */
public final class SlopesActivationEvents {
    private SlopesActivationEvents() {}

    /** Network channel version for {@link SlopesActivationPayload}. */
    static final String NETWORK_VERSION = "1";

    private static final Logger LOGGER = LogUtils.getLogger();

    /** Logged on the server for each refused client; the join check looks for it. */
    static final String REFUSAL_LOG_MARKER = "Layered Block Slopes: refused";

    /** Shown on the refused client's disconnect screen. */
    static final String REFUSAL_MESSAGE = "This server uses Layered Block Slopes. Update Layered Blocks to join.";

    @EventBusSubscriber(modid = LayeredSlopesMod.MODID, bus = EventBusSubscriber.Bus.MOD)
    public static final class ModBus {
        private ModBus() {}

        /**
         * Optional channel: a client on an older Layered Blocks (no such channel) can still join
         * wherever the synced legacy key already tells it the server's state; see
         * {@link GameBus#playerLoggedIn} for the one case it cannot.
         */
        @SubscribeEvent
        public static void registerPayloads(RegisterPayloadHandlersEvent event) {
            event.registrar(NETWORK_VERSION).optional().playToClient(
                    SlopesActivationPayload.TYPE,
                    SlopesActivationPayload.STREAM_CODEC,
                    (payload, context) -> SlopesActivationState.INSTANCE.serverActivationReceived(payload.serverActivated()));
        }
    }

    @EventBusSubscriber(modid = LayeredSlopesMod.MODID)
    public static final class GameBus {
        private GameBus() {}

        /** Before any level loads, so spawn preparation already sees the server's state. */
        @SubscribeEvent
        public static void serverAboutToStart(ServerAboutToStartEvent event) {
            SlopesActivationState.INSTANCE.logicalServerStarting();
        }

        /** Idempotent second capture point, in case a server type skips the about-to-start hook. */
        @SubscribeEvent
        public static void serverStarting(ServerStartingEvent event) {
            SlopesActivationState.INSTANCE.logicalServerStarting();
        }

        @SubscribeEvent
        public static void serverStopped(ServerStoppedEvent event) {
            SlopesActivationState.INSTANCE.logicalServerStopped();
        }

        /**
         * Sent during login, before the server starts streaming chunks to this player, so the
         * client's first chunk meshes and collision already use the server's state. Only a client
         * that has the channel can receive it (see {@link ModBus#registerPayloads}). A client
         * without it (an older Layered Blocks) follows the synced legacy key alone; when the
         * add-on is the only reason slopes are on here, that client would render and predict
         * collision flat against a sloped server, so it is disconnected with a message asking
         * for a Layered Blocks update ({@link SlopesActivationState#refusesClientWithoutChannel}).
         * With {@code enableSlantedSlopes = true}, or without the add-on, older clients still join.
         */
        @SubscribeEvent
        public static void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
            if (!(event.getEntity() instanceof ServerPlayer player)) {
                return;
            }
            SlopesActivationState state = SlopesActivationState.INSTANCE;
            if (player.connection.hasChannel(SlopesActivationPayload.TYPE)) {
                PacketDistributor.sendToPlayer(player, new SlopesActivationPayload(state.attachedServerActivated()));
            } else if (state.refusesClientWithoutChannel()) {
                LOGGER.warn("{} {}: their Layered Blocks has no slopes activation channel, and slopes are on here "
                        + "only through Layered Block Slopes", REFUSAL_LOG_MARKER, player.getGameProfile().getName());
                player.connection.disconnect(Component.literal(REFUSAL_MESSAGE));
            }
        }
    }
}
