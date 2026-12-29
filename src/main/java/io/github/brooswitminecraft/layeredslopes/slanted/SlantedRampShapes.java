package io.github.brooswitminecraft.layeredslopes.slanted;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import io.github.brooswitminecraft.layeredslopes.Anchor;

/**
 * Builds the bounded voxel-shape approximation {@code LayeredBlock#getCollisionShape} uses once
 * MINECRAFT-625's slanted reshaping is enabled -- ported from the MINECRAFT-621 prototype's
 * {@code SlantedLayeredBlock#rampShape}, generalized to cover BOTH anchors (the prototype's first
 * slice was floor-anchored only).
 *
 * <p>MINECRAFT-626 round 3 (Wroosbit review on PR #10): John's acceptance requires render and
 * ACTUAL ENTITY COLLISION to track the SAME surface -- the old single-box-per-quadrant
 * approximation (one box per quadrant, reaching only that quadrant's own outer corner) tracked
 * the four resolved corners but not the round-3 eight-triangle cap FAN's center vertex or edge
 * midpoints, so it silently diverged from what the render model now draws. This decomposes the
 * footprint into a grid of boxes instead, each sampling {@link SlantedLayeredGeometry#heightAt}
 * -- the SAME pure function the render fan's own vertex geometry describes (see that method's
 * own doc for why a flat-shaded triangle's GPU-interpolated interior and this barycentric
 * evaluation are the same surface, not two independently-derived approximations) -- at each
 * box's own footprint CENTER. A box cannot tilt to exactly match a triangle, so this is still an
 * approximation, closer than the old one in exchange for more boxes (matching the general
 * pattern vanilla's own sloped-looking collision shapes, like stairs, use: a small number of
 * axis-aligned boxes approximating a non-axis-aligned visual, not an exact mesh).
 *
 * <p>MINECRAFT-626 round 3 (John's follow-up correction): sampling only at each box's own center
 * proves nothing about how far that box can drift from the true surface ELSEWHERE within its own
 * footprint. {@code SlantedLayeredGeometryTest#maxDeviationOfTheGridBoxApproximationFromTheTrueFanSurface}
 * densely samples many points inside each box and measures the actual worst-case gap for several
 * corner configurations, including a deliberately steep/uneven one (round 3 also removed the old
 * {@code MAX_BRIDGE_DELTA} cliff cutoff for the all-LAYERED mean, so corners this far apart are a
 * real reachable case, not just a hypothetical). At a {@code 4x4} grid the measured worst case
 * was ~2.44 sixteenths (~0.15 of a block) -- large enough to plausibly feel like a step. {@value
 * #HIGH_GRID} was chosen after actually measuring several grid sizes for that steep case: a
 * {@code 16x16} grid brings the same worst case down to ~0.6 sixteenths (~4% of a block, well
 * under one LAYERS unit -- this mod's own smallest meaningful height granularity everywhere
 * else), small enough that a vehicle wheel or a walking player should not feel it as a snag.
 * {@code SlantedLayeredGeometryTest#sharedEdgeAgreesBetweenTwoCellsWithDifferentOwnHeightsForFloor}/
 * {@code ...ForCeiling} separately confirm that two adjacent cells' fan surfaces agree exactly
 * along their shared edge (not just that each cell's own box approximation matches its own fan),
 * for both anchors.
 *
 * <p>MINECRAFT-626 round 4 (John, post-release v0.5.3/v0.5.4 Zippy previews): the {@code 16x16}
 * grid's own box-union-plus-{@link VoxelShape#optimize()} cost is real, measurable per-call CPU
 * (confirmed by John's own JVM samples pinned directly to this class's join loop and {@code
 * optimize()}), and a plain per-configuration cache ({@link #CACHE}, round 4's first attempt)
 * does not help when real generated terrain mostly produces DISTINCT corner configurations per
 * block (every cell's four corners depend on its own specific neighbors, which vary continuously
 * across natural terrain) -- most real cold calls still pay the full grid cost. This method
 * ({@code buildUncached}) now reduces that COLD cost itself in two ways, applied in order, each
 * verified against real measurements rather than assumed to help (see
 * {@code SlantedRampShapesTest#coldCollisionBuildStaysWithinItsOwnSeparateBudget}):
 * <ol>
 *   <li>A perfectly flat configuration (all five of the center and four corners equal --
 *       unbridged ground, or four neighbors that all happen to resolve to the exact same height)
 *       skips grid construction ENTIRELY and returns a single full-footprint box -- the common
 *       case of flat, unbridged terrain pays none of this class's cost at all.</li>
 *   <li>Otherwise the grid resolution is {@link SlantedSlopesConfig#collisionGridSize} (round 16)
 *       for the common case, replacing the earlier spread-adaptive {@link #LOW_GRID}/{@link
 *       #HIGH_GRID} choice -- but round 17 escalates ONE cell past that configured value, via
 *       {@link #effectiveGrid}, when that cell's own spread would otherwise exceed {@link
 *       #FIDELITY_GUARD_SIXTEENTHS}; see that method's own doc. The grid is therefore PER-CELL
 *       adaptive, not applied uniformly to every cell. Within whichever grid results, consecutive
 *       boxes along a row whose height stays within a merge tolerance of each other are merged
 *       into one wider box before the union, cutting the number of {@code
 *       Shapes.joinUnoptimized} calls {@code optimize()} must later simplify -- round 15 widened
 *       this tolerance (see {@link #MAX_MERGED_RISER_SIXTEENTHS}'s own doc) specifically to also
 *       cut the number of distinct riser boundaries a climbing entity's real step-up resolution
 *       has to cross one tick at a time, but {@link #buildUncached}'s own production call passes
 *       {@code mergeTolerance=0.0}, not {@link #MAX_MERGED_RISER_SIXTEENTHS} -- round 15's widened
 *       merge is NOT active in the real collision path today (round 17/18: the per-cell adaptive
 *       grid fixes the real step-up stutter on its own, and the widened merge was found to
 *       actively worsen an escalated cell's own fidelity rather than merely being unneeded, so
 *       production no longer relies on it). Only the zero-tolerance case -- an exact tie, common
 *       even within an uneven configuration since {@link SlantedLayeredGeometry#heightAt} is
 *       locally planar within each of the fan's eight triangles -- still merges in the real path;
 *       {@link #buildWithGrid}'s {@code mergeTolerance} parameter lets tests exercise the wider
 *       round-15 behavior directly for comparison, but production does not.</li>
 * </ol>
 *
 * <p>{@link LayeredBlock#getShape} (light occlusion, the block-outline cosmetic box, and similar
 * non-collision uses -- see that method's own doc for the real call sites checked before this
 * split) no longer calls into this grid machinery AT ALL: it uses {@link #lightOcclusionShape}, a
 * single O(1) bounding box, since none of those callers need (or, for the outline box, even
 * visually benefit from) fan-level accuracy. Only {@link LayeredBlock#getCollisionShape} -- the
 * shape an entity actually, physically collides with -- pays for {@link #build}'s grid.
 *
 * <p>For a floor-anchored cell each box runs from the floor (y=0) up to its sampled height. For a
 * ceiling-anchored cell it is the mirror image: each box runs from its sampled height down to the
 * ceiling (y=16), i.e. from {@code 16-height} up to 16 -- matching {@code LayerMath.minY(true,
 * layers) == 16-layers}, so a fully-filled ceiling corner (height 16) and a fully-filled floor
 * corner (height 16) both resolve to the same full-height box, exactly like the stock flat shapes
 * already agree at layers=16.
 */
