package io.github.brooswitminecraft.layeredslopes;

import java.util.Deque;
import java.util.function.Consumer;

/**
 * MINECRAFT-635 (John, comment 58570, then comment 58572): the single, shared per-tick work
 * scheduler {@link VanillaSnowConversion#onLevelTick} actually runs -- not a separate
 * reimplementation the no-boot test merely resembles. {@code VanillaSnowConversion}'s own
 * {@code ChunkScanJob} implements {@link ResumableJob} with real Minecraft types underneath;
 * {@code SectionScanBudgetTest} drives this exact method with small fake jobs instead, so both
 * the "first tick yields, later ticks finish" proof and the production code path are the same
 * code, never two copies that could silently drift apart.
 *
 * <p>Every front-of-queue inspection costs one unit of the per-tick budget -- a job found stale
 * (its {@link ResumableJob#isStale()} returns {@code true}, e.g. its chunk unloaded before its
 * turn came up) is just as bounded a cost as a job that actually does one real unit of work
 * (John, comment 58572: "count stale-job inspections too"). Without this, a queue containing many
 * stale entries could be drained in a single tick with no bound on how many dead jobs get
 * inspected, even though no real work happens for any of them.
 */
final class SectionScanBudget {
    private SectionScanBudget() {}

    /**
     * A single resumable unit of queued work. {@code VanillaSnowConversion.ChunkScanJob} is the
     * real implementation (one job per chunk, one unit per section); a no-boot test can supply any
     * trivial fake instead, since this interface is entirely free of Minecraft types.
     */
    interface ResumableJob {
        /** True if this job's underlying resource is gone and it should be dropped with no work done. */
        boolean isStale();

        /** Does exactly one unit of this job's work. Never called on a job that {@link #isStale()}. */
        void workOneUnit();

        /** True once every unit of this job's work has actually been done (checked only after a {@link #workOneUnit()} call). */
        boolean isFinished();
    }

    /**
     * Spends up to {@code budget} units, front of {@code jobs} first. Each front-of-queue
     * inspection -- stale or not -- consumes exactly one unit, so the number of jobs looked at in
     * one call is always bounded by {@code budget} regardless of how many turn out to be stale.
     * A job that does not finish within the budget is left at the front, untouched further this
     * call, so the next call resumes it exactly where this one left off. {@code onRemoved} fires
     * once for every job removed from {@code jobs} this call, stale or finished alike, so the
     * caller can retire any of its own bookkeeping (e.g. a dedup set) keyed to that job.
     */
    static <J extends ResumableJob> void runTick(Deque<J> jobs, int budget, Consumer<J> onRemoved) {
        int left = budget;
        while (left > 0 && !jobs.isEmpty()) {
            J job = jobs.peekFirst();
            left--;
            if (job.isStale()) {
                jobs.pollFirst();
                onRemoved.accept(job);
                continue;
            }
            job.workOneUnit();
            if (job.isFinished()) {
                jobs.pollFirst();
                onRemoved.accept(job);
            }
        }
    }
}
