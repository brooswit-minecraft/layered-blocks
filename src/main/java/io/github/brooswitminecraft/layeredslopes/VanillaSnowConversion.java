package io.github.brooswitminecraft.layeredslopes;

import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * MINECRAFT-635: converts vanilla thin snow ({@link Blocks#SNOW}, the layer block -- never
 * {@link Blocks#SNOW_BLOCK}, the full block, and never any other material) already sitting in a
 * chunk into this mod's own {@link LayeredSlopesMod#LAYERED_SNOW_BLOCK} (a {@link
 * GravityLayeredBlock}), in place, at {@link Anchor#FLOOR}, at {@link
 * LayerMath#fromVanillaSnowLayers} its mapped height. This is a saved-chunk migration, not a
 * worldgen change: it runs for any chunk as it loads (new or old), and only ever touches that
 * one already-loaded chunk's own block storage -- it never loads or reads a neighboring chunk,
 * and never scans the whole save.
 *
 * <p>Deliberately NOT {@link LayeredBlock#floorLayerCount}/{@link
 * LayeredBlock#withFloorLayerDelta}: those exist for a generic full-block material converter and
 * treat an ordinary base block as already occupying all 16 layers, which is wrong for a thin
 * thin-snow layer -- see {@link LayerMath#fromVanillaSnowLayers}'s own doc for the actual 2x
 * mapping this uses instead (John's review note, comment 58119).
 *
 * <p>Conversion is deferred from {@link ChunkEvent.Load} to the level's next {@link
 * LevelTickEvent.Post}, the same reason the sibling Nether Depths mod's {@code
 * NetherFloorGlowstoneHandler}/{@code NetherFloorBedrockFloorHandler} defer their own
 * load-triggered work: NeoForge's own {@code ChunkEvent.Load} Javadoc warns the backing chunk
 * may not yet be promoted to {@code ChunkStatus.FULL} when that event fires, and mutating it
 * immediately risks a chunk-loading deadlock. Unlike those handlers, this needs no durable
 * per-chunk attachment: converting only ever removes {@code Blocks.SNOW} states, and a converted
 * cell is never {@code Blocks.SNOW} again, so re-queuing the same chunk position on a second load
 * -- or even losing the in-memory queue entirely across a server restart -- is harmless; the next
 * real load simply finds nothing left to convert there. Running this twice on the same already-
 * converted chunk is therefore always a no-op, which is also this class's repeat-safety
 * guarantee (see {@code VanillaSnowConversionGameTests} for the runtime proof).
 *
 * <p>Writes go straight to {@link ChunkAccess#setBlockState}, not {@code Level#setBlock},
 * following {@code NetherFloorOverlayTerrain#writeBlock}'s already-established pattern in this
 * repository family for safe direct chunk mutation: it updates the chunk's own block/fluid
 * bookkeeping without posting a {@code NeighborNotifyEvent} or touching any neighbor chunk, so
 * this conversion stays bounded to the one chunk that is actually loading. Everything else about
 * the converted cell -- support/falling reaction, pathfindability, drops -- is inherited for free
 * from {@link LayeredSlopesMod#LAYERED_SNOW_BLOCK} already being a {@link GravityLayeredBlock},
 * the same registered material every other layered block uses; this class only ever decides the
 * initial state, never reimplements that behavior.
 *
 * <p><b>Behavior preserved vs. intentionally different</b> (ticket requirement: document rather
 * than silently change). Every converted cell is written with {@link LayeredSnowBlock#MIGRATED}
 * {@code true} (see {@link LayeredSnowBlock}'s own class doc for the full mechanics and why this
 * flag exists -- John, comment 58562: migrated thin snow must be physically distinguishable from
 * a hand-placed/crafted {@code layered_snow_block} stack of the same visible thickness, which
 * keeps the unmodified {@code LayeredBlock}/{@code GravityLayeredBlock} behavior): (1) collision
 * lags the visual height by one vanilla layer at every height, exactly like vanilla {@code
 * SnowLayerBlock} (a converted single layer is fully non-colliding, matching vanilla, not merely
 * thin); (2) a converted stack melts away in one random tick once block light exceeds vanilla's
 * own threshold, same as vanilla {@code SnowLayerBlock#randomTick}. Both are real, same-package
 * overrides on {@link LayeredSnowBlock}, not just documentation. Support/falling reaction and
 * pathfindability (see {@link LayerMath#isWalkable}) are inherited unchanged from {@link
 * GravityLayeredBlock} either way. Known, still-intentional differences: (a) drops are {@code
 * LAYERED_SNOW_BLOCK} items (one per layer, see {@link LayeredBlock#getDrops}), not vanilla
 * snowballs, since this reuses the existing registered material's own item rather than inventing
 * snow-layer-shaped snowball drops; (b) Atmosphere's flyover accumulation rule targets vanilla
 * {@code Blocks.SNOW} specifically (John's review note, comment 58119) -- once a cell converts,
 * Atmosphere's own rule will no longer recognize it as snow to accumulate further; verifying
 * and/or adjusting that interaction is explicitly Atmosphere's own concern, out of scope here.
 */
public final class VanillaSnowConversion {
    private static final Map<ServerLevel, Queue<ChunkPos>> PENDING = new ConcurrentHashMap<>();
    private static final Map<ServerLevel, Set<ChunkPos>> QUEUED = new ConcurrentHashMap<>();

    private VanillaSnowConversion() {}

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        ChunkPos pos = event.getChunk().getPos();
        Set<ChunkPos> queued = QUEUED.computeIfAbsent(level, ignored -> ConcurrentHashMap.newKeySet());
        if (queued.add(pos)) {
            PENDING.computeIfAbsent(level, ignored -> new ConcurrentLinkedQueue<>()).add(pos);
        }
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Queue<ChunkPos> pending = PENDING.get(level);
        if (pending == null) {
            return;
        }
        Set<ChunkPos> queued = QUEUED.get(level);
        ChunkPos pos;
        while ((pos = pending.poll()) != null) {
            if (queued != null) {
                queued.remove(pos);
            }
            // level.hasChunk/getChunk only ever reads this exact position's own already-loaded
            // chunk -- never a neighbor, and never forces a load.
            if (level.hasChunk(pos.x, pos.z)) {
                convertChunk(level.getChunk(pos.x, pos.z));
            }
        }
    }

    /**
     * Scans only this one chunk's own block storage, column by column, top to bottom of the
     * level's build range -- no neighboring chunk is read. Safe to call repeatedly on the same
     * chunk: once converted, a cell is no longer {@code Blocks.SNOW}, so a later call simply
     * finds nothing left to do there.
     */
    static void convertChunk(ChunkAccess chunk) {
        BlockState converted = LayeredSlopesMod.LAYERED_SNOW_BLOCK.get().defaultBlockState()
                .setValue(LayeredBlock.ANCHOR, Anchor.FLOOR)
                .setValue(LayeredSnowBlock.MIGRATED, true);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        ChunkPos chunkPos = chunk.getPos();
        int minX = chunkPos.getMinBlockX();
        int minZ = chunkPos.getMinBlockZ();
        int minY = chunk.getMinBuildHeight();
        int maxY = chunk.getMaxBuildHeight();
        for (int x = minX; x < minX + 16; x++) {
            for (int z = minZ; z < minZ + 16; z++) {
                for (int y = minY; y < maxY; y++) {
                    pos.set(x, y, z);
                    BlockState state = chunk.getBlockState(pos);
                    if (!state.is(Blocks.SNOW)) {
                        continue;
                    }
                    int vanillaLayers = state.getValue(SnowLayerBlock.LAYERS);
                    int mappedLayers = LayerMath.fromVanillaSnowLayers(vanillaLayers);
                    chunk.setBlockState(pos, converted.setValue(LayeredBlock.LAYERS, mappedLayers), false);
                }
            }
        }
    }
}
