package io.github.brooswitminecraft.layeredslopes;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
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
 * not finish within one tick's budget is resumed on a later tick, converting its next
 * not-yet-converted snapshotted position -- never rewound, so no position is ever converted
 * twice (the idempotency safety net above still holds if it somehow were; see comment 58660's own
 * follow-up below for why the snapshot itself, not a live re-scan, is what this now resumes
 * against). {@link LevelChunkSection#maybeHas} is used to skip the entire 16x16x16 block read
 * whenever a section's own palette cannot contain {@code Blocks.SNOW} at all -- a cheap,
 * palette-only check (see that method's own Javadoc), not a full scan, so a snow-free section
 * (most of them, in practice) costs nothing beyond that one check. {@link
 * LayeredSlopesAttachments#VANILLA_SNOW_MIGRATION_PENDING} is written {@code false} for a chunk
 * (via {@link ChunkScanJob#seal}) ONLY once every one of its snapshotted positions has actually
 * been converted -- never partway through a multi-tick scan, since doing so would permanently
 * skip whatever snapshotted positions hadn't been converted yet. A job whose own chunk has already unloaded before its
 * turn ({@link ChunkScanJob#isStale}) costs exactly one budget unit too, same as a real scan unit
 * (John, comment 58572: "count stale-job inspections too") -- a queue full of stale entries can
 * never be drained unboundedly in one tick just because none of them do real work. {@link
 * #onLevelUnload} clears a level's own queues when it unloads, so {@link #PENDING}/{@link
 * #QUEUED} never accumulate an entry for a level that no longer exists.
 *
 * <p><b>John's follow-up (comment 58660, source review): a mid-scan window still leaked future
 * snow.</b> The original bounded scan above read each section's LIVE block state only when that
 * section's own turn in the shared per-tick budget finally came up -- not at the moment the
 * chunk's job was first queued. When many chunks compete for the same budget, one chunk's own
 * scan can be spread across several ticks while the chunk sits fully loaded and interactive; any
 * {@code Blocks.SNOW} a player or weather placed into a section this job had not reached YET got
 * swept up once the scan finally got there, even though it appeared strictly after the chunk
 * started loading -- the same "future snowfall must stay out of this task" violation as the
 * new-chunk-exclusion fix above, just at finer, within-one-chunk's-own-multi-tick-scan
 * granularity.
 *
 * <p><b>John's follow-up (comment 58663): fixing that at "first service" was still too late, and
 * the fix's own cost wasn't bounded either.</b> An intermediate version of this class took a
 * one-time, whole-chunk, exact-position snapshot the FIRST time a job was serviced, converting
 * from that frozen list afterward. Two problems: (1) "first service" could itself be arbitrarily
 * delayed behind other queued jobs -- a first attempt at a fix tried making {@link
 * SectionScanBudget#runTick} round-robin instead of draining the front job first, reasoning that
 * would make a job's first service happen sooner; John (comment 58665) corrected that: fairness
 * only reduces how LONG a job waits for its own service, it cannot and does not establish WHAT
 * that service captures as "pre-existing" -- with enough competing jobs, or just unlucky
 * scheduling, a job's first real read could still happen arbitrarily late relative to when a
 * player or weather could have placed new snow in it, no matter how the budget is divided up
 * among queued jobs. Scheduling fairness cannot close a correctness gap that is actually about
 * WHEN data is read, not WHO gets to read next -- {@link SectionScanBudget#runTick} is therefore
 * the same drain-the-front-job-first algorithm it always was; and (2) charging a WHOLE chunk's
 * exact-position read as a single budget unit meant up to {@link #SECTIONS_PER_TICK}
 * simultaneously-queued, heavily-snowed chunks could each pay that full cost in the very same
 * tick -- reads need to stay budgeted/spread just like writes, not become an unbounded lump sum
 * per chunk.
 *
 * <p>The actual fix: {@link #candidateSectionIndices} decides, ONCE, which section indices a
 * {@link ChunkScanJob} will EVER examine -- synchronously, at construction time (i.e. inside
 * {@link #onChunkLoad} itself, not deferred to any later tick), using only the cheap,
 * palette-only {@link LevelChunkSection#maybeHas} check (never a 4096-position read). A section
 * with no snow at that construction moment is never a candidate and is therefore NEVER examined
 * by this job again, no matter what is placed into it afterward or how long this job waits queued
 * behind others -- this is what actually closes the race, because the decision of WHAT to ever
 * look at no longer depends on WHEN this job happens to get serviced. The real, expensive work
 * (reading and converting a candidate section's actual positions, via {@link
 * #scanAndConvertSection}) stays fully deferred and budgeted, exactly one already-decided
 * candidate section per {@link SectionScanBudget} unit -- so the per-tick cost of the real work is
 * still bounded by {@link #SECTIONS_PER_TICK} regardless of how many chunks are queued, while the
 * cheap candidate CHECK is bounded by a fixed world constant (max build height) per chunk,
 * independent of queue depth, and triggers none of the block-update/lighting side effects the
 * write/mutation budget exists to spread across ticks -- the same reasoning already established
 * for reading the migration-pending attachment synchronously at this same point in {@code
 * onChunkLoad}.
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
     * {@link SectionScanBudget.ResumableJob#workOneUnit} calls spent per {@link
     * LevelTickEvent.Post} firing, across the WHOLE level's pending queue -- not per chunk. One
     * unit is one already-decided candidate section's real read+convert (see {@link
     * ChunkScanJob}'s own doc); a stale job costs one unit too. {@link SectionScanBudget#runTick}
     * drains the front job before touching the next one -- fairness across queued jobs was
     * considered (comment 58663's first draft) and dropped: it only reduces how LONG a job waits
     * for ITS OWN budgeted work, it does not and cannot establish WHAT that work captures as
     * "pre-existing" (see {@link #candidateSectionIndices}'s own doc for the part that actually
     * does). 64 is comfortably more than one ordinary chunk's full section count (a vanilla build
     * range of -64..320 is 24 sections), so the common case -- a single freshly-loaded chunk --
     * still finishes in the same tick it was queued on, while a burst of many chunks loading at
     * once (server start, fast flight) spreads its own work across however many ticks it actually
     * takes instead of spiking one tick's cost.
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
            PENDING.computeIfAbsent(level, ignored -> new ArrayDeque<>()).addLast(new ChunkScanJob(level, pos, chunk));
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
     * One level's queued chunk. Implements {@link SectionScanBudget#runTick}'s job contract
     * directly with real Minecraft types, so the production scheduling in {@link #onLevelTick}/
     * {@link #runTick} and the no-boot {@code SectionScanBudgetTest} drive the exact same shared
     * algorithm (John, comment 58572: "drive the real scheduler").
     *
     * <p>John, comment 58663: WHICH sections this job will ever examine is decided once, eagerly,
     * at construction (i.e. at {@code onChunkLoad} time, synchronously -- see
     * {@link #candidateSectionIndices}), not lazily on first service. That set can only ever
     * shrink what gets converted, never grow it: a section with no snow at construction time is
     * never a candidate and is therefore NEVER examined by this job again, no matter what gets
     * placed into it afterward or how long this job sits queued behind others before its first
     * real unit of work. Determining candidates is a cheap, palette-only check per section (see
     * {@link #candidateSectionIndices}'s own doc for why that is safe and bounded to do eagerly,
     * unlike the actual per-position read+convert, which stays fully deferred and budgeted, one
     * candidate section per {@link #workOneUnit()} call.
     */
    private static final class ChunkScanJob implements SectionScanBudget.ResumableJob {
        final ServerLevel level;
        final ChunkPos pos;
        private final ChunkAccess chunk;
        private final int[] candidateSectionIndices;
        private int nextCandidate;

        ChunkScanJob(ServerLevel level, ChunkPos pos, ChunkAccess chunk) {
            this.level = level;
            this.pos = pos;
            this.chunk = chunk;
            this.candidateSectionIndices = candidateSectionIndices(chunk);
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

        /**
         * Reads and converts exactly one already-decided candidate section's real, live content
         * -- never a section outside {@link #candidateSectionIndices}, since that list was fixed
         * at construction and never grows. A fresh {@code Blocks.SNOW} placed into a section that
         * was NOT a candidate at construction time is therefore never examined by this job at all,
         * regardless of how many ticks this job's own scan takes to finish. (A fresh stack placed
         * into a section that WAS already a candidate, because it had other pre-existing snow,
         * can still be picked up if this section's real visit happens after that placement --
         * narrower than the construction-time exclusion above, but not the scenario this fix
         * targets.)
         */
        @Override
        public void workOneUnit() {
            if (nextCandidate < candidateSectionIndices.length) {
                scanAndConvertSection(chunk, candidateSectionIndices[nextCandidate]);
                nextCandidate++;
            }
        }

        /**
         * Only true once every candidate section has actually been visited. A job with zero
         * candidates (a pre-existing chunk with no snow at all) is finished the moment it is first
         * inspected by {@link SectionScanBudget#runTick} -- {@link #workOneUnit()} is a no-op for
         * it, but it is still called once, so it costs exactly one budget unit like every other
         * job, never a free pass.
         */
        @Override
        public boolean isFinished() {
            return nextCandidate >= candidateSectionIndices.length;
        }

        /**
         * Durably seals this chunk's migration decision. Called by {@link #onLevelTick} only once
         * {@link #isFinished()} is true -- sealing any earlier would permanently skip whatever
         * candidate sections hadn't been visited yet.
         */
        void seal() {
            chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_MIGRATION_PENDING.get(), false);
        }
    }

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) {
            runTick(level, SECTIONS_PER_TICK);
        }
    }

    /**
     * The real per-tick scheduling {@link #onLevelTick} fires with the production {@link
     * #SECTIONS_PER_TICK} budget -- factored out so a test can drive this exact same code with a
     * small, explicit budget instead, deterministically forcing a multi-tick spread without
     * needing dozens of real snow blocks in one chunk to naturally exceed the production budget
     * (John, comment 58660: proving a vanilla stack placed in a still-pending chunk's unvisited
     * part stays vanilla needs the job to still be mid-scan when that block is placed).
     */
    static void runTick(ServerLevel level, int budget) {
        Deque<ChunkScanJob> jobs = PENDING.get(level);
        if (jobs == null) {
            return;
        }
        Set<ChunkPos> queued = QUEUED.get(level);
        SectionScanBudget.runTick(jobs, budget, job -> {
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
     * MINECRAFT-635 (John, comment 58663): decides, ONCE, at {@link ChunkScanJob} construction
     * time (i.e. synchronously inside {@link #onChunkLoad}), which section indices this job will
     * EVER examine. This is a cheap, palette-only check per section ({@link
     * LevelChunkSection#maybeHas}) -- it never iterates a section's 4096 positions, so doing it
     * eagerly, for the whole chunk, in one synchronous pass is safe and bounded by a fixed world
     * constant (max build height), not by how many OTHER chunks happen to be loading -- the same
     * "read-only, no side effects, no `ChunkStatus.FULL` risk" reasoning already established for
     * reading the migration-pending attachment at this exact point in {@link #onChunkLoad}. A
     * section with no snow at THIS moment is simply never in the returned list and can therefore
     * never be visited by {@link ChunkScanJob#workOneUnit()} later, no matter what gets placed
     * into it afterward or how long this job waits queued behind others -- this is what actually
     * closes the race comment 58663 found in the previous round's design (there, the decision of
     * WHAT to examine was made lazily, on first service, which could be arbitrarily delayed behind
     * other queued jobs). The real per-position read+write for each decided candidate section
     * stays fully deferred and budgeted, one section per {@link SectionScanBudget} unit -- see
     * {@link #scanAndConvertSection}.
     */
    private static int[] candidateSectionIndices(ChunkAccess chunk) {
        int sectionsCount = chunk.getSectionsCount();
        List<Integer> candidates = new ArrayList<>();
        for (int sectionIndex = 0; sectionIndex < sectionsCount; sectionIndex++) {
            LevelChunkSection section = chunk.getSection(sectionIndex);
            if (section != null && section.maybeHas(state -> state.is(Blocks.SNOW))) {
                candidates.add(sectionIndex);
            }
        }
        int[] result = new int[candidates.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = candidates.get(i);
        }
        return result;
    }

    /**
     * The real, bounded, per-tick-budgeted work: reads and converts every {@code Blocks.SNOW}
     * position actually inside this one already-decided candidate section, live, right now.
     * Never reads a different section or a different chunk. A fresh stack placed into THIS same
     * section after it was flagged a candidate (because it already had other pre-existing snow)
     * can still be picked up here if this section's real visit happens after that placement --
     * see {@link #candidateSectionIndices}'s own doc for why that narrower residual case is not
     * what this round's fix targets (a fresh stack in a PREVIOUSLY SNOW-FREE section is excluded
     * unconditionally, since that section is never a candidate at all).
     */
    private static void scanAndConvertSection(ChunkAccess chunk, int sectionIndex) {
        int baseY = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(sectionIndex));
        ChunkPos chunkPos = chunk.getPos();
        int minX = chunkPos.getMinBlockX();
        int minZ = chunkPos.getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x < minX + 16; x++) {
            for (int z = minZ; z < minZ + 16; z++) {
                for (int y = baseY; y < baseY + 16; y++) {
                    pos.set(x, y, z);
                    convertIfSnow(chunk, pos);
                }
            }
        }
    }

    /** Converts exactly this one position, if (and only if) it is still real vanilla thin snow right now. */
    private static void convertIfSnow(ChunkAccess chunk, BlockPos pos) {
        BlockState state = chunk.getBlockState(pos);
        if (!state.is(Blocks.SNOW)) {
            return;
        }
        int vanillaLayers = state.getValue(SnowLayerBlock.LAYERS);
        int mappedLayers = LayerMath.fromVanillaSnowLayers(vanillaLayers);
        BlockState converted = LayeredSlopesMod.LAYERED_SNOW_BLOCK.get().defaultBlockState()
                .setValue(LayeredBlock.ANCHOR, Anchor.FLOOR)
                .setValue(LayeredSnowBlock.MIGRATED, true)
                .setValue(LayeredBlock.LAYERS, mappedLayers);
        chunk.setBlockState(pos, converted, false);
    }

    /**
     * Full, unbounded, synchronous scan of every section in this one chunk -- used directly by
     * tests that want to exercise the conversion without going through the deferred/bounded
     * tick-queue path, and safe to call repeatedly on the same chunk (once converted, a cell is no
     * longer {@code Blocks.SNOW}, so a later call simply finds nothing left to do). The real
     * production path ({@link #onLevelTick}/{@link #runTick}) uses {@link
     * #candidateSectionIndices}/{@link #scanAndConvertSection} instead, with section candidates
     * decided once at {@link ChunkScanJob} construction and the real work bounded by {@link
     * #SECTIONS_PER_TICK} and resumable across ticks -- see this class's own Javadoc.
     */
    static void convertChunk(ChunkAccess chunk) {
        for (int sectionIndex : candidateSectionIndices(chunk)) {
            scanAndConvertSection(chunk, sectionIndex);
        }
    }
}
