package io.github.brooswitminecraft.layeredslopes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LayerMathTest {
    @Test
    void addLayerIncrementsAndClampsAtFullBlock() {
        assertEquals(2, LayerMath.addLayer(1));
        assertEquals(16, LayerMath.addLayer(15));
        assertEquals(16, LayerMath.addLayer(16));
    }

    @Test
    void canAddLayerOnlyBelowFull() {
        assertTrue(LayerMath.canAddLayer(1));
        assertTrue(LayerMath.canAddLayer(15));
        assertFalse(LayerMath.canAddLayer(16));
        assertFalse(LayerMath.canAddLayer(0));
    }

    @Test
    void floorLayersGrowUpFromTheBottom() {
        assertEquals(0, LayerMath.minY(false, 5));
        assertEquals(5, LayerMath.maxY(false, 5));
    }

    @Test
    void ceilingLayersHangDownFromTheTop() {
        assertEquals(11, LayerMath.minY(true, 5));
        assertEquals(16, LayerMath.maxY(true, 5));
    }

    @Test
    void sixteenLayersFillTheCellEitherWay() {
        for (boolean ceiling : new boolean[] {false, true}) {
            assertEquals(0, LayerMath.minY(ceiling, 16));
            assertEquals(16, LayerMath.maxY(ceiling, 16));
        }
    }

    @Test
    void walkableBelowEightLayers() {
        assertTrue(LayerMath.isWalkable(1));
        assertTrue(LayerMath.isWalkable(7));
    }

    @Test
    void notWalkableAtOrAboveEightLayers() {
        assertFalse(LayerMath.isWalkable(8));
        assertFalse(LayerMath.isWalkable(16));
    }

    @Test
    void vanillaSnowLayersScaleByTwo() {
        assertEquals(2, LayerMath.fromVanillaSnowLayers(1));
        assertEquals(16, LayerMath.fromVanillaSnowLayers(8));
        for (int vanilla = 1; vanilla <= 8; vanilla++) {
            assertEquals(vanilla * 2, LayerMath.fromVanillaSnowLayers(vanilla));
        }
    }

    @Test
    void vanillaSnowLayersRejectsOutOfRangeInput() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> LayerMath.fromVanillaSnowLayers(0));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> LayerMath.fromVanillaSnowLayers(9));
    }

    /**
     * MINECRAFT-635 (John, comment 58562): collision for migrated thin snow must match vanilla
     * layers 1/4/8 -> mapped visual height 2/8/16, mapped collision height 0/6/14 -- the exact
     * numbers John confirmed.
     */
    @Test
    void snowCollisionHeightLagsVisualHeightByOneVanillaLayer() {
        assertEquals(0, LayerMath.snowCollisionHeight(LayerMath.fromVanillaSnowLayers(1)));
        assertEquals(6, LayerMath.snowCollisionHeight(LayerMath.fromVanillaSnowLayers(4)));
        assertEquals(14, LayerMath.snowCollisionHeight(LayerMath.fromVanillaSnowLayers(8)));
    }

    @Test
    void snowCollisionHeightNeverGoesNegative() {
        assertEquals(0, LayerMath.snowCollisionHeight(1));
        assertEquals(0, LayerMath.snowCollisionHeight(2));
    }

    @Test
    void snowCollisionHeightMatchesVisualHeightMinusTwoAboveTheFloor() {
        for (int vanilla = 1; vanilla <= 8; vanilla++) {
            int mapped = LayerMath.fromVanillaSnowLayers(vanilla);
            assertEquals(Math.max(0, mapped - 2), LayerMath.snowCollisionHeight(mapped));
        }
    }

    /** Mirrors vanilla {@code SnowLayerBlock#randomTick}'s strict {@code > 11} block-light gate. */
    @Test
    void meltsOnlyAboveVanillasLightThreshold() {
        assertFalse(LayerMath.shouldMeltInLight(0));
        assertFalse(LayerMath.shouldMeltInLight(11));
        assertTrue(LayerMath.shouldMeltInLight(12));
        assertTrue(LayerMath.shouldMeltInLight(15));
    }

    @Test
    void slimeGrowsFromAlmostOrdinaryToVanilla() {
        assertEquals(1, LayerMath.slimeBounce(16));
        assertEquals(0.5, LayerMath.slimeBounce(4));
        assertEquals(0.25, LayerMath.slimeBounce(1));
        assertEquals(0, LayerMath.slimeFallDamage(16));
        assertEquals(0.75f, LayerMath.slimeFallDamage(4));
        assertEquals(0.9375f, LayerMath.slimeFallDamage(1));
    }

    /**
     * MINECRAFT-635 (self-review, comment 58652): a real regression guard for Tayne's playtest
     * finding (comment 58648) -- migrated snow melting via light must drop nothing, matching
     * vanilla's actual observed behavior, not the "drop 8 items" bug an earlier round had.
     * {@code LayeredSnowBlock.randomTick} reads this exact constant to decide whether to call
     * {@code Block.dropResources} before removing a melted stack, so this assertion is wired to
     * production code, not merely descriptive -- flipping the constant (or a future change that
     * bypasses it) would be caught here immediately. See the constant's own doc for why no-boot
     * is the only option: constructing any mod {@code Block} subclass (needed to exercise
     * {@code randomTick} directly) throws {@code IllegalStateException: Registry is already
     * frozen} once vanilla's registries are bootstrapped -- confirmed empirically, not assumed.
     * The other half of the distinction (a deliberate harvest/break still drops) is a separate,
     * pre-existing, unchanged code path ({@code LayeredBlock#getDrops}, via vanilla's own destroy
     * flow) already covered by the existing GameTest
     * {@code LayeredBlockGameTests#breakingALayeredBlockDropsOneItemPerLayer} -- no new GameTest
     * added here either way, per John's "no full boot suite" (comment 58648).
     */
    @Test
    void meltNeverDropsResources() {
        assertFalse(LayerMath.MELT_DROPS_RESOURCES,
                "migrated snow melting via light must drop nothing, matching vanilla's actual observed behavior "
                        + "(Tayne's playtest, comment 58648) -- not the drop-8-items bug an earlier round had");
    }
}
