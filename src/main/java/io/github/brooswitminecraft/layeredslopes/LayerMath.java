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
}
