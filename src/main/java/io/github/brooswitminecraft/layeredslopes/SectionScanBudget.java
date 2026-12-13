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
 *
 * <p><b>Deliberately drains the front job first, not round-robin (John, comment 58665).</b> A
 * round-robin version of this method was tried for comment 58663's "a job queued behind another
 * waits too long" finding, reasoning that spreading the budget fairly across queued jobs would
 * make each job's first service happen sooner. John corrected that: fairness only reduces how
 * LONG a job waits for its own service, it does not and cannot establish WHAT that service
 * captures as "pre-existing" -- with enough competing jobs, or just unlucky scheduling, a job's
 * first real read could still happen arbitrarily late relative to when new content could have
 * appeared, no matter how fairly the budget is split. The actual fix for comment 58663/58665/58671
 * is in {@code VanillaSnowConversion.ChunkScanJob}/{@code frozenCandidateSections} instead:
 * capturing an independent, cheap COPY of what a job will ever examine synchronously at
 * construction time, so it no longer depends on WHEN that job happens to be serviced at all --
 * see that class's own doc. This scheduler stays
 * the simple, original drain-the-front-job-first algorithm; its only job is bounding how much
 * WORK happens per tick, never establishing correctness of WHAT gets captured.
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