public final class SlantedRampShapes {
    private SlantedRampShapes() {}

    /**
     * MINECRAFT-626 round 16: {@link #buildUncached} no longer chooses between these two based on
     * {@link #spread}/{@link #LOW_SPREAD_THRESHOLD} -- the grid is now {@link
     * SlantedSlopesConfig#collisionGridSize} (default {@value
     * SlantedSlopesConfig#DEFAULT_COLLISION_GRID_SIZE}) for the common case, chosen for the real
     * server/client collision-shape agreement reasons that config's own doc explains. Round 17
     * added a PER-CELL escalation on top ({@link #effectiveGrid}), so the grid actually used is
     * no longer uniform across every cell either, just configured-by-default. Kept (not deleted)
     * as named reference points for the OLD fixed sizes round 3/4 measured and chose between --
     * {@code CollisionStepHeightTest} still exercises them directly to bound raw (pre-merge)
     * per-sample step size at those two specific resolutions.
     */
    public static final int LOW_GRID = 4;
    /** See {@link #LOW_GRID}'s own doc -- the OLD default for a configuration steeper than {@link #LOW_SPREAD_THRESHOLD}, before round 16 made the grid configurable (and round 17 made it per-cell adaptive on top of that). */
    public static final int HIGH_GRID = 16;
    /**
     * See {@link #LOW_GRID}'s own doc -- no longer read by {@link #buildUncached} since round 16,
     * kept as the threshold {@code CollisionStepHeightTest} still measures {@link #LOW_GRID}/
     * {@link #HIGH_GRID} against. Spread (sixteenths) at or under which {@link #LOW_GRID} alone
     * already keeps the grid-approximation deviation comfortably small: {@code LOW_GRID}'s
     * measured worst-case deviation scales with the configuration's own spread (deviation is
     * bounded by the local height gradient within a box, which itself scales with spread), so a
     * spread this much smaller than the ~14-sixteenth case round 3 measured keeps the
     * proportionally-scaled deviation well under one LAYERS unit too.
     */
    public static final double LOW_SPREAD_THRESHOLD = 4.0;

    /**
     * MINECRAFT-626 round 15 (John, real-movement reproduction at the 4/8/12-sandstone-into-
     * stone ramp from comment 57981): vanilla's own real step-up algorithm (confirmed via a
     * reflection-driven call into {@code Entity}'s real {@code collectCandidateStepUpHeights}/
     * {@code collideWithShapes}, not a reimplementation -- see {@code
     * RealMovementStepUpSimulator}) only considers the riser boundaries reachable within ONE
     * tick's attempted horizontal movement, then advances up to the FIRST one it hits -- so
     * {@link #HIGH_GRID}'s own fine 1/16-block-wide boxes, even though EVERY individual riser
     * measures far under the 0.6-block auto-step threshold (confirmed separately by {@code
     * CollisionStepHeightTest}), each cost their OWN separate tick to climb near a steep
     * transition (a {@code FULL}-override corner meeting a solid full block): the real simulation
     * measured 15-16 consecutive ticks advancing only 1/16 block each, matching John's reported
     * "small/repeated advances" almost exactly in location.
     *
     * <p>This bounds how far apart the HIGHEST and LOWEST sampled columns absorbed into one
     * row-merged box (see the merge loop in {@link #buildUncached}, which tracks the run's own
     * running min/max as it extends -- not just each new column against the run's first sample,
     * which a first version of this fix used and a real measurement caught the gap in: a run that
     * dips well below its first sample before climbing back up can have every step individually
     * stay within tolerance of the FIRST sample while its own middle column's true height is
     * actually much farther from what the run ends up committing to) are allowed to be before a
     * new box starts -- fewer, taller risers (each still far under the real 9.6-sixteenth
     * auto-step threshold) means vanilla's step-up algorithm needs far fewer ticks to cross the
     * same climb.
     *
     * <p>Chosen by actually measuring both sides of the real tradeoff this creates (fewer/taller
     * risers helps climbing, but widens how far a merged box's committed height can sit from the
     * true fan surface at some OTHER point in its own footprint -- the exact concern round 3
     * rejected {@link #LOW_GRID} over), not picked blind: at the real 4/8/12-sandstone-into-stone
     * configuration, {@code 1.0} still left a brief stutter (several ticks dropping well under
     * the intended step); {@code 1.2} cleared it completely -- the real ramp walk measured
     * EXACTLY 17 ticks, identical to Slanted OFF's own tick count and per-tick trace, both
     * forward and in reverse -- while a broad sweep of real {@link #build} output (collision TOP
     * at a point is the MAX across every box actually covering it, since {@code optimize()} can
     * restructure a union into overlapping-footprint stacked slabs -- round 7's own note; checking
     * any single box's own height in isolation undercounts real deviation) measured its worst
     * case at 2.0 sixteenths -- comfortably under round 3's own already-rejected {@code LOW_GRID}
     * bound (~2.44 sixteenths). See {@code SandstoneRampMovementTest} (the real-movement
     * reproduction and fix verification, including reverse/diagonal traversal and a non-crest
     * control) and {@code CollisionMergeDeviationTest} (the deviation measurement) for these
     * numbers as permanent, enforced regressions, not just this comment's record of how the
     * constant was chosen.
     *
     * <p>MINECRAFT-626 round 17/18: this value is no longer what the real production collision
     * path builds with -- {@link #buildUncached} calls {@link #buildWithGrid} with {@code
     * mergeTolerance=0.0}, not this constant, because a later measurement found this widened
     * merge actively WORSENS fidelity once a cell has been escalated past the configured grid
     * (see {@link #effectiveGrid}'s own doc), not merely "unneeded" at the coarse default. This
     * constant, and the 17-tick/2.0-sixteenth numbers above, describe round 15's own
     * now-superseded fix as it was measured at the time -- kept so {@link #buildWithGrid} can
     * still exercise that exact historical behavior directly for comparison (see {@code
     * SandstoneRampMovementTest#gridSizeComparisonAcrossBothAxes}), not because production relies
     * on it today.
     */
    public static final double MAX_MERGED_RISER_SIXTEENTHS = 1.2;

