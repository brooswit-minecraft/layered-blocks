package io.github.brooswitminecraft.layeredslopes;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Only compiled with -PclientAcceptance, never part of a normal release. Prepares a small flat
 * platform with representative layered blocks -- including {@link LayeredSlopesMod#LAYERED_GRASS}
 * next to the spawn point, so the connecting client can observe its real render-time grass tint
 * (see {@link AcceptanceClient}).
 */
@EventBusSubscriber(modid = LayeredSlopesMod.MODID)
public final class AcceptanceServer {
    private static int ticks;

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var players = event.getServer().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.getFirst();
        var level = player.serverLevel();
        if (ticks++ == 0) {
            player.setInvulnerable(true);
            for (int x = -4; x <= 4; x++) {
                for (int z = -4; z <= 4; z++) {
                    level.setBlock(new BlockPos(x, 99, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
            level.setBlock(new BlockPos(0, 100, 0),
                    LayeredSlopesMod.LAYERED_DIRT.get().defaultBlockState()
                            .setValue(LayeredBlock.LAYERS, 8), 3);
            level.setBlock(new BlockPos(2, 100, 0),
                    LayeredSlopesMod.LAYERED_GRASS.get().defaultBlockState()
                            .setValue(LayeredBlock.LAYERS, 8), 3);
            level.setBlock(new BlockPos(4, 100, 0),
                    LayeredSlopesMod.LAYERED_STONE.get().defaultBlockState()
                            .setValue(LayeredBlock.LAYERS, 4), 3);
            // A continuous snow hillside: several joined cells with varying
            // heights and two-dimensional gradients, including uneven fans.
            for (int x = 5; x <= 15; x++) {
                for (int z = -4; z <= 4; z++) {
                    level.setBlock(new BlockPos(x,99,z),Blocks.STONE.defaultBlockState(),3);
                    if (x >= 6) {
                        int h = Math.min(15, 2 + (x-6)*2 + Math.abs(z)/2);
                        level.setBlock(new BlockPos(x,100,z),LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()
                                .defaultBlockState().setValue(LayeredBlock.LAYERS,h),3);
                    }
                }
            }
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            player.connection.teleport(4.9, 101.2, 0.5, -90f, 24f);
            // The client (AcceptanceClient) stops itself as soon as it has sampled the tint,
            // which can happen well before any later tick count here -- so this is logged once
            // the fixture is in place, not gated behind a tick count the client might outrace.
            LayeredSlopesMod.LOGGER.info("LAYERED_ACCEPTANCE_SERVER_READY");
        }
    }
}
