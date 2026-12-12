package io.github.brooswitminecraft.layeredslopes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.Deque;

import org.junit.jupiter.api.Test;

/**
 * No-boot regression for the exact scenario John's comment 58570 asked for in place of the two
 * full-boot new-chunk-exclusion GameTests moved out of the routine gate: "queue multiple chunks,
 * prove the first tick yields and later ticks finish."
 */
class SectionScanBudgetTest {
    @Test
    void firstTickYieldsWhenTotalWorkExceedsBudget() {
        // Three "chunks" needing 5 sections each (15 total), budget only 6 per tick.
        Deque<int[]> jobs = queueOf(5, 5, 5);

        int completed = SectionScanBudget.runTick(jobs, 6);

        assertEquals(1, completed, "exactly one job (5 units) should finish, with 1 unit spent into the second");
        assertEquals(2, jobs.size(), "two jobs must still be queued -- the whole queue must not drain in one tick");
        assertEquals(4, jobs.peekFirst()[0], "the second job must be resumed, not restarted: 5 - 1 spent = 4 remaining");
    }

    @Test
    void laterTicksEventuallyFinishEveryJob() {
        Deque<int[]> jobs = queueOf(5, 5, 5);
        int budget = 6;
        int ticks = 0;
        int totalCompleted = 0;
        while (!jobs.isEmpty() && ticks < 100) {
            totalCompleted += SectionScanBudget.runTick(jobs, budget);
            ticks++;
        }

        assertTrue(jobs.isEmpty(), "every queued job must eventually finish given enough ticks");
        assertEquals(3, totalCompleted, "all three jobs must have completed exactly once each across all ticks");
        assertTrue(ticks > 1, "this scenario must take more than one tick, or it isn't exercising bounded work at all");
    }

    @Test
    void aJobLargerThanTheBudgetItselfStillCompletesAcrossMultipleTicks() {
        // A single "deep chunk" job needing far more sections than one tick's budget allows.
        Deque<int[]> jobs = queueOf(50);

        assertEquals(0, SectionScanBudget.runTick(jobs, 10));
        assertEquals(40, jobs.peekFirst()[0]);
        assertEquals(0, SectionScanBudget.runTick(jobs, 10));
        assertEquals(30, jobs.peekFirst()[0]);

        int completed = 0;
        while (!jobs.isEmpty()) {
            completed += SectionScanBudget.runTick(jobs, 10);
        }
        assertEquals(1, completed);
    }

    @Test
    void emptyQueueIsANoOp() {
        assertEquals(0, SectionScanBudget.runTick(new ArrayDeque<>(), 100));
    }

    @Test
    void zeroBudgetDoesNothingEvenWithWorkQueued() {
        Deque<int[]> jobs = queueOf(5);
        assertEquals(0, SectionScanBudget.runTick(jobs, 0));
        assertFalse(jobs.isEmpty());
        assertEquals(5, jobs.peekFirst()[0]);
    }

    private static Deque<int[]> queueOf(int... unitsPerJob) {
        Deque<int[]> jobs = new ArrayDeque<>();
        for (int units : unitsPerJob) {
            jobs.addLast(new int[] {units});
        }
        return jobs;
    }
}