    /**
     * MINECRAFT-626 round 4 (first attempt): a plain per-configuration cache. Kept -- it still
     * helps the real cases it was always going to help (repeated identical configurations, e.g.
     * flat stretches or a shared slope angle recurring across many cells) -- but is no longer the
     * ONLY mitigation, since {@link #buildUncached} on its own now also bounds the COLD-build
     * cost that dominates when most calls genuinely are distinct configurations.
     */
    private static final Cache<ShapeKey, VoxelShape> CACHE = CacheBuilder.newBuilder().maximumSize(4096).build();

    /**
     * MINECRAFT-626 round 18: {@code configuredGrid} is part of this key, not just {@code anchor}/
     * {@code corners}/{@code ownHeight} -- see {@link #build}'s own doc for why a cache keyed
     * without it would silently keep serving a shape built under a resolution a later config
     * reload has already superseded.
     */
    private record ShapeKey(Anchor anchor, CornerHeights.ResolvedCorners corners, double ownHeight, int configuredGrid) {
    }

    /**
     * MINECRAFT-626 round 11 (John, v0.5.6 Zippy "W-only" data -- a crest-area movement stutter,
     * plus the whole capture running ~3x slower in wall time than its own tick count, position
     * updates arriving batched): asked for "targeted client-tick instrumentation that separates
     * movement clipping from packet/tick batching" as an alternative to a fix, if the two effects
     * can't be cleanly separated by pure analysis alone. {@link CollisionStepHeightTest} bounds
     * collision-step height for the SAME-LEVEL, shared-edge, single-material cases it covers (see
     * that class's own doc for exactly what it does and does NOT rule out -- it does not exercise
     * a material join or a staggered-Y boundary, so it is not a general refutation of movement-
     * clipping for every possible configuration, including whatever John's specific Zippy crest
     * actually is). This counter is a SEPARATE, independent diagnostic -- a direct, live
     * measurement of how much real CPU time this class's own COLD (cache-miss) builds consume
     * within the CURRENT server tick, which {@link LayeredSlopesMod} reads and logs once per tick
     * if it's large enough to plausibly explain a tick running over budget. {@link #build}'s own
     * round-4 cache means this is near-zero for terrain already visited (repeat hits are cheap);
     * it only grows when a tick's work touches BLOCKS whose corner configuration has never been
     * resolved before -- exactly what a moving entity's collision sweep does continuously while
     * advancing across not-yet-visited terrain, and exactly the scenario {@code
     * SlantedRampShapesTest#coldCollisionBuildStaysWithinItsOwnSeparateBudget} already measures
     * the PER-CALL cost of (consistently tens of milliseconds per cold call, unchanged since round
     * 7) -- a handful of such calls within one 50ms tick budget is already enough to blow it. This
     * makes that cost VISIBLE on a live server, in real time, as a genuine, measured, plausible
     * CONTRIBUTOR -- it is diagnostic evidence that this cost exists and could plausibly matter,
     * not proof of what actually caused the slowdown in John's specific Zippy session, which this
     * round's measurements (taken on a {@code GameTestServer} scene) were never positioned to
     * establish on their own.
     *
     * <p>MINECRAFT-626 round 12 (self-review on PR #14 @ 482b9e8): the first version of this
     * counter was a single process-wide {@code AtomicLong}, written by WHATEVER thread happened
     * to be building a shape (the main server thread, a lighting worker, a chunk-render worker
     * off a client's own thread, ...) and then read/reset at server tick-end -- so a reported
     * value was not actually attributable to "864.8ms spent inside ONE server tick" at all; it
     * could have summed work from several threads and/or ticks that merely happened to be drained
     * together. Two separate fixes, both required (scoping alone without thread-attribution would
     * still double-count a concurrent non-server-tick builder; thread-attribution alone without a
     * provable tick window would still blur multiple ticks together):
     * <ol>
     *   <li><b>Thread attribution:</b> {@link #beginServerTick} records {@code
     *       Thread.currentThread()} as {@link #currentTickThread} -- called from {@code
     *       ServerTickEvent.Pre}, which only ever fires on the real server main thread (NeoForge's
     *       own contract for that event, the same thread {@code
     *       ServerChunkCache#getChunkNow}'s existing {@code Thread.currentThread() !=
     *       this.mainThread} check in {@link CornerHeights}'s class doc relies on elsewhere in
     *       this ticket). {@link #build}'s cold-miss path only adds to the counter when {@code
     *       Thread.currentThread() == currentTickThread} at the MOMENT the build finishes -- a
     *       lighting/chunk-render/any other worker thread's cold builds are excluded entirely,
     *       not merged in.</li>
     *   <li><b>Tick-window scoping:</b> the counter resets to zero INSIDE {@link #beginServerTick}
     *       itself, i.e. at the real {@code ServerTickEvent.Pre} boundary that starts the next
     *       tick -- not at some later, looser point. {@link #currentTickColdBuildNanos} only ever
     *       PEEKS (never resets), so {@code ServerTickEvent.Post} reading it cannot itself smear
     *       the window: the window is fully defined by the {@code Pre}-to-{@code Pre} span, and
     *       {@code Post} is strictly inside it.</li>
     * </ol>
     * Together these mean a reported value is provably "server-main-thread work that happened
     * between this tick's own {@code Pre} and whenever it's read" -- a real, attributable single-
     * tick measurement, not an ambient cross-thread/cross-tick sum.
     *
     * <p>MINECRAFT-626 round 13 (self-review on PR #14 @ 29e5f7f): even with thread attribution
     * and a real {@code Pre}-scoped reset, a build whose {@code start}/finish straddles a
     * {@link #beginServerTick} reset would get charged WHOLLY to whichever tick happened to be
     * current when it finished, not the one most of its time was actually spent in. Investigated
     * whether this can happen through genuine mid-call preemption first, rather than assuming it
     * and patching blindly: {@link #build}'s cold path is a synchronous, single-threaded
     * computation with no yield point, and {@link #beginServerTick} is only ever invoked from
     * {@code ServerTickEvent.Pre} on that SAME main thread -- so true reentrant interruption
     * (the main thread calling into {@code beginServerTick} while it is itself still inside a
     * {@code build} call further up its OWN call stack) cannot happen; one thread cannot be in
     * two places in its own call stack at once. The actually reachable mechanism is different
     * and more mundane: NeoForge dispatches every registered listener for ONE {@code
     * ServerTickEvent.Pre} firing in sequence on that main thread, and this class's own listener
     * is not guaranteed to run first -- if some OTHER mod's earlier-dispatched {@code Pre}
     * handler (or any other main-thread code that happens to run between two {@code Pre}
     * dispatches) triggers a cold build before THIS class's {@link #beginServerTick} has run for
     * the new tick, that build still sees the PREVIOUS tick's thread/generation markers, and
     * would be silently folded into a bucket that no longer corresponds to when it actually ran.
     * {@link #currentTickGeneration} makes this provable rather than assumed: it increments on
     * every {@link #beginServerTick} call, and a cold build snapshots it at the START of timing,
     * then compares the snapshot against the live value again once the build finishes -- if they
     * differ, this build's own generation changed while it was running (whatever the specific
     * cause), so its duration is NOT added to {@link #COLD_BUILD_NANOS_THIS_TICK} (which would
     * misattribute it to a tick it doesn't belong to) but instead counted in {@link
     * #BOUNDARY_CROSSING_COLD_BUILDS} -- visibly flagged as "a cold build happened across a tick
     * boundary and isn't cleanly attributable," per this ticket's standing rule to never silently
     * assign work to the wrong bucket. A boundary-crossing build is rare and, when it happens, by
     * construction mostly ran during the tick it STARTED in -- discarding it from the per-tick
     * total is the conservative direction (it can only make a reported tick total an
     * UNDERCOUNT, never an overcount that overstates this round's own diagnosis).
     *
     * <p>MINECRAFT-626 round 14 (self-review on PR #14 @ 7b4f257): round 13 closed the case of a
     * build straddling a reset from its OWN perspective, but left the mirror case open: a cold
     * build dispatched by some OTHER main-thread {@code Pre} listener that runs BEFORE this
     * class's own {@link #beginServerTick} (the exact listener-ordering gap round 13's own doc
     * already identified) completes entirely within the PRIOR generation -- its own start/finish
     * generations match, so round 13's check correctly does NOT flag it as a boundary crossing --
     * and gets added, correctly, to {@link #COLD_BUILD_NANOS_THIS_TICK} for that prior
     * generation. The gap: if {@code ServerTickEvent.Post} (which reads this value, once, per
     * tick) had ALREADY fired for that prior tick before this extra time was added -- e.g. this
     * extra cold build happened in the brief window between the previous tick's own {@code Post}
     * and the FOLLOWING {@code Pre} -- that time is real, correctly attributed to the generation
     * it belonged to, but simply never gets read by anything before {@link #beginServerTick}
     * unconditionally zeroes the counter for the new tick, silently erasing it with no record.
     *
     * <p>Fixed by making the read/reset relationship symmetric instead of "reset blindly
     * overwrites whatever is there": {@link #currentTickColdBuildNanos} now DRAINS (reads, then
     * resets to zero) rather than merely peeking, so once {@code Post} reads a tick's total, the
     * counter is immediately back to a clean zero for anything that happens afterward in that
     * same (still-current) generation -- removing the ambiguity a pure peek had between "this
     * value was already reported" and "this value accumulated after the last report and is
     * about to be lost." {@link #beginServerTick} itself now also drains the counter (instead of
     * blindly setting it to zero) and, if that drain comes back nonzero -- meaning real,
     * correctly-attributed time from the generation just ending was never read by anything --
     * folds it into {@link #BOUNDARY_CROSSING_COLD_BUILDS} (the same visible-exclusion tally
     * round 13 introduced, now covering this case too) rather than discarding it unrecorded. The
     * two mechanisms together mean no real cold-build time can vanish between (a) whatever reads
     * {@link #currentTickColdBuildNanos}, (b) an earlier-dispatched sibling {@code Pre} listener
     * (or any other main-thread code) adding more time afterward, and (c) this class's own next
     * {@link #beginServerTick} reset -- every nanosecond this class ever adds to the counter is
     * either eventually read by a real caller or counted as an excluded boundary crossing, never
     * silently dropped.
     */
    private static final AtomicLong COLD_BUILD_NANOS_THIS_TICK = new AtomicLong();

