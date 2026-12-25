package io.github.brooswitminecraft.layeredslopes.slanted;

import net.neoforged.neoforge.client.model.data.ModelProperty;

/**
 * Carries one cell's resolved corner heights (see {@link CornerHeights.ResolvedCorners}) and
 * which anchor they belong to from {@link SlantedLayeredBakedModel#getModelData} (computed at
 * chunk-mesh-compile time, with real neighbor access -- see that class) through to {@link
 * SlantedLayeredBakedModel#getQuads}, which reads it back to build the slanted top/underside and
 * side quads. Not present in a cell's {@code ModelData} at all when slanted reshaping is disabled
 * or this state's anchor has nothing to bridge; {@link SlantedLayeredBakedModel} falls back to
 * delegating every face to the stock flat model in that case.
 */
public final class SlantedCornersProperty {
    public static final ModelProperty<CornerHeights.ResolvedCorners> CORNERS = new ModelProperty<>();
    static final ModelProperty<CapLighting> LIGHTING = new ModelProperty<>();

    private SlantedCornersProperty() {}
}
