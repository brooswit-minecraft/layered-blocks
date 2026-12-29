package io.github.brooswitminecraft.layeredslopes;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShapeBoundaryWarningsTest {
    @Test void aggregatesEveryCountWithoutPerTickSpam() {
        var warnings = new ShapeBoundaryWarnings();
        for (int i = 0; i < 199; i++) assertNull(warnings.tick(i % 2 == 0 ? 2 : 0));
        assertEquals(new ShapeBoundaryWarnings.Summary(205, 101, 5, 200, false), warnings.tick(5));
        assertNull(warnings.flush());
    }

    @Test void quietWindowsAndStopFlushReset() {
        var warnings = new ShapeBoundaryWarnings();
        for (int i = 0; i < 200; i++) assertNull(warnings.tick(0));
        assertNull(warnings.tick(3));
        assertNull(warnings.tick(0));
        assertEquals(new ShapeBoundaryWarnings.Summary(3, 1, 3, 2, false), warnings.flush());
        assertNull(warnings.flush());
        assertNull(warnings.tick(1));
        assertEquals(new ShapeBoundaryWarnings.Summary(1, 1, 1, 1, false), warnings.flush());
    }

    @Test void overflowReportsLowerBoundInsteadOfWraparound() {
        var warnings = new ShapeBoundaryWarnings();
        assertNull(warnings.tick(Long.MAX_VALUE));
        assertNull(warnings.tick(7));
        assertEquals(new ShapeBoundaryWarnings.Summary(Long.MAX_VALUE, 2, Long.MAX_VALUE, 2, true), warnings.flush());
    }
}