    /**
     * Incremented by every {@link #beginServerTick} call; see this field group's {@link
     * #COLD_BUILD_NANOS_THIS_TICK} doc for what this is actually for (detecting whether a cold
     * build's own start and finish fall in the same tick-window, not just the counter it feeds).
     */
    private static final AtomicLong CURRENT_TICK_GENERATION = new AtomicLong();

    /**
     * Count of cold builds whose start and finish straddled a {@link #beginServerTick} reset --
     * see {@link #COLD_BUILD_NANOS_THIS_TICK}'s own doc. Peeked and reset by {@link
     * #currentTickBoundaryCrossingCount} the same way the time counter is; a nonzero value most
     * ticks is not itself alarming (see that doc for why discarding is the safe direction), but a
     * persistently nonzero value would mean this diagnostic's own per-tick totals are regularly
     * undercounting and should not be read as a tight upper bound.
     */
    private static final AtomicLong BOUNDARY_CROSSING_COLD_BUILDS = new AtomicLong();

    /**
     * The thread {@link #beginServerTick} most recently recorded as the server main thread --
     * {@code volatile}, not {@code AtomicReference}, since it is written from exactly one place
     * ({@code ServerTickEvent.Pre}, itself only ever fired on that same main thread, so there is
     * no actual concurrent-write race to guard against) and read from many; {@code volatile}
     * alone gives every reader the latest value. {@code null} until the first real server tick
     * ever starts, which correctly excludes any cold build that happens before that (e.g. during
     * registration) from ever being attributed to a tick.
     */
    private static volatile Thread currentTickThread;

