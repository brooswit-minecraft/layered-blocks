package io.github.brooswitminecraft.layeredslopes;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * No-boot coverage for {@link VanillaSnowConversion#isEligibleForMigration}, the pure decision
 * behind the self-review fix (comments 58565/58566) that keeps a brand-new chunk's own worldgen
 * snow, and anything that falls on it afterward, permanently out of this ticket's scope.
 */
class VanillaSnowConversionTest {
    @Test
    void pendingAndNotNewIsEligible() {
        assertTrue(VanillaSnowConversion.isEligibleForMigration(true, false));
    }

    @Test
    void pendingButNewIsNotEligible() {
        assertFalse(VanillaSnowConversion.isEligibleForMigration(true, true));
    }

    @Test
    void alreadyDecidedIsNeverEligibleAgainRegardlessOfNewChunkFlag() {
        assertFalse(VanillaSnowConversion.isEligibleForMigration(false, false));
        assertFalse(VanillaSnowConversion.isEligibleForMigration(false, true));
    }
}
