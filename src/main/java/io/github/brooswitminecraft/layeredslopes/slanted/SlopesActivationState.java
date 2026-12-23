package io.github.brooswitminecraft.layeredslopes.slanted;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/**
 * The single place that decides whether slanted reshaping is in effect right now, combining the
 * two inputs Layered Block Slopes can come from:
 *
 * <ol>
 *   <li>the legacy {@code enableSlantedSlopes} SERVER config key ({@link SlantedSlopesConfig}),
 *       unchanged -- a pack that explicitly set it to {@code true} keeps slopes with or without
 *       the add-on, and NeoForge's own SERVER-config sync still carries it to clients;</li>
 *   <li>an add-on activation (see {@link LayeredBlockSlopes#registerActivation}) registered on the
 *       logical server this game is attached to.</li>
 * </ol>
 *
 * <p>Effective state is {@code legacy || attachedServerActivated} ({@link #effective}). "Attached
 * server" is deliberately not "this JVM": a physical client with the add-on installed that joins
 * a dedicated server WITHOUT it must stay flat, because the server resolves collision flat and the
 * client predicts movement against its own shapes. So the add-on half is tracked per connection:
 *
 * <ul>
 *   <li>on the logical server (dedicated, or the integrated server of singleplayer/LAN), it is
 *       this JVM's own registered activations, captured when the server starts
 *       ({@link #logicalServerStarting}) and cleared when it stops;</li>
 *   <li>on a client connected to a REMOTE server, it is whatever that server reported in
 *       {@link SlopesActivationPayload} ({@link #serverActivationReceived}), cleared on
 *       disconnect ({@link #remoteDisconnected}). A server too old to send the payload never
 *       sets it, so such a client follows the legacy key alone -- exactly what that server
 *       itself does.</li>
 * </ul>
 *
 * <p>In singleplayer the integrated server and the client share this one instance: the server
 * sets the flag on start and the payload to its own local client carries the same value, so the
 * two sides can never disagree.
 *
 * <p>Instance-based (one production {@link #INSTANCE}) so no-boot unit tests can drive every
 * transition on a fresh object without leaking global state between tests.
 */
final class SlopesActivationState {
    /** NeoForge's own mod id rule ({@code [a-z][a-z0-9_]{1,63}}). */
    private static final Pattern MOD_ID = Pattern.compile("[a-z][a-z0-9_]{1,63}");

    static final SlopesActivationState INSTANCE = new SlopesActivationState(SlantedSlopesConfig::legacyEnabled);

    private final BooleanSupplier legacy;
    private final Set<String> activations = new ConcurrentSkipListSet<>();
    private volatile boolean attachedServerActivated;
    private volatile boolean logicalServerRunning;
    private volatile Runnable effectiveChangeListener = () -> {};

    SlopesActivationState(BooleanSupplier legacy) {
        this.legacy = Objects.requireNonNull(legacy, "legacy");
    }

    /** The whole truth table: slopes are on if the legacy key is explicitly on, or the attached server is activated. */
    static boolean effective(boolean legacyEnabled, boolean serverActivated) {
        return legacyEnabled || serverActivated;
    }

    /**
     * Whether a client that cannot hear the server's activation (an older Layered Blocks without
     * the {@link SlopesActivationPayload} channel) must be refused. Only when the activation is
     * the ONLY reason slopes are on: such a client still gets the legacy key through NeoForge's
     * SERVER-config sync, so with {@code enableSlantedSlopes = true} (or no activation at all) it
     * already agrees with the server and may join. With an activation and a legacy {@code false},
     * it would render and predict collision flat while the server collides against slopes.
     */
    static boolean refusesClientWithoutChannel(boolean legacyEnabled, boolean serverActivated) {
        return serverActivated && !legacyEnabled;
    }

    /** {@link #refusesClientWithoutChannel(boolean, boolean)} for this game's current state. */
    boolean refusesClientWithoutChannel() {
        return refusesClientWithoutChannel(legacy.getAsBoolean(), attachedServerActivated);
    }

    /** Never throws; two volatile reads. */
    boolean isEnabled() {
        return effective(legacy.getAsBoolean(), attachedServerActivated);
    }

    /**
     * Records an activation from {@code modId}. Returns {@code true} the first time a given mod id
     * registers, {@code false} on a repeat (idempotent). Does not change a logical server that is
     * already running (see {@link #lateRegistration}): that server keeps its captured state until
     * it restarts, so the effective state never flips mid-session.
     */
    boolean register(String modId) {
        if (modId == null || !MOD_ID.matcher(modId).matches()) {
            throw new IllegalArgumentException("not a valid mod id: " + modId);
        }
        return activations.add(modId);
    }

    /** Whether a logical server in this JVM already captured its state (a registration now applies only after restart). */
    boolean lateRegistration() {
        return logicalServerRunning;
    }

    /** Whether any mod in THIS game instance registered an activation (not necessarily in effect: see class doc). */
    boolean hasLocalActivation() {
        return !activations.isEmpty();
    }

    /** Sorted, read-only view of the registered activations. */
    Set<String> activations() {
        return Collections.unmodifiableSet(activations);
    }

    /** What the server this game is attached to reported (or, on the logical server, captured) about activation. */
    boolean attachedServerActivated() {
        return attachedServerActivated;
    }

    /** Logical server: capture this JVM's activations as the server's state. */
    void logicalServerStarting() {
        tracking(() -> {
            logicalServerRunning = true;
            attachedServerActivated = hasLocalActivation();
        });
    }

    /** Logical server: the server is gone; nothing is attached any more. */
    void logicalServerStopped() {
        tracking(() -> {
            logicalServerRunning = false;
            attachedServerActivated = false;
        });
    }

    /** Client: the attached server reported its activation state. */
    void serverActivationReceived(boolean serverActivated) {
        tracking(() -> attachedServerActivated = serverActivated);
    }

    /**
     * Client: left a REMOTE server. Not called for a memory connection (singleplayer/LAN host),
     * where {@link #logicalServerStopped} clears the flag once the integrated server is actually
     * done ticking, so its last ticks never run with a different shape than the rest of the session.
     */
    void remoteDisconnected() {
        tracking(() -> attachedServerActivated = false);
    }

    /**
     * Runs {@code mutation} and notifies the effective-change listener if {@link #isEnabled}
     * flipped. Also used by {@link SlantedSlopesConfig}'s load/reload/unload handlers so a legacy
     * key change refreshes rendering through the same path.
     */
    synchronized void tracking(Runnable mutation) {
        boolean before = isEnabled();
        mutation.run();
        if (before != isEnabled()) {
            effectiveChangeListener.run();
        }
    }

    /** Client-only hook (rebuilds chunk meshes); the server never sets one. */
    void setEffectiveChangeListener(Runnable listener) {
        effectiveChangeListener = Objects.requireNonNull(listener, "listener");
    }
}