    /**
     * Called once per server tick from {@code ServerTickEvent.Pre} (see this field group's own
     * doc on {@link #COLD_BUILD_NANOS_THIS_TICK} for why this specific event, and why resetting
     * HERE rather than at tick-end is what makes the measurement a real tick-scoped window).
     *
     * <p>MINECRAFT-626 round 14: DRAINS (not blindly zeroes) {@link #COLD_BUILD_NANOS_THIS_TICK}
     * before starting the new tick's window -- see that field's own doc. Whatever the drain comes
     * back with is real, correctly-attributed cold-build TIME from the generation just ending
     * that nothing ever read; it is folded into {@link #BOUNDARY_CROSSING_COLD_BUILDS} for the
     * NEW tick (the next thing that will actually get read) rather than discarded. {@link
     * #BOUNDARY_CROSSING_COLD_BUILDS} itself is plainly reset here, not drained-and-refolded the
     * same way: it is already just a diagnostic COUNT, not measured time, and folding an unread
     * count into itself indefinitely would make a single missed read self-perpetuate forever
     * (every later reset would find its own just-created leftover and recreate it again) --
     * exactly the kind of misleading, unbounded noise this diagnostic is meant to avoid, not
     * produce. Losing a stale diagnostic COUNT if something unusual prevents it from ever being
     * read is an acceptable trade this class does not need to protect against the same way it
     * protects real measured nanoseconds.
     */
    public static void beginServerTick() {
        currentTickThread = Thread.currentThread();
        long unreadNanos = COLD_BUILD_NANOS_THIS_TICK.getAndSet(0L);
        BOUNDARY_CROSSING_COLD_BUILDS.set(0L);
        CURRENT_TICK_GENERATION.incrementAndGet();
        if (unreadNanos > 0) {
            BOUNDARY_CROSSING_COLD_BUILDS.incrementAndGet();
        }
    }

    /**
     * DRAINS (reads, then resets to zero -- round 14; see {@link #COLD_BUILD_NANOS_THIS_TICK}'s
     * own doc for why a pure peek left a silent-drop gap) the cold-build time attributed to the
     * CURRENT tick's server-main-thread work so far. Package-private is NOT enough here -- {@code
     * LayeredSlopesMod} (a different package) is the one real caller, once per tick -- so this is
     * public, but intentionally undocumented as part of this class's stable API: it exists for
     * that tick-end diagnostic alone, not as something a consumer mod should read (calling it
     * more than once per tick would make the second call see zero, by design -- it drains).
     */
    public static long currentTickColdBuildNanos() {
        return COLD_BUILD_NANOS_THIS_TICK.getAndSet(0L);
    }

    /** DRAINS (round 14) the count of boundary-crossing cold builds excluded this tick -- see {@link #COLD_BUILD_NANOS_THIS_TICK}'s own doc. */
    public static long currentTickBoundaryCrossingCount() {
        return BOUNDARY_CROSSING_COLD_BUILDS.getAndSet(0L);
    }

    /**
     * The generation {@link #beginServerTick} most recently set -- package-private so {@code
     * SlantedRampShapesColdBuildCounterTest} can snapshot it the same way {@link #build}'s own
     * cold-miss path does, to directly construct a boundary-crossing scenario via {@link
     * #attributeColdBuildTime} rather than needing a real race between threads (which this
     * class's own doc already establishes isn't how a boundary crossing actually happens here).
     */
    static long currentGeneration() {
        return CURRENT_TICK_GENERATION.get();
    }

    /**
     * The actual attribution decision {@link #build}'s cold-miss path makes, pulled out
     * (package-private, not inlined in the lambda) so it is directly testable with synthetic
     * inputs -- same reason round 7's {@code unionBalanced} became package-private: a real
     * thread/generation RACE is not something a deterministic unit test can reliably reproduce by
     * timing alone, but the DECISION this method makes given an already-straddled start/end state
     * is exactly reproducible by just calling it with the inputs that state would have produced.
     */
    static void attributeColdBuildTime(long elapsedNanos, Thread buildThread, long startGeneration) {
        boolean sameThread = buildThread == currentTickThread;
        boolean sameGeneration = CURRENT_TICK_GENERATION.get() == startGeneration;
        if (sameThread && sameGeneration) {
            COLD_BUILD_NANOS_THIS_TICK.addAndGet(elapsedNanos);
        } else if (sameThread) {
            BOUNDARY_CROSSING_COLD_BUILDS.incrementAndGet();
        }
    }

