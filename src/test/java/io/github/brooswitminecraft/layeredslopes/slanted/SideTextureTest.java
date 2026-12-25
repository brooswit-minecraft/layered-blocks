package io.github.brooswitminecraft.layeredslopes.slanted;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Texture positions run from 0 (top row) to 1 (bottom row); heights from 0 to 1 within the block. */
class SideTextureTest {
    /** Flat models as scripts/gen-layered-resources.py writes them, for each layer count that says something. */
    private static SideTexture stoneFloor(int layers) { return SideTexture.of(1f, 1 - layers / 16f, false); }
    private static SideTexture podzolFloor(int layers) { return SideTexture.of(layers / 16f, 0f, false); }
    private static SideTexture ceiling(int layers) { return SideTexture.of(0f, layers / 16f, true); }
    private static SideTexture dirtPathCeiling(int layers) { return SideTexture.of(1 - layers / 16f, 1f, true); }

    @Test void unslopedSidesMatchTheFlatModels() {
        for (int layers = 1; layers <= 15; layers++) {
            float h = layers / 16f;
            assertEquals(1f, stoneFloor(layers).v(0f, h), 1e-6);
            assertEquals(1 - h, stoneFloor(layers).v(h, h), 1e-6);
            assertEquals(h, podzolFloor(layers).v(0f, h), 1e-6);
            assertEquals(0f, podzolFloor(layers).v(h, h), 1e-6);
            assertEquals(0f, ceiling(layers).v(1f, 1 - h), 1e-6);
            assertEquals(h, ceiling(layers).v(1 - h, 1 - h), 1e-6);
            assertEquals(1 - h, dirtPathCeiling(layers).v(1f, 1 - h), 1e-6);
            assertEquals(1f, dirtPathCeiling(layers).v(1 - h, 1 - h), 1e-6);
        }
    }

    @Test void oneBlockOfHeightIsAlwaysTheWholeTexture() {
        for (SideTexture texture : new SideTexture[] {stoneFloor(4), podzolFloor(4), ceiling(4), dirtPathCeiling(4)}) {
            for (float edge : new float[] {0f, .25f, .578125f, 1f}) {
                assertEquals(.25f, texture.v(.25f, edge) - texture.v(.5f, edge), 1e-6);
            }
        }
    }

    @Test void podzolStripStaysOnTheSlopedEdgeInBothDirections() {
        for (float edge : new float[] {0f, .3f, .75f, 1f}) {
            assertEquals(0f, podzolFloor(8).v(edge, edge), 1e-6);
        }
    }

    @Test void stoneLinesUpWithTheFullBlockBesideItWhateverTheSlope() {
        for (float edge : new float[] {0f, .3f, .75f, 1f}) {
            assertEquals(1 - edge, stoneFloor(8).v(edge, edge), 1e-6);
            assertEquals(1 - edge, ceiling(8).v(edge, edge), 1e-6);
        }
    }

    @Test void ceilingSidesAreNotUpsideDown() {
        assertEquals(0f, ceiling(8).v(1f, .5f), 1e-6);
        assertEquals(.5f, ceiling(8).v(.5f, .5f), 1e-6);
    }

    @Test void slightlyShrunkBakedPositionsReadAsWholeRows() {
        float inset = 4f / 512f;
        assertEquals(SideTexture.BLOCK, SideTexture.of(1f - inset, .75f, false));
        assertEquals(SideTexture.BLOCK, SideTexture.of(inset, .25f, true));
        assertEquals(new SideTexture(true, 0f), SideTexture.of(15 / 16f - inset, inset, false));
    }
}
