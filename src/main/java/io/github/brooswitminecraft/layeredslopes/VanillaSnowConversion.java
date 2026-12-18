package io.github.brooswitminecraft.layeredslopes;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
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
 * <p><b>John's further correction (comment 58665): deciding only section CANDIDACY eagerly was
 * still not enough.</b> The first attempt at this round's fix decided, at construction time,
 * only WHICH SECTIONS a job would ever examine (via the cheap palette check), leaving the real
 * per-POSITION read deferred to whenever that section's budgeted turn came up -- closing the race
 * for a section that was snow-free at construction, but NOT for one that already had other
 * pre-existing snow: a fresh stack placed into that same already-candidate section, before its
 * real visit, was still picked up. John: "use a saved-state source ... not an assumption about
 * how soon weather or players can place snow" -- so the fix needed to go one step further.
 *
 * <p>An intermediate version of this fix (still real, still correct) had {@link
 * #frozenCandidateSections}'s predecessor capture the EXACT set of positions holding {@code
 * Blocks.SNOW} eagerly, synchronously, at construction -- closing the race completely, but
 * reintroducing an unbounded-per-tick cost of its own (John, comment 58671): many {@code
 * ChunkEvent.Load} firings can land in the same real tick (mass chunk loading), and each one's
 * full 4096-position-per-section enumeration happened synchronously, outside {@link
 * #SECTIONS_PER_TICK}'s budget entirely.
 *
 * <p>The actual, final fix: {@link #frozenCandidateSections} takes a cheap, independent COPY of
 * each candidate section's own block storage ({@link PalettedContainer#copy()} -- a compact
 * clone, not a position-by-position read) ONCE, synchronously, at {@link ChunkScanJob}
 * construction time (i.e. inside {@link #onChunkLoad} itself, before the job is even queued),
 * still using the cheap, palette-only {@link LevelChunkSection#maybeHas} check to skip an entire
 * snow-free section. A copy, once taken, cannot reflect anything placed into the live chunk
 * afterward, in that section or any other -- a true saved-state source, closing the race
 * regardless of WHEN this job happens to get serviced. The real, expensive per-position
 * EXPANSION (iterating a frozen section's 4096 local entries and converting whichever are {@code
 * Blocks.SNOW}, via {@link #expandAndConvertFrozenSection}) stays fully deferred and budgeted,
 * exactly one frozen section per {@link SectionScanBudget} unit -- so the per-tick cost of the
 * real work is still bounded by {@link #SECTIONS_PER_TICK} regardless of how many chunks are
 * queued, while the cheap COPY itself is bounded by a fixed world constant (max build height)
 * per chunk, independent of queue depth, and triggers none of the block-update/lighting side
 * effects the write/mutation budget exists to spread across ticks -- the same reasoning already
 * established for reading the migration-pending attachment synchronously at this same point in
 * {@code onChunkLoad}.
 *
 * <p><b>John's follow-up (comment 58683; Wroosbit, comments 58686/58687): even the frozen-copy
 * capture above was not durable.</b> {@link LayeredSlopesAttachments#VANILLA_SNOW_MIGRATION_PENDING}
 * survives a chunk unload/server restart, but the actual {@link FrozenSection} list a {@link
 * ChunkScanJob} captured lived only in memory. A job interrupted mid-scan (some sections already
 * converted, others not) whose chunk saved/unloaded before it finished would, on reload,
 * reconstruct a brand-new job with no memory of the original capture -- recapturing current live
 * state instead, which could by then include fresh snow placed into a not-yet-visited section
 * during the gap. That reopens the exact "future snowfall must stay out of scope" violation this
 * class otherwise closes, just via save/restart instead of tick-scheduling delay. The fix: {@link
 * LayeredSlopesAttachments#VANILLA_SNOW_FROZEN_CAPTURE} durably persists the frozen section
 * content itself, via vanilla's own ready-made {@link PalettedContainer#codecRW}; {@link
 * ChunkScanJob}'s constructor checks that attachment first and resumes from it verbatim when
 * non-empty, only taking (and immediately persisting) a fresh live capture otherwise -- see that
 * constructor's and that attachment's own doc for the full reasoning. Verified by a dedicated
 * no-boot regression ({@code VanillaSnowConversionCaptureTest}) that reproduces John's exact
 * scenario: capture two original sections, process one, add fresh snow next to the other
 * (unvisited) original, round-trip the capture through its real Codec (simulating "save while
 * pending"), discard the in-memory job and resume from the durably-persisted capture -- the
 * original converts, the fresh snow stays vanilla.
 *
 * <p><b>Wroosbit's PR review on that fix's own head (d4b8e93): the durable capture's emptiness
 * was itself an ambiguous signal.</b> {@link LayeredSlopesAttachments#VANILLA_SNOW_FROZEN_CAPTURE}'s
 * default -- empty -- is also the correct, real capture result for an ordinary pre-existing chunk
 * that genuinely has no vanilla snow anywhere in it. The previous fix used that list's own
 * emptiness to decide whether to resume a durable capture or take a fresh one, which could not
 * distinguish "already captured, and there was truly nothing to capture" from "never captured at
 * all" -- a snow-free chunk's job, queued but dropped as stale before {@link ChunkScanJob#seal}
 * ever ran, left both durable values reading exactly as they would for a chunk that had never been
 * looked at, so a later reload took a brand-new LIVE capture instead of trusting the (legitimately
 * empty) original, picking up whatever snow had landed there in the meantime. The fix: {@link
 * LayeredSlopesAttachments#VANILLA_SNOW_CAPTURE_TAKEN}, a separate durable boolean that records
 * whether THIS chunk's capture step has run at all, independent of what it found -- {@link
 * ChunkScanJob}'s constructor checks this, never the capture list's emptiness, and sets it {@code
 * true} in the same synchronous step that persists a fresh capture, empty or not.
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
     * unit is one already-frozen section's real expansion+write (see {@link
     * ChunkScanJob}'s own doc); a stale job costs one unit too. {@link SectionScanBudget#runTick}
     * drains the front job before touching the next one -- fairness across queued jobs was
     * considered (comment 58663's first draft) and dropped: it only reduces how LONG a job waits
     * for ITS OWN budgeted work, it does not and cannot establish WHAT that work captures as
     * "pre-existing" (see {@link #frozenCandidateSections}'s own doc for the part that actually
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
                // John, comment 58683's fix: a chunk being excluded here can never have a job of
                // its own, so it can never legitimately hold a durable capture either -- clearing
                // it defensively means no path can ever leave one orphaned in the save file
                // forever (this is a no-op in the ordinary case, since nothing ever wrote one).
                chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_FROZEN_CAPTURE.get(), List.of());
                chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_CAPTURE_TAKEN.get(), false);
            }
            return;
        }
        ChunkPos pos = chunk.getPos();
        enqueue(
                PENDING.computeIfAbsent(level, ignored -> new ArrayDeque<>()),
                QUEUED.computeIfAbsent(level, ignored -> ConcurrentHashMap.newKeySet()),
                new ChunkScanJob(activeChunkLookup(level), pos, chunk));
    }

    /**
     * Non-loading lookup of the chunk instance currently loaded at a position, or {@code null}.
     * {@code getChunkNow} never forces a load or generation, and only returns a FULL chunk.
     */
    private static Function<ChunkPos, ChunkAccess> activeChunkLookup(ServerLevel level) {
        return chunkPos -> level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
    }

    /**
     * Queues {@code job}, or replaces an already-queued job for the same chunk position.
     *
     * <p>A chunk can unload and load again before its queued job is serviced. The old job still
     * holds the detached, unloaded chunk instance; deduplicating by position alone would keep that
     * job and drop the new one, so the conversion would run against the detached instance and the
     * active chunk would stay unmigrated until a later reload. The replacement job is built from
     * the newly loaded instance, which reads the same durable capture the old instance saved, so
     * the saved-snow cutoff is unchanged. The replacement takes the old job's place in the queue.
     */
    static void enqueue(Deque<ChunkScanJob> jobs, Set<ChunkPos> queued, ChunkScanJob job) {
        if (queued.add(job.pos)) {
            jobs.addLast(job);
            return;
        }
        List<ChunkScanJob> reordered = new ArrayList<>(jobs.size() + 1);
        boolean replaced = false;
        for (ChunkScanJob existing : jobs) {
            if (!replaced && existing.pos.equals(job.pos)) {
                if (existing.chunk == job.chunk) {
                    return; // This exact instance is already queued.
                }
                reordered.add(job);
                replaced = true;
            } else {
                reordered.add(existing);
            }
        }
        if (!replaced) {
            reordered.add(job); // Marked queued but missing from the deque: queue it anyway.
        }
        jobs.clear();
        jobs.addAll(reordered);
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
     * <p>John, comments 58663/58665: an earlier version of this round's fix decided only WHICH
     * SECTIONS to examine at construction time, leaving the exact positions within an
     * already-candidate section to be read live, later, whenever that section's budgeted turn
     * came up -- closing the race for a snow-free section, but NOT for one that already had other
     * pre-existing snow (a fresh stack placed into that same section before its real visit was
     * still picked up). John's correction: fairness/narrower exclusions only reduce how likely or
     * how delayed a race is, they cannot establish correctness -- "use a saved-state source ...
     * not an assumption about how soon weather or players can place snow".
     *
     * <p>John, comment 58671: a position-level fix that enumerates every one of a candidate
     * section's 4096 positions eagerly, at construction, is itself unbounded per tick -- many
     * {@code ChunkEvent.Load} firings can land in the same real tick (mass chunk loading), and
     * each one's full enumeration happened synchronously, outside {@link #SECTIONS_PER_TICK}'s
     * budget entirely. The actual, complete fix: at construction, take a cheap, independent COPY
     * of each candidate section's own block storage ({@link LevelChunkSection#getStates()}{@code
     * .copy()} -- a real, existing method; a compact clone of the section's palette/bit-storage,
     * NOT a 4096-position read) via {@link #frozenCandidateSections}. That copy is a true
     * saved-state source: once taken, it cannot reflect anything placed into the live chunk
     * afterward, in that section or any other, so it is both race-free AND safe to expand later,
     * incrementally. The actual, expensive per-position expansion -- iterating a frozen section
     * copy's 4096 local entries and converting whichever are {@code Blocks.SNOW} -- stays fully
     * deferred and budgeted, one frozen section per {@link #workOneUnit()} call, exactly the same
     * per-tick cost model {@link #SECTIONS_PER_TICK} always had.
     */
    static final class ChunkScanJob implements SectionScanBudget.ResumableJob {
        private final Function<ChunkPos, ChunkAccess> activeChunk;
        final ChunkPos pos;
        final ChunkAccess chunk;
        private final List<FrozenSection> frozenSections;
        private int nextIndex;

        /**
         * MINECRAFT-635 (John, comment 58683; Wroosbit, comments 58686/58687): the in-memory
         * {@link #frozenSections} captured here is not by itself durable -- only the "pending"
         * boolean attachment survives a chunk unload/server restart. A job interrupted mid-scan
         * (some sections already converted, others not) whose chunk then saves/unloads before
         * {@link #seal} ever runs would, on reload, reconstruct a brand-new {@code ChunkScanJob}
         * with no memory of the ORIGINAL capture -- recapturing current live state instead, which
         * by then could include fresh snow a player or weather placed into a not-yet-visited
         * section during the gap. That is the same "future snowfall must stay out of scope"
         * violation the rest of this class already closes for ordinary multi-tick scheduling
         * delay, just reopened via save/restart instead of tick delay.
         *
         * <p>The fix: {@link LayeredSlopesAttachments#VANILLA_SNOW_FROZEN_CAPTURE} durably persists
         * the actual frozen section content itself (not merely a boolean), via each section's real
         * {@link PalettedContainer#copy()} re-used verbatim as the attachment's serialized value
         * ({@link FrozenSection#CODEC}, built on vanilla's own ready-made {@link
         * PalettedContainer#codecRW} -- confirmed by direct experiment to round-trip correctly
         * through NBT, no mod bootstrap required). This constructor checks that durable attachment
         * FIRST: a non-empty value means this chunk's job is resuming after an unload/restart, and
         * the durably-persisted capture -- taken at the ORIGINAL construction time, before
         * whatever happened during the gap -- is used verbatim, never re-derived from the
         * (possibly now-contaminated) live chunk. Only when the durable attachment is still empty
         * (this chunk's job has never been queued before) is {@link #frozenCandidateSections}
         * actually called against the live chunk -- and the instant it is, its result is
         * immediately, synchronously persisted to the same durable attachment, before this
         * constructor returns and before the job is ever queued, so there is no window in which an
         * in-memory-only capture could exist and then be lost.
         *
         * <p>Resuming always replays the WHOLE original capture list from index 0, never partial
         * progress -- the existing idempotency safety net ({@link #expandAndConvertFrozenSection}'s
         * own live-state write-gate) already makes re-examining an already-converted position a
         * harmless no-op, so there is no need to durably track which individual positions were
         * already written, only the capture itself.
         *
         * <p>Wroosbit (PR review on d4b8e93): checking {@code durableCapture.isEmpty()} alone
         * cannot tell "this chunk's capture was already taken, and it genuinely found no snow"
         * apart from "this chunk's capture has never been taken at all" -- both read back as an
         * empty list. {@link LayeredSlopesAttachments#VANILLA_SNOW_CAPTURE_TAKEN} resolves that
         * ambiguity directly: it is the thing actually checked here, never the capture list's own
         * emptiness, and is set {@code true} in the same synchronous step as the fresh capture is
         * persisted -- including when that fresh capture is empty -- so a genuinely snow-free
         * chunk's "nothing to capture" decision is itself made durable and is never silently
         * re-derived from live state on a later resume.
         */
        ChunkScanJob(Function<ChunkPos, ChunkAccess> activeChunk, ChunkPos pos, ChunkAccess chunk) {
            this(activeChunk, pos, chunk, durableCapture(chunk));
        }

        /**
         * Builds a job from an already-taken capture. Package-private so no-boot tests can drive
         * the real job without this mod's attachment registry.
         */
        ChunkScanJob(Function<ChunkPos, ChunkAccess> activeChunk, ChunkPos pos, ChunkAccess chunk,
                List<FrozenSection> frozenSections) {
            this.activeChunk = activeChunk;
            this.pos = pos;
            this.chunk = chunk;
            this.frozenSections = frozenSections;
        }

        private static List<FrozenSection> durableCapture(ChunkAccess chunk) {
            boolean captureTaken = chunk.getData(LayeredSlopesAttachments.VANILLA_SNOW_CAPTURE_TAKEN.get());
            if (captureTaken) {
                return chunk.getData(LayeredSlopesAttachments.VANILLA_SNOW_FROZEN_CAPTURE.get());
            }
            List<FrozenSection> fresh = frozenCandidateSections(chunk);
            chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_FROZEN_CAPTURE.get(), fresh);
            chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_CAPTURE_TAKEN.get(), true);
            return fresh;
        }

        /**
         * Stale unless the chunk loaded at this position right now is the very instance this job
         * captured. The lookup never reads a neighbor and never forces a load. Comparing identity,
         * not just "some chunk is loaded here", keeps a job from writing into or sealing a
         * detached instance after its chunk unloaded and loaded again. A stale job is dropped
         * with no work done: the attachment is still "pending", so the next load (or the
         * replacement {@link #enqueue} already queued for it) resumes from the durable capture.
         */
        @Override
        public boolean isStale() {
            return activeChunk.apply(pos) != chunk;
        }

        /**
         * Expands and converts exactly one already-frozen section's worth of content -- never
         * reads the live chunk for this, so a fresh {@code Blocks.SNOW} placed anywhere in this
         * chunk after construction (same section as other frozen content or not) is never seen by
         * this job at all.
         */
        @Override
        public void workOneUnit() {
            if (nextIndex < frozenSections.size()) {
                expandAndConvertFrozenSection(chunk, frozenSections.get(nextIndex));
                nextIndex++;
            }
        }

        /**
         * Only true once every frozen section has actually been expanded and converted. A job
         * with no candidate sections at all (a pre-existing chunk with no snow) is finished the
         * moment it is first inspected by {@link SectionScanBudget#runTick} -- {@link
         * #workOneUnit()} is a no-op for it, but it is still called once, so it costs exactly one
         * budget unit like every other job, never a free pass.
         */
        @Override
        public boolean isFinished() {
            return nextIndex >= frozenSections.size();
        }

        /**
         * Durably seals this chunk's migration decision. Called by {@link #onLevelTick} only once
         * {@link #isFinished()} is true -- sealing any earlier would permanently skip whatever
         * snapshotted positions hadn't been converted yet. Also clears {@link
         * LayeredSlopesAttachments#VANILLA_SNOW_FROZEN_CAPTURE} back to empty and {@link
         * LayeredSlopesAttachments#VANILLA_SNOW_CAPTURE_TAKEN} back to {@code false} (John, comment
         * 58683's fix; Wroosbit's follow-up on {@code VANILLA_SNOW_CAPTURE_TAKEN} itself): once a
         * chunk's migration is permanently decided, there is nothing left to ever resume, and
         * leaving either durable value set would otherwise persist stale state in the save file
         * forever for no reason.
         */
        void seal() {
            chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_MIGRATION_PENDING.get(), false);
            chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_FROZEN_CAPTURE.get(), List.of());
            chunk.setData(LayeredSlopesAttachments.VANILLA_SNOW_CAPTURE_TAKEN.get(), false);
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
     * A candidate section's index, paired with a cheap, independent copy of its block storage
     * taken at capture time. Package-private, not {@code private}: {@code
     * VanillaSnowConversionCaptureTest} constructs a real {@code ChunkAccess} (a {@code
     * ProtoChunk}, buildable no-boot with a manually-registered fake biome -- confirmed by
     * experiment, not assumed) and drives {@link #frozenCandidateSections} directly, inspecting
     * {@link #states} to prove a capture is unaffected by a live mutation made after it was taken
     * -- the real production capture method, not a fake stand-in (John, comment 58671).
     */
    static final class FrozenSection {
        /**
         * MINECRAFT-635 (John, comment 58683): a real, ready-made vanilla Codec, not a hand-rolled
         * position-by-position one -- {@link PalettedContainer#codecRW} is vanilla's own factory
         * for serializing a chunk section's actual block storage (used for real chunk-section NBT
         * persistence), confirmed by direct experiment to encode/decode a {@link
         * PalettedContainer} correctly through {@code NbtOps.INSTANCE} with no mod bootstrap
         * required. This is what makes {@link LayeredSlopesAttachments#VANILLA_SNOW_FROZEN_CAPTURE}
         * possible: the exact same frozen copy {@link #frozenCandidateSections} already takes via
         * {@link LevelChunkSection#getStates()}{@code .copy()} is reused verbatim as the
         * attachment's durable value, with no separate/duplicated capture format to keep in sync.
         */
        static final Codec<FrozenSection> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("sectionIndex").forGetter(frozenSection -> frozenSection.sectionIndex),
                PalettedContainer.codecRW(
                                Block.BLOCK_STATE_REGISTRY,
                                BlockState.CODEC,
                                PalettedContainer.Strategy.SECTION_STATES,
                                Blocks.AIR.defaultBlockState())
                        .fieldOf("states")
                        .forGetter(frozenSection -> frozenSection.states)
        ).apply(instance, FrozenSection::new));

        final int sectionIndex;
        final PalettedContainer<BlockState> states;

        FrozenSection(int sectionIndex, PalettedContainer<BlockState> states) {
            this.sectionIndex = sectionIndex;
            this.states = states;
        }
    }

    /**
     * MINECRAFT-635 (John, comment 58671): captures, ONCE, at {@link ChunkScanJob} construction
     * time (i.e. synchronously inside {@link #onChunkLoad}, before the job is even queued), a
     * cheap, independent COPY of every candidate section's own block storage -- NOT an eager
     * 4096-position enumeration. {@link LevelChunkSection#maybeHas} (a cheap, palette-only check)
     * still skips an entire section whose palette cannot contain {@code Blocks.SNOW} at all;
     * {@link PalettedContainer#copy} (a real, existing method -- a compact clone of the section's
     * palette/bit-storage, not a position-by-position read) is what makes this both correct AND
     * bounded: an earlier version of this fix enumerated exact positions eagerly here instead,
     * which was correct but reintroduced unbounded per-tick cost (many {@code ChunkEvent.Load}
     * firings landing in the same real tick, e.g. mass chunk loading, could each pay a full
     * 4096-position read synchronously, outside {@link #SECTIONS_PER_TICK}'s budget entirely).
     * This capture is bounded by a fixed world constant (max build height) worth of cheap copies,
     * not by how many OTHER chunks happen to be loading, and triggers none of the side effects
     * the write budget exists to bound. At the precise moment this runs, the chunk is still being
     * loaded, not yet interactive, so nothing a player or weather system does can possibly have
     * touched it yet -- a true saved-state source, not a race against gameplay. Once taken, a
     * copy cannot reflect anything placed into the live chunk afterward, in that section or any
     * other, so the actual expensive per-position expansion ({@link #expandAndConvertFrozenSection})
     * stays fully deferred and budgeted, one frozen section per {@link SectionScanBudget} unit,
     * with zero race risk no matter how many ticks it takes.
     */
    static List<FrozenSection> frozenCandidateSections(ChunkAccess chunk) {
        List<FrozenSection> frozen = new ArrayList<>();
        int sectionsCount = chunk.getSectionsCount();
        for (int sectionIndex = 0; sectionIndex < sectionsCount; sectionIndex++) {
            LevelChunkSection section = chunk.getSection(sectionIndex);
            if (section == null || !section.maybeHas(state -> state.is(Blocks.SNOW))) {
                continue;
            }
            frozen.add(new FrozenSection(sectionIndex, section.getStates().copy()));
        }
        return frozen;
    }

    /**
     * The real, expensive, per-tick-budgeted work: expands one already-frozen section's 4096
     * local entries and converts whichever WERE {@code Blocks.SNOW} at capture time -- reading
     * the candidate list from the frozen copy, never the live chunk, so nothing placed into this
     * section (or any other) after capture is ever a candidate.
     *
     * <p>Self-review/Wroosbit (comments 58674/58676): captures the candidate, but every WRITE is
     * still gated on the LIVE cell -- re-read right here, immediately before writing -- exactly
     * matching the frozen state (same block, same layer count). An earlier version wrote
     * unconditionally off the frozen state alone: if a player replaced that exact position (or
     * its snow height legitimately changed) between capture and this section's budgeted turn, the
     * deferred write would have silently overwritten/destroyed whatever is there now with the
     * stale captured conversion -- real data loss, not merely a scope leak. If the live cell no
     * longer matches exactly, that position is skipped -- permanently; it is never reconsidered,
     * since each frozen position is only ever examined this one time.
     *
     * <p>Package-private, not {@code private}: {@code VanillaSnowConversionCaptureTest} drives
     * this directly, no-boot, for the negative case (a live mismatch is skipped before ever
     * touching this mod's own registered block, which cannot be constructed no-boot).
     */
    static void expandAndConvertFrozenSection(ChunkAccess chunk, FrozenSection frozenSection) {
        int baseY = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(frozenSection.sectionIndex));
        ChunkPos chunkPos = chunk.getPos();
        int minX = chunkPos.getMinBlockX();
        int minZ = chunkPos.getMinBlockZ();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int ly = 0; ly < 16; ly++) {
                    BlockState frozenState = frozenSection.states.get(lx, ly, lz);
                    if (!frozenState.is(Blocks.SNOW)) {
                        continue;
                    }
                    pos.set(minX + lx, baseY + ly, minZ + lz);
                    if (pos.getY() <= chunk.getMinBuildHeight() || pos.getY() >= chunk.getMaxBuildHeight()) {
                        continue; // Both the snow and its support must be inside this dimension.
                    }
                    BlockState liveState = chunk.getBlockState(pos);
                    if (!liveState.equals(frozenState)) {
                        // Something changed this exact position since capture (a player's
                        // replacement block, or even a legitimate later snow-height change) --
                        // never overwrite it with the stale captured conversion.
                        continue;
                    }
                    // Support can change independently while this section waits. Use the same
                    // vanilla-style rule as migrated snow's tick, including a converted full stack.
                    // The support is in this column; pass the captured chunk, never a loading Level.
                    BlockPos below = pos.below();
                    if (!LayeredSnowBlock.survivesOn(chunk.getBlockState(below), chunk, below)) {
                        continue;
                    }
                    int vanillaLayers = frozenState.getValue(SnowLayerBlock.LAYERS);
                    int mappedLayers = LayerMath.fromVanillaSnowLayers(vanillaLayers);
                    BlockState converted = LayeredSlopesMod.LAYERED_SNOW_BLOCK.get().defaultBlockState()
                            .setValue(LayeredBlock.ANCHOR, Anchor.FLOOR)
                            .setValue(LayeredSnowBlock.MIGRATED, true)
                            .setValue(LayeredBlock.LAYERS, mappedLayers);
                    chunk.setBlockState(pos, converted, false);
                }
            }
        }
    }

    /**
     * Full, unbounded, synchronous scan of every section in this one chunk -- used directly by
     * tests that want to exercise the conversion without going through the deferred/bounded
     * tick-queue path, and safe to call repeatedly on the same chunk (once converted, a cell is no
     * longer {@code Blocks.SNOW}, so a later call simply finds nothing left to do). The real
     * production path ({@link #onLevelTick}/{@link #runTick}) uses {@link #frozenCandidateSections}
     * instead, with the frozen copies captured once at {@link ChunkScanJob} construction and the
     * real expansion/write work bounded by {@link #SECTIONS_PER_TICK} and resumable across ticks
     * -- see this class's own Javadoc.
     */
    static void convertChunk(ChunkAccess chunk) {
        for (FrozenSection frozenSection : frozenCandidateSections(chunk)) {
            expandAndConvertFrozenSection(chunk, frozenSection);
        }
    }
}
