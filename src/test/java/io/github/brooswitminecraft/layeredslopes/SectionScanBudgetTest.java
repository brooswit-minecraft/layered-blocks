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
