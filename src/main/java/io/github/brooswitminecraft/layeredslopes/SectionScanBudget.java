package io.github.brooswitminecraft.layeredslopes;

import java.util.Deque;

/**
 * MINECRAFT-635 (John, comment 58570): pure, Minecraft-type-free per-tick work budgeting, no-boot
 * testable (see {@code SectionScanBudgetTest}). Models "a queue of per-chunk jobs, each needing
 * some number of remaining work units (sections) to finish, consumed at most {@code budget} units
 * per call" -- the exact shape {@link VanillaSnowConversion#onLevelTick} needs so draining the
 * whole pending queue in a single tick (the thing John's comment flagged) cannot happen: a job
 * that does not finish within the budget stays at the front, with its remaining count updated, so
 * the NEXT call resumes exactly where this one left off rather than re-doing finished work or
 * skipping the rest of that job forever. The real production code manipulates a {@code Deque} of
 * real per-chunk job objects the same way this does a {@code Deque<int[]>} (a one-element array is
 * used instead of a boxed mutable counter so the front entry can be updated in place without
 * re-allocating or losing object identity).
 */
final class SectionScanBudget {
    private SectionScanBudget() {}

    /**
     * Spends up to {@code budget} units, front of {@code remainingUnits} first: each element is a
     * single-cell {@code int[]} holding that job's remaining unit count. Decrements the front
     * entry's count; once it reaches zero, removes it and keeps spending any leftover budget on
     * the next job. Stops the instant budget hits zero, even mid-job -- that job's entry is left
     * in place (not removed), with its count reflecting exactly how much is left, ready to resume
     * on the next call. Later jobs in the queue are never even looked at once budget runs out.
     *
     * @return the number of distinct jobs that were fully completed during this call (0 if budget
     *     ran out before finishing even the front job, or the queue was already empty).
     */
    static int runTick(Deque<int[]> remainingUnits, int budget) {
        int left = budget;
        int completed = 0;
        while (left > 0 && !remainingUnits.isEmpty()) {
            int[] front = remainingUnits.peekFirst();
            int spend = Math.min(left, front[0]);
            front[0] -= spend;
            left -= spend;
            if (front[0] == 0) {
                remainingUnits.pollFirst();
                completed++;
            }
            // front[0] > 0 here only when spend == left (budget exhausted mid-job): the while
            // condition (left > 0) then fails and the loop exits with this job still at the front.
        }
        return completed;
    }
}
