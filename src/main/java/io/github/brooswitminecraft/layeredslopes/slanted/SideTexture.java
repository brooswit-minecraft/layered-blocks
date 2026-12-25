package io.github.brooswitminecraft.layeredslopes.slanted;

/**
 * Which texture row a sloped side shows at a given height. One block of height is always the whole
 * texture, as on the flat layers and on full blocks; only where the texture is held and which way up it
 * runs differ.
 *
 * <p>Read from the flat model's own side: most materials hold their texture to the block (the bottom
 * row at height 0, the top row at height 1), so a side lines up with the full block beside it. Podzol,
 * grass and nylium floor layers instead start their texture at the layer's top edge, to keep the
 * covered strip there, so on a slope the texture follows that edge. Nylium ceiling layers do the same at
 * their lower edge with the texture turned over, because that is the side their nylium is on.
 *
 * <p>Free of Minecraft types so the unit tests can reach it.
 *
 * @param followsEdge whether the texture moves with the sloped edge
 * @param edgeV       the texture position (0 top, 1 bottom) shown at the sloped edge when it does
 * @param flipped     whether the texture is turned over, its top row lowest
 */
record SideTexture(boolean followsEdge, float edgeV, boolean flipped) {
    /** Held to the block, upright: the bottom row at height 0, the top row at height 1. */
    static final SideTexture BLOCK = new SideTexture(false, 0f, false);
    /** Held to the block, turned over: the top row at height 0, the bottom row at height 1. */
    static final SideTexture BLOCK_FLIPPED = new SideTexture(false, 0f, true);

    /**
     * @param flatV texture position at the flat model's fixed edge (height 0 on a floor, 1 on a ceiling)
     * @param edgeV texture position at the flat model's other edge, the one a slope moves
     */
    static SideTexture of(float flatV, float edgeV, boolean ceiling) {
        // The fixed edge is the upper one on a ceiling and the lower one on a floor.
        boolean flipped = ceiling ? flatV > edgeV : flatV < edgeV;
        // Baked models pull texture positions a hair inwards, so compare and keep whole rows.
        if (Math.round(flatV * 16f) == (ceiling == flipped ? 16 : 0)) {
            return flipped ? BLOCK_FLIPPED : BLOCK;
        }
        return new SideTexture(true, Math.round(edgeV * 16f) / 16f, flipped);
    }

    /**
     * Texture position at height {@code y}, on the part of the side where the sloped edge is at height
     * {@code edgeY} (both 0 to 1 within the block).
     */
    float v(float y, float edgeY) {
        if (!followsEdge) {
            return flipped ? y : 1f - y;
        }
        return flipped ? edgeV + y - edgeY : edgeV + edgeY - y;
    }
}