    /**
     * The ramp shape for {@code corners}, anchored as given, with this cell's own unadjusted
     * {@code ownHeight} (the fan's center vertex).
     *
     * <p>MINECRAFT-626 round 18 (Wroosbit review on PR #15 @ d9812ba, confirming exactly the
     * concern John raised when requesting review): {@link #CACHE} was keyed on {@code (anchor,
     * corners, ownHeight)} alone, with no grid resolution in the key at all -- a cell already
     * cached under one {@link SlantedSlopesConfig#collisionGridSize} would silently keep
     * returning that STALE shape after an admin reloaded the config to a different resolution,
     * since the key never changed to signal the cache the old entry no longer applies. The fix is
     * to make the resolution part of what identifies a cache entry, same as {@code anchor}/
     * {@code corners}/{@code ownHeight} already do: read {@link
     * SlantedSlopesConfig#collisionGridSize} exactly ONCE here (not separately inside {@link
     * #buildUncached}, which would let the key and the actual built shape disagree if a reload
     * landed in the gap between two separate reads of that same volatile field) and thread that
     * one value through both the key and the build itself. A reload that changes the configured
     * grid now simply looks like a different key -- cells already built under a resolution no
     * longer current end up re-cached under the new one on their next query, with Guava's own
     * {@code maximumSize} eviction reclaiming the now-stale entries over time rather than needing
     * a separate bulk-invalidation pass on every reload (most reloads do not change this value at
     * all, so most warm entries keep hitting exactly as before).
     */
    public static VoxelShape build(Anchor anchor, CornerHeights.ResolvedCorners corners, double ownHeight) {
        int configuredGrid = SlantedSlopesConfig.collisionGridSize();
        ShapeKey key = new ShapeKey(anchor, corners, ownHeight, configuredGrid);
        try {
            return CACHE.get(key, () -> {
                var metrics = LayeredShapeMetrics.instance();
                var sample = metrics.beginCold();
                long startGeneration = CURRENT_TICK_GENERATION.get();
                long start = System.nanoTime();
                VoxelShape shape = buildUncached(anchor, corners, ownHeight, configuredGrid);
                long elapsedNanos = System.nanoTime() - start;
                attributeColdBuildTime(elapsedNanos, Thread.currentThread(), startGeneration);
                if (sample != null) {
                    int actualGrid = spread(corners, ownHeight) == 0.0 ? 0 : effectiveGrid(corners, ownHeight, configuredGrid);
                    metrics.finishCold(sample, actualGrid, CACHE.size());
                }
                return shape;
            });
        } catch (ExecutionException e) {
            throw new IllegalStateException("failed to build slanted ramp shape for " + key, e.getCause());
        }
    }

    /**
     * A single O(1) bounding box spanning this cell's overall slope range -- for {@link
     * LayeredBlock#getShape}'s light-occlusion/cosmetic-outline uses, which do not need (or
     * benefit from) {@link #build}'s fan-accurate grid. For a floor cell: floor (y=0) up to the
     * HIGHEST of the center and four corners (treating the cell as "as solid as its tallest
     * point" -- the conservative direction for light occlusion, which otherwise is the one stock
     * per-layer-count full-cell occlusion already assumes). Mirrored for a ceiling cell.
     */
    public static VoxelShape lightOcclusionShape(Anchor anchor, CornerHeights.ResolvedCorners corners, double ownHeight) {
        double highest = max5(corners.nw(), corners.ne(), corners.sw(), corners.se(), ownHeight);
        return anchor.isCeiling()
                ? Block.box(0, 16 - highest, 0, 16, 16, 16)
                : Block.box(0, 0, 0, 16, highest, 16);
    }

    /** The spread (max minus min, sixteenths) across this configuration's center and four corners -- how UNEVEN it actually is. */
    static double spread(CornerHeights.ResolvedCorners corners, double ownHeight) {
        return max5(corners.nw(), corners.ne(), corners.sw(), corners.se(), ownHeight)
                - min5(corners.nw(), corners.ne(), corners.sw(), corners.se(), ownHeight);
    }

    private static double max5(double a, double b, double c, double d, double e) {
        return Math.max(Math.max(Math.max(a, b), Math.max(c, d)), e);
    }

    private static double min5(double a, double b, double c, double d, double e) {
        return Math.min(Math.min(Math.min(a, b), Math.min(c, d)), e);
    }

    /**
     * MINECRAFT-626 round 3's own already-rejected {@code LOW_GRID} worst-case deviation from the
     * true fan surface (~2.44 sixteenths) -- the bound {@link #effectiveGrid} escalates to stay
     * under, and the same bound {@code CollisionMergeDeviationTest} enforces across its own broad
     * sweep. Shared so the two can never drift apart: the production escalation and the test that
     * verifies it mean the exact same number.
     */
    static final double FIDELITY_GUARD_SIXTEENTHS = 2.44;

    private static VoxelShape buildUncached(Anchor anchor, CornerHeights.ResolvedCorners corners, double ownHeight, int configuredGrid) {
        // MINECRAFT-626 round 16 (John's implementation direction): the grid resolution is now
        // server-admin-configurable ({@link SlantedSlopesConfig#collisionGridSize}, default 3) --
        // see that config's own doc for why, and {@link #buildWithGrid} for the actual box
        // construction, factored out so {@code CollisionMergeDeviationTest}/{@code
        // SandstoneRampMovementTest} can directly compare grid sizes 2/3/4 (and {@link
        // #MAX_MERGED_RISER_SIXTEENTHS}'s own round-15 merge, independently or combined) against
        // each other with real inputs, not just the one value this round's config happens to be
        // set to right now.
        //
        // <p>Round 17 (John's decision): the configured grid stays the fast common path, but
        // {@link #effectiveGrid} can escalate ONE cell past it when that cell's own spread would
        // otherwise blow past {@link #FIDELITY_GUARD_SIXTEENTHS} -- see its own doc for why this
        // check is cheap enough to run on every query. mergeTolerance is 0 here, not {@link
        // #MAX_MERGED_RISER_SIXTEENTHS}: John's own "no reliance on the X-only merge" is not just
        // "unneeded" at grid 2-4 (confirmed inert there), it is actively HARMFUL once a cell has
        // been escalated to a finer grid -- a real measurement found the round-15 merge pushes an
        // escalated cell's own worst-case deviation from 2.17 sixteenths (comfortably under the
        // guard) up to 3.2 (over it), because merging commits a wider run to its LAST column's
        // height, which is a coarser approximation than the finer grid was escalated to provide.
        // The hybrid grid approach stands on its own; the merge logic stays in {@link
        // #buildWithGrid} only so tests can still exercise it directly for comparison.
        //
        // <p>Round 18: {@code configuredGrid} is now a PARAMETER, not read from {@link
        // SlantedSlopesConfig} in here -- {@link #build} reads it exactly once and threads it
        // through to both the cache key and this method, so the key a shape is cached under and
        // the resolution it was actually built at can never disagree, even if a config reload
        // lands in the gap between what would otherwise be two separate reads of that same
        // volatile field.
        int grid = effectiveGrid(corners, ownHeight, configuredGrid);
        return buildWithGrid(anchor, corners, ownHeight, grid, 0.0);
    }

