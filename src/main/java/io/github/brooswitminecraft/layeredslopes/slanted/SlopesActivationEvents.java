package io.github.brooswitminecraft.layeredslopes.slanted;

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

    @EventBusSubscriber(modid = LayeredSlopesMod.MODID, bus = EventBusSubscriber.Bus.MOD)
    public static final class ModBus {
        private ModBus() {}

        /**
         * Optional channel: a client on an older Layered Blocks (no such channel) can still join;
         * it simply never hears the server's activation and follows the legacy key alone.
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
         * client's first chunk meshes and collision already use the server's state. Only sent to
         * a client that has the channel (see {@link ModBus#registerPayloads}).
         */
        @SubscribeEvent
        public static void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
            if (event.getEntity() instanceof ServerPlayer player
                    && player.connection.hasChannel(SlopesActivationPayload.TYPE)) {
                PacketDistributor.sendToPlayer(player,
                        new SlopesActivationPayload(SlopesActivationState.INSTANCE.attachedServerActivated()));
            }
        }
    }
}
