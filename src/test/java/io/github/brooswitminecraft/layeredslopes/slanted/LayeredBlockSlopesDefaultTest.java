package io.github.brooswitminecraft.layeredslopes.slanted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * No-boot coverage for how the Layered Block Slopes add-on turns slopes on: it only changes the
 * DEFAULT of the one synchronized SERVER key {@code enableSlantedSlopes}. These tests drive the
 * real {@link SlantedSlopesConfig#ENABLE_SLANTED_SLOPES} default supplier (what NeoForge calls
 * when it creates or fills in a world's server config), not a copy of its logic.
 *
 * <p>What a running server does with that default (fresh file gets it, existing value kept, every
 * client receives the server's value) is proven by {@code LayeredBlockSlopesGameTests} and the
 * dedicated-server join check ({@code tools/client-smoke/join_check.py}), which need a real game.
 */
class LayeredBlockSlopesDefaultTest {

    @BeforeEach
    @AfterEach
    void baseOnly() {
        LayeredBlockSlopes.clearForTests();
    }

    @Test
    void baseAloneDefaultsToFlat() {
        assertFalse(LayeredBlockSlopes.slopesOnByDefault());
        assertEquals(Set.of(), LayeredBlockSlopes.defaultRequesters());
        assertFalse(SlantedSlopesConfig.ENABLE_SLANTED_SLOPES.getDefault(),
                "a fresh server config without the add-on must be written with enableSlantedSlopes = false");
    }

    @Test
    void addOnRequestMakesTheDefaultTrue() {
        LayeredBlockSlopes.enableSlopesByDefault("layeredblockslopes");
        assertTrue(LayeredBlockSlopes.slopesOnByDefault());
        assertTrue(SlantedSlopesConfig.ENABLE_SLANTED_SLOPES.getDefault(),
                "a fresh server config with the add-on must be written with enableSlantedSlopes = true");
        assertEquals(Set.of("layeredblockslopes"), LayeredBlockSlopes.defaultRequesters());
    }

    @Test
    void defaultIsResolvedWhenNeoForgeAsksNotWhenTheSpecIsBuilt() {
        // SlantedSlopesConfig (and its spec) is initialized by Layered Blocks' own constructor,
        // which runs BEFORE the add-on's constructor (the add-on orders itself AFTER). The default
        // must therefore be read live each time, or the add-on's request would be missed.
        assertFalse(SlantedSlopesConfig.ENABLE_SLANTED_SLOPES.getDefault());
        LayeredBlockSlopes.enableSlopesByDefault("layeredblockslopes");
        assertTrue(SlantedSlopesConfig.ENABLE_SLANTED_SLOPES.getDefault());
    }

    @Test
    void requestsAreIdempotentAndSorted() {
        LayeredBlockSlopes.enableSlopesByDefault("zeta_pack");
        LayeredBlockSlopes.enableSlopesByDefault("layeredblockslopes");
        LayeredBlockSlopes.enableSlopesByDefault("layeredblockslopes");
        assertEquals(List.of("layeredblockslopes", "zeta_pack"), List.copyOf(LayeredBlockSlopes.defaultRequesters()));
        assertThrows(UnsupportedOperationException.class, () -> LayeredBlockSlopes.defaultRequesters().add("x_y"));
    }

    @Test
    void rejectsInvalidModIds() {
        for (String bad : new String[] {null, "", "a", "Layered", "1abc", "has-dash", "has space"}) {
            assertThrows(IllegalArgumentException.class, () -> LayeredBlockSlopes.enableSlopesByDefault(bad),
                    "should reject " + bad);
        }
        assertFalse(LayeredBlockSlopes.slopesOnByDefault(), "a rejected id must not turn the default on");
    }

    @Test
    void theRequestNeverTouchesTheLoadedValue() {
        // isEnabled() reads only the loaded/synced value. A request changes the default for new
        // files and nothing else, so it can never flip an already-loaded world.
        boolean before = SlantedSlopesConfig.isEnabled();
        LayeredBlockSlopes.enableSlopesByDefault("layeredblockslopes");
        assertEquals(before, SlantedSlopesConfig.isEnabled());
        assertEquals(before, LayeredBlockSlopes.isEnabled());
    }
}
