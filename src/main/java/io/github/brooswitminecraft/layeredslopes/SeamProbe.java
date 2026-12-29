package io.github.brooswitminecraft.layeredslopes;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Check branch only: writes down what the two chunks of a seam go through, and when. */
final class SeamProbe {
    final String name;
    private final ServerLevel level;
    private final BlockPos cell;
    private final BlockPos wall;
    private final Block side;
    private final long startNanos = System.nanoTime();
    private final long startTick;
    private String last = "";
    private LevelChunk built;
    boolean unloaded;
    int readyTicks;
    boolean done;

    SeamProbe(String name, ServerLevel level, BlockPos cell, BlockPos wall, Block side) {
        this.name = name;
        this.level = level;
        this.cell = cell;
        this.wall = wall;
        this.side = side;
        this.startTick = level.getGameTime();
        this.built = level.getChunkAt(cell);
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, event -> look());
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Unload.class, event -> {
            if (event.getLevel() == level && event.getChunk().getPos().equals(new ChunkPos(cell))) {
                unloaded = true;
                say("EVENT unload of the layers' chunk, unsaved=" + event.getChunk().isUnsaved()
                        + " ticks=" + ((LevelChunk) event.getChunk()).getBlockTicks().count());
            }
        });
        NeoForge.EVENT_BUS.addListener(ChunkEvent.Load.class, event -> {
            if (event.getLevel() == level && event.getChunk().getPos().equals(new ChunkPos(cell))) {
                say("EVENT load of the layers' chunk, new=" + event.isNewChunk());
            }
        });
        look();
    }

    long ticks() {
        return level.getGameTime() - startTick;
    }

    long millis() {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    void say(String what) {
        LayeredSlopesMod.LOGGER.info("PROBE {} tick={} ms={} {}", name, ticks(), millis(), what);
    }

    boolean ready() {
        long pos = ChunkPos.asLong(cell);
        return level.getChunkSource().isPositionTicking(pos) && level.areEntitiesLoaded(pos);
    }

    void look() {
        if (done) {
            return;
        }
        long pos = ChunkPos.asLong(cell);
        LevelChunk now = level.getChunkSource().getChunkNow(cell.getX() >> 4, cell.getZ() >> 4);
        if (unloaded && ready()) {
            readyTicks++;
        }
        String state = "loaded(cell,wall)=" + level.isLoaded(cell) + "," + level.isLoaded(wall)
                + " chunk=" + (now == null ? "none" : now == built ? "built" : "reloaded")
                + " unsaved=" + (now == null ? "-" : now.isUnsaved())
                + " ticking=" + level.getChunkSource().isPositionTicking(pos)
                + " entities=" + level.areEntitiesLoaded(pos)
                + " scheduled=" + level.getBlockTicks().hasScheduledTick(cell, side)
                + " block=" + (now == null ? "-" : now.getBlockState(cell))
                + " debug=" + level.getChunkSource().getChunkDebugData(new ChunkPos(cell)).replace('\n', '|');
        if (!state.equals(last)) {
            last = state;
            say(state);
        }
    }
}
