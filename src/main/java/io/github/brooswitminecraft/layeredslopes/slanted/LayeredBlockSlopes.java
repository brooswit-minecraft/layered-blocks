package io.github.brooswitminecraft.layeredslopes.slanted;

import java.util.Collections;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.regex.Pattern;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

/**
 * Public API for the Layered Block Slopes add-on (or any other mod) to turn slopes on by default.
 *
 * <p>Slopes have exactly one switch: the SERVER config key {@code enableSlantedSlopes} in
 * {@code layeredslopes-server.toml} (see {@link SlantedSlopesConfig}). On NeoForge 21.1 that file is
 * the server's {@code config/layeredslopes-server.toml}, or a per-world override in
 * {@code <world>/serverconfig/} when one exists.
 * NeoForge syncs that key from the server to every connecting client, including older Layered
 * Blocks clients, so render and collision agree on both sides. This API does not add a second
 * switch. It only changes the value NeoForge writes for that key when it creates the file:
 *
 * <ul>
 *   <li>No mod called {@link #enableSlopesByDefault}: a new file gets {@code false} (flat).</li>
 *   <li>At least one mod called it (the add-on does, from its constructor): a new file gets
 *       {@code true} (sloped), with no setup step.</li>
 *   <li>A file that already has a value keeps it. Layered Blocks never rewrites it, so an existing
 *       world keeps whatever it says (explicit {@code true} stays sloped, a written {@code false}
 *       stays flat) whether the add-on is added or removed later.</li>
 * </ul>
 *
 * <p>Call {@link #enableSlopesByDefault} from your mod constructor. Every mod constructor runs
 * before any server, dedicated or integrated, creates its server config, so the request is in
 * place in time. A request made later only affects server config files created after it.
 */
public final class LayeredBlockSlopes {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** NeoForge's own mod id rule ({@code [a-z][a-z0-9_]{1,63}}). */
    private static final Pattern MOD_ID = Pattern.compile("[a-z][a-z0-9_]{1,63}");

    private static final NavigableSet<String> REQUESTERS = new ConcurrentSkipListSet<>();

    private LayeredBlockSlopes() {}

    /**
     * Asks for {@code enableSlantedSlopes} to default to {@code true} in server config files
     * created from now on, on behalf of {@code modId} (the calling mod's own id). Never changes a
     * value already in a file. Idempotent and thread-safe.
     *
     * @throws IllegalArgumentException if {@code modId} is not a valid mod id
     */
    public static void enableSlopesByDefault(String modId) {
        if (modId == null || !MOD_ID.matcher(modId).matches()) {
            throw new IllegalArgumentException("not a valid mod id: " + modId);
        }
        if (REQUESTERS.add(modId)) {
            LOGGER.info("Layered Block Slopes: {} turns slopes on by default for new server configs "
                    + "(enableSlantedSlopes); existing values are kept", modId);
        }
    }

    /**
     * The default NeoForge uses for {@code enableSlantedSlopes} right now: {@code true} once any
     * mod called {@link #enableSlopesByDefault}, otherwise {@code false}.
     */
    public static boolean slopesOnByDefault() {
        return !REQUESTERS.isEmpty();
    }

    /** The mod ids that asked for slopes by default, sorted and read-only. */
    public static Set<String> defaultRequesters() {
        return Collections.unmodifiableSet(new TreeSet<>(REQUESTERS));
    }

    /**
     * Whether slopes are in effect right now on this side: the loaded (or, on a client, synced)
     * value of {@code enableSlantedSlopes}, the same value every shape and render path reads.
     * Safe from any thread at any time; never throws.
     */
    public static boolean isEnabled() {
        return SlantedSlopesConfig.isEnabled();
    }

    /** Test-only: forgets every request, so unit tests start from a base-only game. */
    static void clearForTests() {
        REQUESTERS.clear();
    }
}
