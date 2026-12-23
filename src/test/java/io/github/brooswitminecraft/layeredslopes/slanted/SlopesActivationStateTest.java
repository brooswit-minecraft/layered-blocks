package io.github.brooswitminecraft.layeredslopes.slanted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * No-boot coverage for the Layered Block Slopes hook's decision logic: the truth table, the
 * activation registry, and every client/server pairing the design promises (the client always
 * follows the server it is attached to). Each test drives a fresh {@link SlopesActivationState}
 * with its own legacy flag, so nothing here touches the production instance or the live config.
 */
class SlopesActivationStateTest {

    private final AtomicBoolean legacy = new AtomicBoolean(false);
    private final SlopesActivationState state = new SlopesActivationState(legacy::get);

    @ParameterizedTest(name = "legacy={0}, server activated={1} -> slopes={2}")
    @CsvSource({
            "false, false, false",
            "false, true,  true",
            "true,  false, true",
            "true,  true,  true",
    })
    void truthTable(boolean legacyEnabled, boolean serverActivated, boolean expected) {
        assertEquals(expected, SlopesActivationState.effective(legacyEnabled, serverActivated));
    }

    /**
     * Which clients without the activation channel (older Layered Blocks) a server refuses: only
     * where the add-on is the sole reason slopes are on. With the legacy key on, the synced key
     * already tells such a client slopes are on; without an activation, both sides follow the key.
     */
    @ParameterizedTest(name = "legacy={0}, server activated={1} -> refuse old client={2}")
    @CsvSource({
            "false, false, false",
            "false, true,  true",
            "true,  false, false",
            "true,  true,  false",
    })
    void oldClientRefusalOnlyWhenTheAddonAloneTurnsSlopesOn(boolean legacyEnabled, boolean serverActivated,
            boolean expected) {
        assertEquals(expected, SlopesActivationState.refusesClientWithoutChannel(legacyEnabled, serverActivated));
        // Whenever an old client is admitted, what it can see (the synced legacy key) is the server's state.
        if (!expected) {
            assertEquals(SlopesActivationState.effective(legacyEnabled, serverActivated), legacyEnabled,
                    "an admitted old client renders by the legacy key, which must equal the server's state");
        }
    }

    @Test
    void upgradedDefaultWorldWithTheAddonRefusesOnlyOldClients() {
        // An existing world whose file already says enableSlantedSlopes = false, server now has the add-on.
        state.register("layeredblockslopes");
        state.logicalServerStarting();
        assertTrue(state.isEnabled(), "installing the add-on turns slopes on without editing the file");
        assertTrue(state.refusesClientWithoutChannel(), "an old client would render flat here");
        state.tracking(() -> legacy.set(true));
        assertFalse(state.refusesClientWithoutChannel(), "with the legacy key on, old clients see the same state");
    }

    @Test
    void freshStateIsFlat() {
        assertFalse(state.hasLocalActivation());
        assertFalse(state.attachedServerActivated());
        assertFalse(state.isEnabled(), "Layered Blocks alone with the default config must be flat");
    }

    @Test
    void registrationIsIdempotentSortedAndReadOnly() {
        assertTrue(state.register("layeredblockslopes"));
        assertFalse(state.register("layeredblockslopes"), "a repeat registration is a no-op");
        assertTrue(state.register("another_addon"));
        assertEquals(List.of("another_addon", "layeredblockslopes"), List.copyOf(state.activations()));
        assertThrows(UnsupportedOperationException.class, () -> state.activations().add("x_mod"));
        assertTrue(state.hasLocalActivation());
    }

