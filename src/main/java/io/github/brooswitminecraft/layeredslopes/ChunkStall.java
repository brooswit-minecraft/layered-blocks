package io.github.brooswitminecraft.layeredslopes;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Check branch only. Writes down how many ticks and milliseconds a chunk next to a newly forced one takes until
 * it ticks, and with STALL_MS keeps the game's worker threads busy that long whenever a chunk is newly forced.
 */
@EventBusSubscriber(modid = LayeredSlopesMod.MODID)
public final class ChunkStall {
    private static final int STALL_MS = Integer.parseInt(System.getenv().getOrDefault("STALL_MS", "0"));
    private static final Set<Long> KNOWN = new HashSet<>();
    private static final Map<Long, long[]> WAITING = new HashMap<>();

    private ChunkStall() {}

    @SubscribeEvent
    static void afterTick(ServerTickEvent.Post event) {
        ServerLevel level = event.getServer().overworld();
        Set<Long> forced = new HashSet<>(level.getForcedChunks());
        for (long chunk : forced) {
            if (KNOWN.add(chunk)) {
                WAITING.put(chunk, new long[] {level.getGameTime(), System.nanoTime()});
                if (STALL_MS > 0) {
                    for (int i = 0; i < Runtime.getRuntime().availableProcessors(); i++) {
                        Util.backgroundExecutor().execute(() -> {
                            try {
                                Thread.sleep(STALL_MS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        });
                    }
                }
            }
        }
        KNOWN.retainAll(forced);
        WAITING.entrySet().removeIf(entry -> {
            long beside = ChunkPos.asLong(ChunkPos.getX(entry.getKey()) - 1, ChunkPos.getZ(entry.getKey()));
            boolean back = level.getChunkSource().isPositionTicking(beside) && level.areEntitiesLoaded(beside);
            boolean gone = !forced.contains(entry.getKey());
            if (back || gone) {
                LayeredSlopesMod.LOGGER.info("CHUNK {} ticks={} ms={}", back ? "BACK" : "NEVER",
                        level.getGameTime() - entry.getValue()[0], (System.nanoTime() - entry.getValue()[1]) / 1_000_000);
            }
            return back || gone;
        });
    }
}
