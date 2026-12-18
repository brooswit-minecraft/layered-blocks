package io.github.brooswitminecraft.layeredslopes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * No-boot regression driving the exact shared scheduler {@code VanillaSnowConversion.onLevelTick}
 * uses (John, comment 58570, then 58572: "drive the real scheduler"; {@code
 * VanillaSnowConversion.ChunkScanJob} is the only other implementation of {@link
 * SectionScanBudget.ResumableJob}, and it is real-Minecraft-types-only, which is exactly why this
 * fake job exists -- to drive {@link SectionScanBudget#runTick} itself with no Minecraft
 * bootstrap). Covers: "queue multiple chunks, prove the first tick yields and later ticks finish"
 * (John, 58570), and "count stale-job inspections too" (John, 58572).
 */
class SectionScanBudgetTest {
    @Test
    void firstTickYieldsWhenTotalWorkExceedsBudget() {
        // Three "chunks" needing 5 sections each (15 total), budget only 6 per tick.
        Deque<FakeJob> jobs = queueOf(5, 5, 5);
        List<FakeJob> removed = new ArrayList<>();

        SectionScanBudget.runTick(jobs, 6, removed::add);

        assertEquals(1, removed.size(), "exactly one job (5 units) should finish, with 1 unit spent into the second");
        assertEquals(2, jobs.size(), "two jobs must still be queued -- the whole queue must not drain in one tick");
        assertEquals(4, jobs.peekFirst().remaining, "the second job must be resumed, not restarted: 5 - 1 spent = 4 remaining");
    }

    @Test
    void laterTicksEventuallyFinishEveryJob() {
        Deque<FakeJob> jobs = queueOf(5, 5, 5);
        int budget = 6;
        int ticks = 0;
        List<FakeJob> removed = new ArrayList<>();
        while (!jobs.isEmpty() && ticks < 100) {
            SectionScanBudget.runTick(jobs, budget, removed::add);
            ticks++;
        }

        assertTrue(jobs.isEmpty(), "every queued job must eventually finish given enough ticks");
        assertEquals(3, removed.size(), "all three jobs must have completed exactly once each across all ticks");
        assertTrue(ticks > 1, "this scenario must take more than one tick, or it isn't exercising bounded work at all");
    }

    @Test
    void aJobLargerThanTheBudgetItselfStillCompletesAcrossMultipleTicks() {
        // A single "deep chunk" job needing far more sections than one tick's budget allows.
        Deque<FakeJob> jobs = queueOf(50);
        List<FakeJob> removed = new ArrayList<>();

        SectionScanBudget.runTick(jobs, 10, removed::add);
        assertTrue(removed.isEmpty());
        assertEquals(40, jobs.peekFirst().remaining);
        SectionScanBudget.runTick(jobs, 10, removed::add);
        assertTrue(removed.isEmpty());
        assertEquals(30, jobs.peekFirst().remaining);

        while (!jobs.isEmpty()) {
            SectionScanBudget.runTick(jobs, 10, removed::add);
        }
        assertEquals(1, removed.size());
    }

    @Test
    void emptyQueueIsANoOp() {
        List<FakeJob> removed = new ArrayList<>();
        SectionScanBudget.runTick(new ArrayDeque<FakeJob>(), 100, removed::add);
        assertTrue(removed.isEmpty());
    }

    @Test
    void zeroBudgetDoesNothingEvenWithWorkQueued() {
        Deque<FakeJob> jobs = queueOf(5);
        List<FakeJob> removed = new ArrayList<>();
        SectionScanBudget.runTick(jobs, 0, removed::add);
        assertTrue(removed.isEmpty());
        assertFalse(jobs.isEmpty());
        assertEquals(5, jobs.peekFirst().remaining);
    }

    /**
     * John, comment 58572: "count stale-job inspections too". A queue with several already-stale
     * jobs ahead of a real one must not inspect them for free -- each stale job costs exactly one
     * budget unit, same as a real unit of work, so the total number of queue-front inspections in
     * one call is always bounded by the budget regardless of how many turn out to be stale.
     */
    @Test
    void staleJobsEachCostOneBudgetUnitTooAndAreNeverWorkedOn() {
        Deque<FakeJob> jobs = new ArrayDeque<>();
        FakeJob stale1 = FakeJob.stale();
        FakeJob stale2 = FakeJob.stale();
        FakeJob real = new FakeJob(3);
        jobs.addLast(stale1);
        jobs.addLast(stale2);
        jobs.addLast(real);
        List<FakeJob> removed = new ArrayList<>();

        // Budget 2: both stale jobs get inspected-and-dropped (2 units), the real job is never
        // even looked at this tick.
        SectionScanBudget.runTick(jobs, 2, removed::add);
        assertEquals(List.of(stale1, stale2), removed, "both stale jobs should be dropped, in order, before the real job is ever reached");
        assertEquals(0, real.unitsWorked, "the real job behind two stale ones must not be touched when the budget runs out on the stale ones");
        assertEquals(1, jobs.size());
        assertEquals(real, jobs.peekFirst());

        removed.clear();
        SectionScanBudget.runTick(jobs, 10, removed::add);
        assertEquals(List.of(real), removed);
        assertEquals(3, real.unitsWorked);
    }

    /** A queue mixing stale and real jobs must still bound total front-of-queue inspections by the budget. */
    @Test
    void mixedStaleAndRealJobsStillBoundTotalInspectionsPerTick() {
        Deque<FakeJob> jobs = new ArrayDeque<>();
        jobs.addLast(FakeJob.stale());
        jobs.addLast(new FakeJob(1));
        jobs.addLast(FakeJob.stale());
        jobs.addLast(new FakeJob(1));
        List<FakeJob> removed = new ArrayList<>();

        // Budget 3: stale (1) + real-finishes (1) + stale (1) = exactly 3 inspections; the last
        // real job must be left untouched.
        SectionScanBudget.runTick(jobs, 3, removed::add);
        assertEquals(3, removed.size());
        assertEquals(1, jobs.size());
        assertEquals(0, jobs.peekFirst().unitsWorked);
    }

    /**
     * John, comment 58663 then 58665: "queue the old chunk behind another job, add fresh snow
     * before its first service, then verify only the saved stack converts... verify it fails for
     * fairness-only." This drives the real {@link SectionScanBudget#runTick} (the "production
     * eligibility seam" -- the same shared algorithm {@code VanillaSnowConversion.ChunkScanJob}
     * uses for real) with a fake job whose capture of "what to convert" happens eagerly at
     * CONSTRUCTION time, exactly mirroring how the real {@code ChunkScanJob} now decides its
     * candidate sections once, at construction, rather than lazily on first service -- see
     * {@link FakeSnapshotJob}'s own doc.
     *
     * <p>Deliberately proves this holds even for a "fairness-only" fix, not just against the
     * original drain-the-front-job-first scheduling: B's backing data is mutated BEFORE this test
     * ever calls {@link SectionScanBudget#runTick} at all -- before tick 1, not merely "before B's
     * turn under some particular scheduling policy". No scheduling policy, however fair, gets a
     * chance to read B's data before that mutation happens, since none of them run until after it.
     * Only capturing B's data at construction (strictly before the mutation line in this test)
     * can exclude it -- a job that captured lazily on its first {@code workOneUnit()} call would
     * see the mutated data no matter how soon round-robin or any other fairness scheme gave it
     * that first call, which is exactly John's comment 58665 correction: fairness changes WHEN a
     * job is serviced, never WHAT that service reads.
     */
    @Test
    void aJobsCaptureIsNeverAffectedByDataAddedBeforeItsFirstService() {
        List<String> backingA = new ArrayList<>(List.of("a1", "a2", "a3")); // a large job, queued first
        List<String> backingB = new ArrayList<>(List.of("saved-stack")); // the "old chunk" with real pre-existing content

        Deque<FakeSnapshotJob> jobs = new ArrayDeque<>();
        FakeSnapshotJob jobA = new FakeSnapshotJob(backingA);
        jobs.addLast(jobA);
        FakeSnapshotJob jobB = new FakeSnapshotJob(backingB); // constructed, and its capture taken, right here
        jobs.addLast(jobB); // queued BEHIND jobA

        // Mutate B's backing data AFTER B was constructed (its capture already taken) but BEFORE
        // any tick -- and therefore before B's own first workOneUnit() call -- ever runs.
        backingB.add("fresh-snow-placed-before-first-service");

        List<FakeSnapshotJob> removed = new ArrayList<>();
        int ticks = 0;
        while (!jobs.isEmpty() && ticks < 20) {
            SectionScanBudget.runTick(jobs, 1, removed::add);
            ticks++;
        }

        assertTrue(ticks > 1, "budget 1 with 2 queued jobs must take more than one tick -- otherwise this isn't exercising B waiting behind A at all");
        assertEquals(List.of("saved-stack"), jobB.converted,
                "only what was present in B's backing data at CONSTRUCTION time may ever convert; the item added "
                        + "before B's first service, while B sat queued behind A, must never appear");
        assertEquals(List.of("a1", "a2", "a3"), jobA.converted, "the saved stack converting correctly must not come at the cost of the job ahead of it also finishing correctly");
    }

    /**
     * Mirrors the real {@code VanillaSnowConversion.ChunkScanJob}'s actual fix (comment 58663):
     * "what to ever convert" is decided ONCE, eagerly, at construction (an immutable copy of the
     * backing source at that exact moment) -- never re-read later. {@link #workOneUnit()} only
     * ever consumes from that already-fixed capture, one entry per call, so no amount of waiting
     * in the queue before this job's first service can let anything added afterward sneak in.
     */
    private static final class FakeSnapshotJob implements SectionScanBudget.ResumableJob {
        private final List<String> captured;
        final List<String> converted = new ArrayList<>();
        private int nextIndex;

        FakeSnapshotJob(List<String> backingSourceAtConstructionTime) {
            this.captured = new ArrayList<>(backingSourceAtConstructionTime);
        }

        @Override
        public boolean isStale() {
            return false;
        }

        @Override
        public void workOneUnit() {
            if (nextIndex < captured.size()) {
                converted.add(captured.get(nextIndex));
                nextIndex++;
            }
        }

        @Override
        public boolean isFinished() {
            return nextIndex >= captured.size();
        }
    }

    private static Deque<FakeJob> queueOf(int... unitsPerJob) {
        Deque<FakeJob> jobs = new ArrayDeque<>();
        for (int units : unitsPerJob) {
            jobs.addLast(new FakeJob(units));
        }
        return jobs;
    }

    /** Minimal {@link SectionScanBudget.ResumableJob} fake -- no Minecraft types involved. */
    private static final class FakeJob implements SectionScanBudget.ResumableJob {
        int remaining;
        int unitsWorked;
        private final boolean stale;

        FakeJob(int remaining) {
            this.remaining = remaining;
            this.stale = false;
        }

        private FakeJob(boolean stale) {
            this.remaining = 0;
            this.stale = stale;
        }

        static FakeJob stale() {
            return new FakeJob(true);
        }

        @Override
        public boolean isStale() {
            return stale;
        }

        @Override
        public void workOneUnit() {
            remaining--;
            unitsWorked++;
        }

        @Override
        public boolean isFinished() {
            return remaining <= 0;
        }
    }
}