    @Test
    void invalidModIdsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> state.register(null));
        assertThrows(IllegalArgumentException.class, () -> state.register(""));
        assertThrows(IllegalArgumentException.class, () -> state.register("Layered"));
        assertThrows(IllegalArgumentException.class, () -> state.register("9lives"));
        assertThrows(IllegalArgumentException.class, () -> state.register("a"));
        assertFalse(state.hasLocalActivation());
    }

    @Test
    void registeringAloneDoesNotTurnSlopesOnUntilAServerStarts() {
        state.register("layeredblockslopes");
        assertFalse(state.isEnabled(), "no logical server is attached yet");
        state.logicalServerStarting();
        assertTrue(state.isEnabled());
        state.logicalServerStopped();
        assertFalse(state.isEnabled());
    }

    // --- dedicated server -------------------------------------------------------------------

    @Test
    void dedicatedServerWithoutAddonFollowsLegacyKey() {
        state.logicalServerStarting();
        assertFalse(state.isEnabled(), "fresh install, base alone: flat");
        legacy.set(true);
        assertTrue(state.isEnabled(), "legacy explicit enableSlantedSlopes=true keeps slopes without the add-on");
    }

    @Test
    void dedicatedServerWithAddonIsOnWhateverTheLegacyKeySays() {
        state.register("layeredblockslopes");
        state.logicalServerStarting();
        assertTrue(state.isEnabled());
        legacy.set(true);
        assertTrue(state.isEnabled());
        legacy.set(false);
        assertTrue(state.isEnabled(), "the legacy default false never turns an activated server off");
    }

    @Test
    void lateRegistrationWaitsForTheNextServerStart() {
        state.logicalServerStarting();
        state.register("layeredblockslopes");
        assertTrue(state.lateRegistration());
        assertFalse(state.isEnabled(), "the running server keeps the state it started with");
        state.logicalServerStopped();
        assertFalse(state.lateRegistration());
        state.logicalServerStarting();
        assertTrue(state.isEnabled());
    }

    // --- remote client (separate JVM from the server) --------------------------------------

    @Test
    void clientWithoutAddonJoiningActivatedServerFollowsServer() {
        state.serverActivationReceived(true);
        assertTrue(state.isEnabled(), "the add-on is only needed where the server runs");
        state.remoteDisconnected();
        assertFalse(state.isEnabled(), "leaving the server forgets its activation");
    }

    @Test
    void clientWithAddonJoiningServerWithoutAddonStaysFlat() {
        state.register("layeredblockslopes");
        state.serverActivationReceived(false);
        assertFalse(state.isEnabled(), "client must match the server's flat collision");
    }

    @Test
    void clientWithAddonJoiningServerWithoutThePayloadFollowsLegacyKeyOnly() {
        // An older Layered Blocks server never sends the payload; only NeoForge's config sync
        // reaches the client, carrying the legacy key.
        state.register("layeredblockslopes");
        assertFalse(state.isEnabled());
        legacy.set(true);
        assertTrue(state.isEnabled());
    }

    @Test
    void legacyServerStaysOnForClientWithoutAddon() {
        legacy.set(true); // synced from the server's SERVER config
        state.serverActivationReceived(false);
        assertTrue(state.isEnabled());
    }

    @Test
    void reconnectingToADifferentServerDoesNotCarryTheOldActivation() {
        state.serverActivationReceived(true);
        state.remoteDisconnected();
        state.serverActivationReceived(false);
        assertFalse(state.isEnabled());
    }

    // --- singleplayer / LAN host (one JVM, shared state) ------------------------------------

    @Test
    void singleplayerWithAddonServerAndClientAgree() {
        state.register("layeredblockslopes");
        state.logicalServerStarting();
        assertTrue(state.isEnabled(), "integrated server side");
        state.serverActivationReceived(state.attachedServerActivated()); // payload to the local client
        assertTrue(state.isEnabled(), "local client side, same instance");
        state.logicalServerStopped();
        assertFalse(state.isEnabled());
    }

    @Test
    void singleplayerWithoutAddonIsFlat() {
        state.logicalServerStarting();
        state.serverActivationReceived(state.attachedServerActivated());
        assertFalse(state.isEnabled());
    }

    // --- refresh hook ----------------------------------------------------------------------

    @Test
    void listenerFiresOnlyWhenTheEffectiveStateFlips() {
        AtomicInteger flips = new AtomicInteger();
        state.setEffectiveChangeListener(flips::incrementAndGet);

        state.serverActivationReceived(false);
        assertEquals(0, flips.get(), "flat to flat is not a change");
        state.serverActivationReceived(true);
        assertEquals(1, flips.get());
        state.tracking(() -> legacy.set(true));
        assertEquals(1, flips.get(), "already on via the server: a legacy change is not a flip");
        state.remoteDisconnected();
        assertEquals(1, flips.get(), "still on via the legacy key");
        state.tracking(() -> legacy.set(false));
        assertEquals(2, flips.get());
    }
}
