package io.github.brooswitminecraft.layeredslopes.slanted;

import java.util.function.Supplier;

import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;

/**
 * Opt-in switch for MINECRAFT-625: reshaping EXISTING registered layered blocks ({@code
 * LayeredBlock}/{@code LayeredGrassBlock}/{@code GravityLayeredBlock}) in place with shared-corner
 * slopes, instead of their stock flat per-layer-count profile. Off by default -- this is a
 * behavior change to blocks every world already has, not new content, so it must be a deliberate
 * opt-in (see the ticket: "Implementation must be opt-in ... but once enabled it must act
 * AUTOMATICALLY on existing eligible blocks -- no per-block manual opt-in").
 *
 * <p>Read on both sides (collision shaping is server-authoritative, rendering is client-only), so
 * this MUST be a {@code SERVER}-type config, not {@code COMMON}: NeoForge's {@code
 * ConfigSync.syncConfigs()} only transmits {@code ModConfig.Type.SERVER} configs to connecting
 * clients -- {@code COMMON} configs are each side's own local file and are never synced at all
 * (confirmed against NeoForge's own {@code ConfigSync} source; see PR #7 review, second round).
 * Registering this as {@code COMMON} let a dedicated server enable the feature while every
 * connected client silently kept rendering with its own local (default-off) value -- the server
 * would collide with slopes while clients rendered flat boxes, or vice versa. Registered as
 * {@code SERVER} in {@code LayeredSlopesMod}, the authoritative value lives on the server and
 * NeoForge overlays the synced value into this same in-memory {@link ModConfigSpec} on every
 * connected client, so {@link #isEnabled()} -- called fresh on every query, never cached -- reads
 * the server's value on both sides once synced, with no separate client-only copy to drift out of
 * sync. In a single-player/integrated-server game there is nothing to sync (client and server are
 * the same process), so the local value simply applies directly, same as before.
 *
 * <p>MINECRAFT-626 round 9 (John, v0.5.5 Zippy teardown crash): {@link LayeredBlock#getShape}
 * calling {@link #isEnabled} unguarded already had ONE documented lifecycle hazard --
 * {@code LayeredBlock#useShapeForLightOcclusion}'s own doc explains why THAT call site is
 * deliberately never gated on this config at all, because {@code RegisterEvent} fires before
 * common configs load, so reading the config that early throws {@code IllegalStateException:
 * Cannot get config value before config is loaded}. This is the SAME exception, but at the OTHER
 * end of the lifecycle: a chunk-render worker thread can still be mid-tessellation of a layered
 * block during client disconnect/shutdown, racing past the point where this (client-side, for
 * render purposes) config has already been torn down.
 *
 * <p>MINECRAFT-626 round 9's FIRST fix here -- {@code SPEC.isLoaded() && ENABLE_SLANTED_SLOPES
 * .get()} -- was itself a TOCTOU race (Wroosbit review, round 10): {@code isLoaded()} and {@code
 * get()} are two separate calls, so NeoForge's own config-unload can land in between them on
 * another thread -- the check passes, unload happens, then {@code get()} throws the exact same
 * exception this was meant to fix. Round 10 removes the live {@code ConfigValue} read from {@link
 * #isEnabled} ENTIRELY: {@link #cachedEnabled} is a single {@code volatile boolean} this class
 * updates ONLY from NeoForge's own config lifecycle events ({@link #onLoad}/{@link #onReload}/
 * {@link #onUnload}, registered on the mod event bus by {@link LayeredSlopesMod}) -- each of
 * which fires synchronously with an actual load/reload/unload, on the thread doing that work, so
 * reading {@code ENABLE_SLANTED_SLOPES.get()} from INSIDE one of those handlers is always safe
 * (the config is, by definition, in exactly the state the event announces at that moment -- no
 * gap for another thread's unload to land in). {@link #isEnabled} itself becomes a single
 * volatile-field read: it can never throw, never races the live config object, and needs no
 * check-then-act at the call site at all. This also PRESERVES the sync behavior described above:
 * {@code Reloading} is the same event NeoForge's {@code ConfigSync} fires on a connecting client
 * when it applies the server's synced value (confirmed against the decompiled {@code
 * ConfigTracker}/{@code ModConfig} call chain {@code ConfigSync#receiveSyncedConfig} reaches), so
 * {@link #cachedEnabled} updates to the real synced value exactly when the client actually
 * receives it, same as the value it had always read live before this round -- not frozen at
 * whatever it was during registration.
 *
 * <p>MINECRAFT-626 round 16 (John's implementation direction, after PR #15's riser-merge result):
 * instead of (or alongside) merging monotonic risers after the fact, John asked for the
 * underlying collision grid RESOLUTION itself to become a server-admin-configurable choice, same
 * pattern as {@link #ENABLE_SLANTED_SLOPES} -- {@link #COLLISION_GRID_SIZE}, defaulting to
 * {@value #DEFAULT_COLLISION_GRID_SIZE} ({@code 3x3}, far coarser than the old fixed {@code
 * 16x16}). Same {@code SERVER}-type reasoning as {@link #ENABLE_SLANTED_SLOPES} applies: this
 * changes the COLLISION shape every connected client's own movement physically experiences, so a
 * dedicated server and its clients disagreeing on grid resolution would mean clients predicting
 * movement against a shape different from what the server actually resolves collision with --
 * the exact server/client mismatch {@link #ENABLE_SLANTED_SLOPES}'s own doc already explains the
 * cost of getting wrong for the on/off switch itself. {@link #cachedCollisionGridSize} is kept
 * current by the SAME lifecycle events (not a separate set), for the same reasons.
 *
 * <p>Layered Block Slopes add-on: {@link #ENABLE_SLANTED_SLOPES} stays the ONE authority for
 * slopes, on both sides, for exactly the sync reason above. The add-on does not add a second
 * switch or a network channel; it only changes this key's DEFAULT. The default is a supplier,
 * {@link LayeredBlockSlopes#slopesOnByDefault()}, which is {@code true} once any mod called
 * {@link LayeredBlockSlopes#enableSlopesByDefault} from its constructor and {@code false}
 * otherwise. NeoForge evaluates a default only when it creates {@code layeredslopes-server.toml}
 * (on NeoForge 21.1 the server's {@code config/} copy; a {@code <world>/serverconfig/} copy is a
 * per-world override that NeoForge only reads and corrects) or fills in a missing or invalid key
 * while correcting it, and SERVER configs load when a server starts, after every mod constructor
 * ran.
 * A value already in the file is never rewritten by this mod: an explicit {@code true} stays
 * sloped and a written {@code false} stays flat, with or without the add-on. Whatever value the
 * server ends up with reaches every client, including older Layered Blocks clients that predate
 * the add-on (they have the same key), through the same SERVER-config sync.
 */