    /**
     * MINECRAFT-626 round 17 (John's decision, following round 16's finding that 2x2/3x3/4x4 all
     * fix the real step-up stutter but ALL fail the existing broad-sweep fidelity guard on
     * degenerate single-cell configurations -- flat corners against a sharply different {@code
     * ownHeight} -- while only grid&ge;8 satisfies that guard but brings back some of the
     * original stutter): keep the configured grid as the fast, common path for every ordinary
     * cell, and ONLY escalate the one cell whose own configuration actually risks the guard.
     *
     * <p>Detecting that risk does NOT require building the shape and sampling it against {@link
     * SlantedLayeredGeometry#heightAt} the way {@code CollisionMergeDeviationTest}'s own broad
     * sweep does -- round 16's sweep data showed {@code spread / grid} is already a safe (never an
     * under-) estimate of that sampled worst-case deviation at every grid size checked (2 through
     * 16), so comparing it against {@link #FIDELITY_GUARD_SIXTEENTHS} is one division against a
     * value ({@link #spread}) this method already needs to compute to build the shape at all --
     * no sweep over sample points on the common path, exactly as required. When that estimate
     * exceeds the guard, this escalates to the SMALLEST grid whose own {@code spread / grid}
     * estimate comes back under it, rather than jumping straight to a fixed, much finer fallback
     * -- most escalations need only a small bump, not the grid=8 round 16 measured as sufficient
     * for the worst possible spread (16).
     */
    static int effectiveGrid(CornerHeights.ResolvedCorners corners, double ownHeight, int configuredGrid) {
        double spread = spread(corners, ownHeight);
        if (spread <= 0.0) {
            return configuredGrid;
        }
        double estimatedDeviation = spread / configuredGrid;
        if (estimatedDeviation <= FIDELITY_GUARD_SIXTEENTHS) {
            return configuredGrid;
        }
        int requiredGrid = (int) Math.ceil(spread / FIDELITY_GUARD_SIXTEENTHS);
        return Math.max(configuredGrid, requiredGrid);
    }

    /**
     * The actual collision-box construction, with BOTH the grid resolution and the round-15
     * riser-merge tolerance as explicit parameters -- package-private so tests can directly
     * compare combinations ({@code grid=2/3/4} with merging on or off) against real production
     * inputs, rather than only observing whatever {@link #buildUncached} currently reads from
     * config. {@code mergeTolerance=0} reduces the merge step to its original round-4 behavior
     * (exact ties only), letting a test isolate "does the grid size ALONE fix this" from "does
     * the round-15 merge contribute anything on top of a given grid size."
     */
    static VoxelShape buildWithGrid(Anchor anchor, CornerHeights.ResolvedCorners corners, double ownHeight, int grid, double mergeTolerance) {
        boolean ceiling = anchor.isCeiling();
        double spread = spread(corners, ownHeight);
        if (spread == 0.0) {
            // Perfectly flat (every one of the center and four corners agrees): the whole
            // footprint is one height, so it is one box, with none of this class's grid cost.
            return singleBox(0, 0, 16, 16, ceiling, ownHeight);
        }
        if (mergeTolerance == 0.0) {
            return unionBalanced(exactRowBoxes(anchor, corners, ownHeight, grid)).shape().optimize();
        }
        double cellSize = 16.0 / grid;
        List<VoxelShape> boxes = new ArrayList<>(grid);
        for (int iz = 0; iz < grid; iz++) {
            double minZ = iz * cellSize;
            double centerZFraction = (minZ + cellSize / 2) / 16.0;
            double[] heights = new double[grid];
            for (int ix = 0; ix < grid; ix++) {
                double centerXFraction = (ix * cellSize + cellSize / 2) / 16.0;
                // MINECRAFT-626 round 16: clamped to [0, 16] -- heightAt's own interpolation can
                // land a hair below 0 (floating-point noise, e.g. -4.44e-16) for some grid/corner
                // combinations, which Block.box then rejects outright (min > max). Collision-only:
                // this clamps the SAMPLE this method takes for its own box heights, not heightAt
                // itself, so the render fan (which calls heightAt directly) is unaffected.
                heights[ix] = Math.clamp(SlantedLayeredGeometry.heightAt(centerXFraction, centerZFraction,
                        corners.nw(), corners.ne(), corners.sw(), corners.se(), ownHeight), 0.0, 16.0);
            }
            // MINECRAFT-626 round 15: merge a whole run of consecutive columns into one wider box
            // whenever doing so keeps EVERY sample already absorbed into that run within
            // MAX_MERGED_RISER_SIXTEENTHS of every OTHER sample in it -- tracking the run's own
            // running min/max, not just comparing each new column against the run's first sample
            // (an earlier version of this fix did exactly that, and a real measurement caught the
            // gap it leaves: a run that dips well below its first sample before climbing back up
            // can have every single step stay within tolerance of the FIRST sample while its own
            // middle column's true height is actually much farther from what the run commits to
            // -- bounding the run's min/max directly closes that, regardless of direction). An
            // exact tie, the ONLY case this merged before round 15, is just the zero-tolerance
            // special case of this same rule. The emitted box uses the LAST column's height in
            // the run, not the first: that is the height a player arriving from the west actually
            // needs to climb onto, matching the direction real travel climbs this shape.
            int ix = 0;
            while (ix < grid) {
                double minX = ix * cellSize;
                double runMin = heights[ix];
                double runMax = heights[ix];
                int runEnd = ix + 1;
                while (runEnd < grid) {
                    double candidate = heights[runEnd];
                    double newMin = Math.min(runMin, candidate);
                    double newMax = Math.max(runMax, candidate);
                    if (newMax - newMin > mergeTolerance) {
                        break;
                    }
                    runMin = newMin;
                    runMax = newMax;
                    runEnd++;
                }
                double runMaxX = runEnd * cellSize;
                double committedHeight = heights[runEnd - 1];
                boxes.add(singleBox(minX, minZ, runMaxX, minZ + cellSize, ceiling, committedHeight));
                ix = runEnd;
            }
        }
        return unionBalanced(boxes).shape().optimize();
    }

