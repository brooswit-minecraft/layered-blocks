package io.github.brooswitminecraft.layeredslopes.slanted;

import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;

/**
 * Client half of {@link SlopesActivationState}: forget a remote server's activation on disconnect,
 * and rebuild chunk meshes whenever the effective state flips while a level is loaded (the
 * collision side needs no refresh: {@code LayeredBlock} declares {@code dynamicShape()} and reads
 * the effective state on every query).
 */
public final class SlopesActivationClientEvents {
    private SlopesActivationClientEvents() {}

    @EventBusSubscriber(modid = LayeredSlopesMod.MODID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ModBus {
        private ModBus() {}

        @SubscribeEvent
        public static void clientSetup(FMLClientSetupEvent event) {
            SlopesActivationState.INSTANCE.setEffectiveChangeListener(SlopesActivationClientEvents::rebuildChunkMeshes);
        }
    }

    @EventBusSubscriber(modid = LayeredSlopesMod.MODID, value = Dist.CLIENT)
    public static final class GameBus {
        private GameBus() {}

        /**
         * Only for a remote server. Singleplayer/LAN host is a memory connection whose integrated
         * server clears the state itself when it stops ({@code ServerStoppedEvent}).
         */
        @SubscribeEvent
        public static void loggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
            Connection connection = event.getConnection();
            if (connection == null || !connection.isMemoryConnection()) {
                SlopesActivationState.INSTANCE.remoteDisconnected();
            }
        }
    }

    /** May be called from any thread (config or network); the rebuild itself runs on the render thread. */
    private static void rebuildChunkMeshes() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> {
            if (minecraft.level != null) {
                minecraft.levelRenderer.allChanged();
            }
        });
    }
}