public final class SlantedSlopesConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue ENABLE_SLANTED_SLOPES;
    public static final ModConfigSpec.IntValue COLLISION_GRID_SIZE;

    /** John's round-16 default -- far coarser than the fixed {@code 16x16} grid PR #15 started from. */
    public static final int DEFAULT_COLLISION_GRID_SIZE = 3;

    /**
     * The default NeoForge writes for {@link #ENABLE_SLANTED_SLOPES} when it creates (or fills a
     * missing key in) a world's server config: {@code true} when a mod such as the Layered Block
     * Slopes add-on asked for slopes by default, otherwise {@code false}. Evaluated lazily, each
     * time NeoForge asks, so registrations from mod constructors that run after this class
     * initializes still count. See this class's own doc.
     */
    private static final Supplier<Boolean> DEFAULT_ENABLED = LayeredBlockSlopes::slopesOnByDefault;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        ENABLE_SLANTED_SLOPES = builder
                .comment("When true, every existing layered block (floor- and ceiling-anchored alike) bridges "
                        + "shared corner heights with its touching eligible neighbors of the same registered "
                        + "block and anchor, rendering and colliding as a slope instead of a flat per-layer-count "
                        + "box. No new blocks, items, or IDs are added either way; this only changes the shape "
                        + "and appearance of blocks that already exist. Off by default; when this file is first "
                        + "created with the Layered Block Slopes add-on installed, it is written as true. An existing "
                        + "value is never changed.")
                .define("enableSlantedSlopes", DEFAULT_ENABLED);
        COLLISION_GRID_SIZE = builder
                .comment("The resolution (boxes per axis) SlantedRampShapes decomposes a slanted cell's "
                        + "COLLISION shape into -- collision only, never the rendered slope, which is unaffected "
                        + "by this value. Higher values track the true sloped surface more closely (smaller "
                        + "per-box deviation) but create more, narrower boxes -- vanilla's own real step-up "
                        + "algorithm climbs each adjacent-box riser as its own separate tick even when every "
                        + "single riser is individually well under the 0.6-block auto-step threshold, so a very "
                        + "fine grid can make an entity feel like it's catching on a staircase of tiny steps "
                        + "while climbing a slope that should feel smooth (MINECRAFT-626). Lower values use "
                        + "fewer, taller boxes -- smoother to climb, but a larger possible gap between the "
                        + "collision shape and the rendered slope at any single point.")
                .defineInRange("collisionGridSize", DEFAULT_COLLISION_GRID_SIZE, 1, 16);
        SPEC = builder.build();
    }

    /**
     * The lifecycle-published value {@link #isEnabled} actually reads -- see this class's own
     * doc. Starts {@code false} (this config's own documented default), matching what {@link
     * #isEnabled} would have reported before this config ever loaded anyway, before the FIRST
     * {@link #onLoad} ever fires.
     */
    private static volatile boolean cachedEnabled = false;

    /**
     * The lifecycle-published value {@link #collisionGridSize} actually reads -- see this class's
     * own doc and {@link #cachedEnabled}'s for why. Package-private, not {@code private}, for the
     * exact same reason {@link #refreshFromLiveSpec} already is (round 9/10's own precedent): a
     * real {@code ModConfigEvent}/{@code ModConfig} cannot be constructed from a plain unit test
     * (confirmed again in round 18 -- {@code ModConfigSpec#acceptConfig} takes a sealed {@code
     * ILoadedConfig} only FML's own internal implementation can supply), so {@code
     * SlantedRampShapesCacheReloadTest} drives this field directly to exercise what a real reload
     * would actually change, rather than reimplementing the lifecycle update logic.
     */
    static volatile int cachedCollisionGridSize = DEFAULT_COLLISION_GRID_SIZE;

    private SlantedSlopesConfig() {}

    /**
     * Whether in-place slanted reshaping is currently enabled. Safe to call from either side, at
     * any point in this config's lifecycle, from any thread -- a plain volatile-field read that
     * can never throw and never races a live config object, because it never touches one; see
     * this class's own doc for how {@link #cachedEnabled} stays current instead.
     */
    public static boolean isEnabled() {
        return cachedEnabled;
    }

    /**
     * The collision grid resolution (boxes per axis) {@link SlantedRampShapes} should decompose a
     * slanted cell's COLLISION shape into right now. Safe the same way {@link #isEnabled} is --
     * see this class's own doc.
     */
    public static int collisionGridSize() {
        return cachedCollisionGridSize;
    }

    /** Registered on the mod event bus by {@link LayeredSlopesMod}; fires once per config, on first load. */
    public static void onLoad(ModConfigEvent.Loading event) {
        if (isThisConfig(event.getConfig())) {
            refreshFromLiveSpec();
        }
    }

    /**
     * Registered on the mod event bus by {@link LayeredSlopesMod}; fires on a config file reload
     * AND on a connecting client applying this SERVER config's synced value (see this class's own
     * doc) -- the mechanism that keeps {@link #cachedEnabled} tracking the real synced value.
     */
    public static void onReload(ModConfigEvent.Reloading event) {
        if (isThisConfig(event.getConfig())) {
            refreshFromLiveSpec();
        }
    }

    /** Registered on the mod event bus by {@link LayeredSlopesMod}; fires on unload/disconnect teardown. */
    public static void onUnload(ModConfigEvent.Unloading event) {
        if (isThisConfig(event.getConfig())) {
            cachedEnabled = false;
            cachedCollisionGridSize = DEFAULT_COLLISION_GRID_SIZE;
        }
    }

    /**
     * The actual field update {@link #onLoad}/{@link #onReload} perform once they've confirmed
     * the event is about THIS config -- split out (package-private, not private) so {@code
     * SlantedSlopesConfigTest} can drive the real update logic directly. The harder-to-construct
     * part this deliberately skips re-testing is the one-line {@link #isThisConfig} dispatch
     * guard itself: {@code ModConfigEvent}/{@code ModConfig} are FML-internal types with
     * package-private constructors this module cannot build a real instance of outside a running
     * mod-loaded game -- exactly the same construction wall round 8/9 already hit for real
     * {@code Block}s, for the same underlying reason (these are all objects FML itself is
     * supposed to be the only thing that ever creates).
     */
    static void refreshFromLiveSpec() {
        cachedEnabled = ENABLE_SLANTED_SLOPES.get();
        cachedCollisionGridSize = COLLISION_GRID_SIZE.get();
    }

    /**
     * NeoForge's mod event bus only ever delivers {@link ModConfigEvent} for THIS mod's own
     * configs, so in practice every event reaching {@link #onLoad}/{@link #onReload}/{@link
     * #onUnload} already is this one -- this check is a defensive no-op today, kept so a future
     * second config file registered by this mod can't silently cross-update this flag.
     */
    private static boolean isThisConfig(ModConfig config) {
        IConfigSpec spec = config.getSpec();
        return spec == SPEC;
    }
}