    /**
     * Exact production row runs, coalesced in Z only if their X extent, committed
     * sample height and touching Z boundary are identical. Never average heights
     * or bridge a rounding gap. Each emitted rectangle is exactly the union of
     * the original row boxes; the same balanced union/optimize follows.
     * Reuse one sampling row rather than allocating one for each Z coordinate.
     */
    static List<VoxelShape> exactRowBoxes(Anchor anchor, CornerHeights.ResolvedCorners corners,
                                         double ownHeight, int grid) {
        if (spread(corners, ownHeight) == 0.0) {
            return List.of(singleBox(0, 0, 16, 16, anchor.isCeiling(), ownHeight));
        }
        boolean ceiling = anchor.isCeiling();
        double size = 16.0 / grid;
        List<VoxelShape> boxes = new ArrayList<>(grid);
        double[] heights = new double[grid], currentHeight = new double[grid], activeHeight = new double[grid];
        int[] currentEnd = new int[grid], activeEnd = new int[grid], activeStartZ = new int[grid];
        for (int z = 0; z < grid; z++) {
            double minZ = z * size;
            double centerZ = (minZ + size / 2) / 16.0;
            Arrays.fill(currentEnd, 0);
            for (int x = 0; x < grid; x++) {
                double centerX = (x * size + size / 2) / 16.0;
                heights[x] = Math.clamp(SlantedLayeredGeometry.heightAt(centerX, centerZ,
                        corners.nw(), corners.ne(), corners.sw(), corners.se(), ownHeight), 0.0, 16.0);
            }
            for (int x = 0; x < grid;) {
                int end = x + 1;
                while (end < grid && heights[end] == heights[x]) {
                    end++;
                }
                currentEnd[x] = end;
                currentHeight[x] = heights[end - 1];
                x = end;
            }
            for (int x = 0; x < grid; x++) {
                if (activeEnd[x] != 0 && (currentEnd[x] != activeEnd[x]
                        || Double.doubleToLongBits(currentHeight[x]) != Double.doubleToLongBits(activeHeight[x])
                        || (z - 1) * size + size != minZ)) {
                    boxes.add(singleBox(x * size, activeStartZ[x] * size, activeEnd[x] * size,
                            (z - 1) * size + size, ceiling, activeHeight[x]));
                    activeEnd[x] = 0;
                }
                if (currentEnd[x] != 0 && activeEnd[x] == 0) {
                    activeEnd[x] = currentEnd[x];
                    activeHeight[x] = currentHeight[x];
                    activeStartZ[x] = z;
                }
            }
        }
        for (int x = 0; x < grid; x++) {
            if (activeEnd[x] != 0) {
                boxes.add(singleBox(x * size, activeStartZ[x] * size, activeEnd[x] * size,
                        (grid - 1) * size + size, ceiling, activeHeight[x]));
            }
        }
        return boxes;
    }

    /**
     * MINECRAFT-626 round 5 (John, post-v0.5.4 Zippy join hang): folding the row-merged boxes
     * into the result one at a time left-to-right ({@code shape = joinUnoptimized(shape, next,
     * OR)} repeated) was the actual dominant cost {@link #buildUncached} paid, confirmed by a
     * real one-off benchmark (timed both strategies across increasing box counts; not kept as a
     * permanent test since it measured wall-clock time, see round 7's note below for why):
     * each fold step joins the NEXT single box against an accumulator whose own boundary
     * complexity keeps growing (it already holds every box merged so far), so {@code
     * Shapes.joinUnoptimized}'s own per-call cost grows with how many boxes came before it -- a
     * left-to-right fold of {@code n} boxes pays that growing cost {@code n} times, which
     * measured as roughly quadratic in {@code n}, not linear. Combining the SAME boxes with the
     * SAME {@code BooleanOp.OR} (a commutative, associative operation, so the grouping cannot
     * change the result) as a balanced binary tree instead -- pairing up same-sized neighbors
     * each round instead of growing one ever-larger accumulator -- keeps every join's two
     * operands close in complexity, which that same one-off benchmark measured as the dominant
     * fix for this round's real cold-build cost; {@code SlantedRampShapesTest} now enforces the
     * actual structural property that gave that measurement, permanently (see round 7's note
     * just below).
     *
     * <p>MINECRAFT-626 round 7 (Wroosbit review on PR #12: a wall-clock bound is flaky and does
     * not deterministically prove the algorithmic property actually fixed): the balanced tree and
     * the left-to-right fold it replaced perform the exact SAME number of {@code
     * Shapes.joinUnoptimized} calls for {@code n} boxes -- {@code n-1}, either way -- so a call
     * COUNT cannot distinguish them; what actually differs, and what avoids the growing-
     * accumulator cost described above, is the SHAPE of the reduction: a left-to-right fold has
     * one long chain of depth {@code n-1} (each join's left operand is everything merged so far),
     * while pairing same-sized neighbors level by level gives a tree of depth {@code
     * ceil(log2(n))}. {@code rounds} below is exactly that depth -- the number of times the outer
     * {@code while} loop body below runs, i.e. how many sequential LEVELS of joins this reduction
     * needs before one shape remains -- returned (not just measured) so a test can assert it
     * stays logarithmic without timing anything. Package-private, not {@code private}, so {@code
     * SlantedRampShapesTest} can call this exact method directly with synthetic box lists instead
     * of only observing it indirectly through {@link #build}.
     */
    record UnionResult(VoxelShape shape, int rounds) {
    }

    static UnionResult unionBalanced(List<VoxelShape> boxes) {
        if (boxes.isEmpty()) {
            return new UnionResult(Shapes.empty(), 0);
        }
        List<VoxelShape> level = boxes;
        int rounds = 0;
        while (level.size() > 1) {
            List<VoxelShape> next = new ArrayList<>((level.size() + 1) / 2);
            for (int i = 0; i < level.size(); i += 2) {
                if (i + 1 < level.size()) {
                    next.add(Shapes.joinUnoptimized(level.get(i), level.get(i + 1), BooleanOp.OR));
                } else {
                    next.add(level.get(i));
                }
            }
            level = next;
            rounds++;
        }
        return new UnionResult(level.get(0), rounds);
    }

    private static VoxelShape singleBox(double minX, double minZ, double maxX, double maxZ, boolean ceiling, double height) {
        return ceiling
                ? Block.box(minX, 16 - height, minZ, maxX, 16, maxZ)
                : Block.box(minX, 0, minZ, maxX, height, maxZ);
    }
}
