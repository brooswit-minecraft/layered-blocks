package io.github.brooswitminecraft.layeredslopes;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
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
 * immediately risks a chunk-loading deadlock.
 *
 * <p><b>Self-review follow-up (comments 58565/58566): this now runs its real scan AT MOST ONCE,
 * EVER, per chunk</b> -- not merely "safe to run twice". The original version converted every
 * {@code Blocks.SNOW} in every loading chunk unconditionally, which also swept up a brand-new
 * chunk's own worldgen snow (MINECRAFT-381's territory, not this ticket's) and any vanilla snow
 * that fell later via weather, once that chunk's next load came around -- exactly the "future
 * snowfall" the ticket and John (comment 58562) say to keep out of this task. {@code
 * ChunkEvent.Load#isNewChunk()} alone can't fix this: it is only ever true the one time a chunk
 * is first generated, so a chunk correctly excluded on that first load would, with no durable
 * memory of that decision, read as an ordinary pre-existing chunk on every later load and start
 * picking up whatever snow it had accumulated since -- the same durability problem Nether
 * Depths' own {@code ModAttachments} class documents hitting (comment 57332) and fixing with a
 * real per-chunk attachment instead of a one-shot in-memory flag. {@link
 * LayeredSlopesAttachments#VANILLA_SNOW_MIGRATION_PENDING} is that attachment here: a one-time
 * decision, made the first time this handler ever observes a given chunk, durably recorded
 * (survives save/reload/restart) so it is never silently re-decided or dropped -- see that
 * class's own doc for why its default polarity is deliberately the OPPOSITE of every Nether
 * Depths attachment. Once a chunk's decision is {@code false} ("not pending" = already decided,
 * either way), neither this chunk's own worldgen snow nor anything that falls on it later is
 * EVER scanned again.
 *
 * <p>The old idempotency reasoning (a converted cell is no longer {@code Blocks.SNOW}, so
 * re-scanning an already-converted chunk is harmless) still holds, but only as a secondary safety
 * net now -- for example if the attachment write and the real conversion were ever somehow to
 * fall out of sync. It is no longer the ONLY thing preventing this class from touching
 * future/worldgen snow; the attachment is.
 *
 * <p><b>John's follow-up (comment 58570): the deferred scan itself must be BOUNDED per tick, not
 * drain the whole pending queue at once, and must not blindly scan every Y in every section.</b>
 * {@link #onLevelTick} now spends a fixed {@link #SECTIONS_PER_TICK} budget of sections (not
 * chunks -- a single "deep chunk" with an unusually tall build range must not get to monopolize a
 * tick just because it is one chunk) across the whole level's pending queue per firing, by
 * calling {@link SectionScanBudget#runTick} -- the one shared implementation of this algorithm
 * {@code SectionScanBudgetTest} drives directly with fake jobs (no second, possibly-drifting copy
 * of the same logic; John, comment 58572: "drive the real scheduler"). A chunk whose scan does
 * not finish within one tick's budget is resumed on a later tick from the NEXT unscanned section
 * -- {@link ChunkScanJob#nextSectionIndex} is never rewound, so no section is ever scanned twice
 * (the idempotency safety net above still holds if it somehow were). Within a section, {@link
 * LevelChunkSection#maybeHas} is used to skip the entire 16x16x16 block scan whenever that
 * section's own palette cannot contain {@code Blocks.SNOW} at all -- a cheap, palette-only check
 * (see that method's own Javadoc), not a full scan, so a snow-free section (most of them, in
 * practice) costs one budget unit instead of 4096 block reads. {@link
 * LayeredSlopesAttachments#VANILLA_SNOW_MIGRATION_PENDING} is written {@code false} for a chunk
 * (via {@link ChunkScanJob#seal}) ONLY once {@link ChunkScanJob#nextSectionIndex} has reached that
 * chunk's own section count -- i.e. only after every one of its sections has actually been
 * visited -- never partway through a multi-tick scan, since doing so would permanently skip
 * whatever sections hadn't been reached yet. A job whose own chunk has already unloaded before its
 * turn ({@link ChunkScanJob#isStale}) costs exactly one budget unit too, same as a real scan unit
 * (John, comment 58572: "count stale-job inspections too") -- a queue full of stale entries can
 * never be drained unboundedly in one tick just because none of them do real work. {@link
 * #onLevelUnload} clears a level's own queues when it unloads, so {@link #PENDING}/{@link
 * #QUEUED} never accumulate an entry for a level that no longer exists.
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
 * thin); (2) a converted stack melts away in one random tick, with no drop, once block light
 * exceeds vanilla's own threshold, same as vanilla {@code SnowLayerBlock#randomTick} actually
 * produces in practice (Tayne's playtest, comment 58648, confirmed real vanilla snow also melts
 * with no drop despite its own {@code randomTick} calling {@code dropResources} unconditionally
 * -- its loot table requires a tool a tick-driven removal never has); (3) a converted stack that
 * loses support below is removed outright, with no drop and no falling, matching vanilla {@code
 * SnowLayerBlock}'s own unsupported-removal behavior exactly -- it never goes through the
 * generic {@link GravityLayeredBlock} fall/merge/re-anchor mechanic every OTHER layered material
 * (including hand-crafted {@code layered_snow_block}) still uses (John, comment 58572; see {@link
 * LayeredSnowBlock}'s own doc). All three are real, same-package overrides on {@link
 * LayeredSnowBlock}, not just documentation. Pathfindability (see {@link LayerMath#isWalkable})
 * is inherited unchanged either way. Known, still-intentional differences: (a) a deliberate
 * player harvest/break (the normal destroy flow, a completely separate code path from melt) still
 * drops {@code LAYERED_SNOW_BLOCK} items (one per layer, see {@link LayeredBlock#getDrops}), not
 * vanilla snowballs, since this reuses the existing registered material's own item rather than
 * inventing snow-layer-shaped snowball drops; (b) Atmosphere's flyover accumulation rule targets vanilla
 * {@code Blocks.SNOW} specifically (John's review note, comment 58119) -- once a cell converts,
 * Atmosphere's own rule will no longer recognize it as snow to accumulate further; verifying
 * and/or adjusting that interaction is explicitly Atmosphere's own concern, out of scope here.
 */
public final class VanillaSnowConversion {
    /**
     * Sections processed per {@link LevelTickEvent.Post} firing, across the WHOLE level's pending
     * queue -- not per chunk. A snow-free section (checked via the cheap, palette-only {@link
     * LevelChunkSection#maybeHas}) still consumes one unit, same as a section that actually needs
     * a full 16x16x16 scan: the budget bounds how many sections are TOUCHED per tick, which is
     * what keeps a tick's wall-clock cost bounded regardless of how many of those turn out to
     * need real work. 64 sections is comfortably more than one ordinary chunk's full section
     * count (a vanilla build range of -64..320 is 24 sections), so the common case -- a single
     * freshly-loaded chunk -- still finishes in the same tick it was queued on, while a burst of
     * many chunks loading at once (server start, fast flight) spreads its own work across
     * however many ticks it actually takes instead of spiking one tick's cost.
     */
    private static final int SECTIONS_PER_TICK = 64;

    private static final Map<ServerLevel, Deque<ChunkScanJob>> PENDING = new ConcurrentHashMap<>();
    private static final Map<ServerLevel, Set<ChunkPos>> QUEUED = new ConcurrentHashMap<>();

    private VanillaSnowConversion() {}

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        ChunkAccess chunk = event.getChunk();
        boolean pending = chunk.getData(LayeredSlopesAttachments.VANILLA_SNOW_MIGRATION_PENDING.get());
        if (!isEligibleForMigration(pending, event.isNewChunk())) {
            if (pending) {
                // A brand-new chunk under this mod's watch: permanently excluded, decided right
                // now, synchronously -- this is metadata, not a block mutation, so it carries
                // none of the ChunkStatus.FULL risk the deferred scan below guards against.
                chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_MIGRATION_PENDING.get(), false);
            }
            return;
        }
        ChunkPos pos = chunk.getPos();
        Set<ChunkPos> queued = QUEUED.computeIfAbsent(level, ignored -> ConcurrentHashMap.newKeySet());
        if (queued.add(pos)) {
            PENDING.computeIfAbsent(level, ignored -> new ArrayDeque<>()).addLast(new ChunkScanJob(level, pos));
        }
    }

    /**
     * Pure decision, no-boot testable (see {@code VanillaSnowConversionTest}): a chunk is queued
     * for the real conversion scan only while its durable decision is still pending AND this
     * particular load is not the chunk's first-ever generation. {@code pending == false} means
     * "already decided, forever" regardless of {@code isNewChunk} -- a chunk already excluded or
     * already converted is never revisited.
     */
    static boolean isEligibleForMigration(boolean pending, boolean isNewChunk) {
        return pending && !isNewChunk;
    }

    /**
     * One level's queued chunk, remembering how far its own section-by-section scan has gotten.
     * Implements {@link SectionScanBudget#runTick}'s job contract directly with real Minecraft
     * types, so the production scheduling in {@link #onLevelTick} and the no-boot {@code
     * SectionScanBudgetTest} drive the exact same shared algorithm (John, comment 58572: "drive
     * the real scheduler").
     */
    private static final class ChunkScanJob implements SectionScanBudget.ResumableJob {
        final ServerLevel level;
        final ChunkPos pos;
        int nextSectionIndex;
        private ChunkAccess chunkCache;

        ChunkScanJob(ServerLevel level, ChunkPos pos) {
            this.level = level;
            this.pos = pos;
        }

        /**
         * level.hasChunk only ever reads this exact position's own already-loaded chunk -- never
         * a neighbor, and never forces a load. A stale (unloaded-before-its-turn) job is simply
         * dropped: the attachment is still "pending" (never written), so a real future load of
         * this same chunk re-queues it from scratch -- nothing is lost, just deferred, the same
         * durable-retry guarantee the attachment already provides.
         */
        @Override
        public boolean isStale() {
            return !level.hasChunk(pos.x, pos.z);
        }

        @Override
        public void workOneUnit() {
            if (chunkCache == null) {
                chunkCache = level.getChunk(pos.x, pos.z);
            }
            scanSection(chunkCache, nextSectionIndex);
            nextSectionIndex++;
        }

        /**
         * Only true once every section has actually been visited. {@code onLevelTick}'s removal
         * callback calls this for EVERY job {@link SectionScanBudget#runTick} removes, stale ones
         * included -- a stale job never had {@link #workOneUnit()} called, so {@link #chunkCache}
         * is still {@code null} here; without this explicit check, a chunk that unloads before its
         * queued turn would NPE the level tick the moment it is dropped as stale.
         */
        @Override
        public boolean isFinished() {
            return chunkCache != null && nextSectionIndex >= chunkCache.getSectionsCount();
        }

        /**
         * Durably seals this chunk's migration decision. Called by {@link #onLevelTick} only once
         * {@link #isFinished()} is true -- sealing any earlier would permanently skip whatever
         * sections hadn't been reached yet.
         */
        void seal() {
            chunkCache.setData(LayeredSlopesAttachments.VANILLA_SNOW_MIGRATION_PENDING.get(), false);
        }
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Deque<ChunkScanJob> jobs = PENDING.get(level);
        if (jobs == null) {
            return;
        }
        Set<ChunkPos> queued = QUEUED.get(level);
        SectionScanBudget.runTick(jobs, SECTIONS_PER_TICK, job -> {
            if (queued != null) {
                queued.remove(job.pos);
            }
            if (job.isFinished()) {
                job.seal();
            }
            // Otherwise this job was dropped for being stale (its chunk unloaded before its turn)
            // -- nothing to seal; the attachment is still "pending", so a real future load
            // re-queues it from scratch.
        });
    }

    /**
     * MINECRAFT-635 (John, comment 58572): {@link #PENDING}/{@link #QUEUED} are keyed by {@link
     * ServerLevel} and otherwise never cleaned up -- without this, a long-running or multi-world
     * server would accumulate one stale map entry per level that has ever unloaded, forever.
     */
    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            PENDING.remove(level);
            QUEUED.remove(level);
        }
    }

    /**
     * One section's worth of work: skip entirely, at the cost of one cheap palette-only check
     * ({@link LevelChunkSection#maybeHas}), when this section's palette cannot contain {@code
     * Blocks.SNOW} at all; otherwise scan its real 16x16x16 block range. Never reads a different
     * chunk or a different section.
     */
    private static void scanSection(ChunkAccess chunk, int sectionIndex) {
        LevelChunkSection section = chunk.getSection(sectionIndex);
        if (section == null || !section.maybeHas(state -> state.is(Blocks.SNOW))) {
            return;
        }
        int baseY = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(sectionIndex));
        ChunkPos chunkPos = chunk.getPos();
        int minX = chunkPos.getMinBlockX();
        int minZ = chunkPos.getMinBlockZ();
        BlockState converted = LayeredSlopesMod.LAYERED_SNOW_BLOCK.get().defaultBlockState()
                .setValue(LayeredBlock.ANCHOR, Anchor.FLOOR)
                .setValue(LayeredSnowBlock.MIGRATED, true);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x < minX + 16; x++) {
            for (int z = minZ; z < minZ + 16; z++) {
                for (int y = baseY; y < baseY + 16; y++) {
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

    /**
     * Full, unbounded, synchronous scan of every section in this one chunk -- used directly by
     * tests that want to exercise the conversion without going through the deferred/bounded
     * tick-queue path, and safe to call repeatedly on the same chunk (once converted, a cell is no
     * longer {@code Blocks.SNOW}, so a later call simply finds nothing left to do). The real
     * production path ({@link #onLevelTick}) uses {@link #scanSection} directly instead, bounded
     * by {@link #SECTIONS_PER_TICK} and resumable across ticks -- see this class's own Javadoc.
     */
    static void convertChunk(ChunkAccess chunk) {
        int sectionsCount = chunk.getSectionsCount();
        for (int sectionIndex = 0; sectionIndex < sectionsCount; sectionIndex++) {
            scanSection(chunk, sectionIndex);
        }
    }
}
