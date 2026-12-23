package io.github.brooswitminecraft.layeredslopes.slanted;

import java.util.Set;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

/**
 * Public API for turning on Layered Block Slopes (the slanted reshaping already implemented in
 * this package) from another mod -- in practice the optional "Layered Block Slopes" add-on, whose
 * whole job is one call to {@link #registerActivation} from its mod constructor.
 *
 * <p>Everything else stays here in Layered Blocks: geometry, collision, rendering, block IDs and
 * world data. Activating adds no blocks, writes no config and changes no save data; it only
 * switches {@code LayeredBlock}'s existing shape/render paths from flat to slanted.
 *
 * <p>Effective state is {@code enableSlantedSlopes (legacy SERVER config key, unchanged) OR an
 * activation registered on the logical server this game is attached to}:
 *
 * <pre>
 *   legacy enableSlantedSlopes | activation on server | slopes
 *   ---------------------------+----------------------+-------
 *   false (default)            | none                 | off
 *   false (default)            | registered           | on
 *   true                       | none                 | on
 *   true                       | registered           | on
 * </pre>
 *
 * <p>Clients follow the server: a dedicated server tells each connecting client whether it is
 * activated, so the add-on only needs to be installed where the server runs (and in a
 * singleplayer/LAN-host game, which is its own server). A client that has the add-on but joins a
 * server without it stays flat, matching that server's collision. Nothing is written to the
 * config file, so adding the add-on to an existing world turns slopes on and removing it turns
 * them off again, unless {@code enableSlantedSlopes} itself is {@code true}.
 *
 * <p>An older Layered Blocks client (no activation channel) only knows the legacy key. It may join
 * wherever that key already matches the server; where the activation alone turns slopes on, the
 * server disconnects it with a message asking for a Layered Blocks update, instead of letting it
 * render flat against sloped collision.
 *
 * <p>Call {@link #registerActivation} during mod construction or common setup. A registration made
 * after a logical server has started applies from that server's next start, never mid-session.
 */
public final class LayeredBlockSlopes {
    private static final Logger LOGGER = LogUtils.getLogger();

    private LayeredBlockSlopes() {}

    /**
     * Turns slopes on for any logical server this game starts, on behalf of {@code modId} (the
     * calling mod's own id). Idempotent; thread-safe.
     *
     * @throws IllegalArgumentException if {@code modId} is not a valid mod id
     */
    public static void registerActivation(String modId) {
        SlopesActivationState state = SlopesActivationState.INSTANCE;
        boolean added = state.register(modId);
        if (!added) {
            return;
        }
        if (state.lateRegistration()) {
            LOGGER.warn("Layered Block Slopes: activation by {} registered after the server started; "
                    + "it applies from the next server start", modId);
        } else {
            LOGGER.info("Layered Block Slopes: activated by {}", modId);
        }
    }

    /** Whether any mod in this game instance registered an activation. */
    public static boolean isActive() {
        return SlopesActivationState.INSTANCE.hasLocalActivation();
    }

    /** The mod ids that registered an activation, sorted and read-only. */
    public static Set<String> activations() {
        return SlopesActivationState.INSTANCE.activations();
    }

    /**
     * Whether slopes are in effect right now on this side (the same value every shape and render
     * path reads). Safe from any thread at any time; never throws.
     */
    public static boolean isEnabled() {
        return SlantedSlopesConfig.isEnabled();
    }
}
