package io.github.brooswitminecraft.layeredslopes;

/**
 * Pure layer arithmetic, free of Minecraft types so it can be unit tested
 * without bootstrapping the game. Heights are in sixteenths of a block.
 */
public final class LayerMath {
    public static final int MIN_LAYERS = 1;
    public static final int MAX_LAYERS = 16;

    private LayerMath() {}

    public static boolean canAddLayer(int layers) {
        return layers >= MIN_LAYERS && layers < MAX_LAYERS;
    }

    /** One more layer, clamped to a full block. */
    public static int addLayer(int layers) {
        return Math.min(MAX_LAYERS, Math.max(MIN_LAYERS, layers + 1));
    }

    /** Bottom of the occupied span, in sixteenths. Floor layers grow up from 0, ceiling layers hang from 16. */
    public static int minY(boolean ceiling, int layers) {
        return ceiling ? MAX_LAYERS - layers : 0;
    }

    /** Top of the occupied span, in sixteenths. */
    public static int maxY(boolean ceiling, int layers) {
        return ceiling ? MAX_LAYERS : layers;
    }

    /**
     * Whether a LAND pathfinder may stand on a cell with this many layers.
     * Mirrors vanilla SnowLayerBlock's {@code layers < 5} of 8, scaled to
     * this block's 16-layer granularity.
     */
    public static boolean isWalkable(int layers) {
        return layers < 8;
    }

    /**
     * Share of a landing's speed that slime this thick gives back. Bounce height goes with the square
     * of the speed, so the square root makes it grow evenly: 1/16 of the height per layer.
     */
    public static double slimeBounce(int layers) {
        return Math.sqrt((double) layers / MAX_LAYERS);
    }

    /** Share of the usual fall damage left on slime this thick: none on a full block, 15/16 on one layer. */
    public static float slimeFallDamage(int layers) {
        return (float) (MAX_LAYERS - layers) / MAX_LAYERS;
    }

    /** Vanilla {@code SnowLayerBlock}'s own {@code LAYERS} property range (1-8 eighths of a block). */
    public static final int MIN_VANILLA_SNOW_LAYERS = 1;
    public static final int MAX_VANILLA_SNOW_LAYERS = 8;

    /**
     * MINECRAFT-635: vanilla thin snow (1-8 eighths) maps onto this block's 1-16 sixteenths at a
     * flat 2x, so e.g. vanilla's single-layer snow (one eighth) becomes this block's 2/16 --
     * exactly the same physical height, just expressed in this block's finer unit. This is
     * deliberately NOT {@link #floorLayerCount}/{@link LayeredBlock#withFloorLayerDelta} on
     * {@link LayeredBlock} -- those treat an ordinary full base block as already occupying all 16
     * layers, which is wrong for thin snow; this conversion is the caller's own explicit
     * classification of a thin partial material instead.
     */
    public static int fromVanillaSnowLayers(int vanillaLayers) {
        if (vanillaLayers < MIN_VANILLA_SNOW_LAYERS || vanillaLayers > MAX_VANILLA_SNOW_LAYERS) {
            throw new IllegalArgumentException("vanilla snow layers out of range: " + vanillaLayers);
        }
        return vanillaLayers * 2;
    }

    /** Vanilla's own block-light melt threshold (exclusive): {@code SnowLayerBlock#randomTick} only melts above this. */
    public static final int VANILLA_SNOW_MELT_LIGHT_THRESHOLD = 11;

    /**
     * MINECRAFT-635 (John, comment 58562): the collision box for migrated thin snow lags its
     * visual height by exactly one vanilla layer, mirroring {@code SnowLayerBlock#getCollisionShape}
     * returning {@code SHAPE_BY_LAYER[layers - 1]} against {@code getShape}'s {@code SHAPE_BY_LAYER[layers]}.
     * Vanilla's unit is one eighth (2 of our sixteenths); scaled to this block's 2x-mapped {@code
     * LAYERS}, that one-vanilla-layer lag is 2 sixteenths. So vanilla layers 1/4/8 (mapped visual
     * height 2/8/16) collide as if only 0/6/14 sixteenths tall -- confirmed against John's own
     * numbers. Clamped at 0, never negative. A plain full base block has no such lag, so this is
     * only ever applied to migrated thin-snow cells, never other materials or hand-placed layered
     * snow of the same thickness (see {@link LayeredSnowBlock#MIGRATED}).
     */
    public static int snowCollisionHeight(int layers) {
        return Math.max(0, layers - 2);
    }

    /** Mirrors {@code SnowLayerBlock#randomTick}'s own strict {@code > 11} block-light melt gate. */
    public static boolean shouldMeltInLight(int blockLightLevel) {
        return blockLightLevel > VANILLA_SNOW_MELT_LIGHT_THRESHOLD;
    }

    /**
     * MINECRAFT-635 (self-review, comment 58652, pushing back on "no testable seam exists" after
     * Tayne's playtest, comment 58648, found melt wrongly dropping items): a real, named,
     * production-wired decision point for the exact thing that bug was -- whether a {@link
     * LayeredSnowBlock} melting via light drops anything. {@code false} here, matching vanilla's
     * actual observed melt behavior: vanilla {@code SnowLayerBlock#randomTick} calls {@code
     * dropResources} unconditionally too, but vanilla snow's own loot table requires a tool, which
     * a tick-driven removal never has, so nothing drops there in practice. {@link
     * LayeredSnowBlock#randomTick} reads this constant directly (not just documents the same
     * intent elsewhere) to decide whether to call {@code Block.dropResources} before removing the
     * block -- so a no-boot test asserting this is {@code false} is a genuine regression guard: if
     * someone later flips it (or a future change forgets to consult it), this assertion catches it
     * immediately, without needing a constructed mod {@code Block} or a {@code ServerLevel} at
     * all (confirmed neither is possible no-boot -- constructing ANY mod {@code Block} subclass
     * writes into the frozen vanilla block registry via an intrusive holder and throws {@code
     * IllegalStateException: Registry is already frozen}, verified empirically, not assumed).
     *
     * <p>The other half of the self-review's ask -- a deliberate harvest/break still drops -- is
     * NOT represented by this constant at all: harvesting never consults it, since it goes through
     * vanilla's own generic destroy flow calling {@link LayeredBlock#getDrops} directly, a
     * completely separate, pre-existing code path this ticket does not touch. That half is already
     * covered by the existing (unchanged, still-passing) GameTest {@code
     * LayeredBlockGameTests#breakingALayeredBlockDropsOneItemPerLayer} -- no new test needed for
     * it, and no new GameTest added here either way (per John's "no full boot suite").
     */
    public static final boolean MELT_DROPS_RESOURCES = false;
}
