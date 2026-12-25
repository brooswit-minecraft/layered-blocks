package io.github.brooswitminecraft.layeredslopes.slanted;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;

import io.github.brooswitminecraft.layeredslopes.Anchor;
import io.github.brooswitminecraft.layeredslopes.LayerMath;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.slanted.SlantedLayeredGeometry.Corner;
import io.github.brooswitminecraft.layeredslopes.slanted.CapLighting.Normal;

/**
 * MINECRAFT-625: a delegating {@link BakedModel} wrapper that, once {@link
 * SlantedSlopesConfig#isEnabled()}, redraws an EXISTING {@link LayeredBlock} state's cap face
 * (top for a floor-anchored cell, underside for a ceiling-anchored one) and its four side faces
 * from this cell's shared corner heights (see {@link CornerHeights}/{@link
 * SlantedLayeredGeometry}) instead of the stock flat per-layer-count faces. Every other face
 * (the one that stays flat either way -- the underside of a floor cell, or the top of a ceiling
 * one) and every other aspect of the model (particle icon, transforms, overrides...) is
 * delegated unchanged to the original baked model, so this never needs new texture assets.
 *
 * <p>This is the "model-data" render hook the MINECRAFT-625 brief anticipated as the seam for
 * EXISTING, non-block-entity blocks, replacing the MINECRAFT-621 prototype's {@code
 * BlockEntityRenderer} (which only existed because the prototype's block was a plain {@code
 * EntityBlock}): {@link #getModelData} is called by {@code SectionCompiler} for EVERY block at
 * chunk-mesh-compile time, WITH real neighbor read access (a {@code RenderChunkRegion}), even for
 * a block with no {@code BlockEntity} at all -- confirmed by reading {@code SectionCompiler}'s
 * own source (MINECRAFT-625 investigation), not assumed. That gives this model a neighbor-aware
 * sample at the exact point stock per-state baked models cannot reach one, without reintroducing
 * a block entity on every existing world's layered blocks (which MINECRAFT-625 rules out: "no
 * ... world conversion").
 *
 * <p>This re-derives geometry from whatever corner heights {@link #getModelData} resolved for
 * this compile, exactly like the prototype's renderer re-derived from live state every frame --
 * never cached on this model instance -- so corner heights can never drift out of sync with
 * {@link LayeredBlock#getCollisionShape}, which reads the exact same {@link
 * LayeredBlock#resolvedCorners}.
 *
 * <p>MINECRAFT-626: extends {@link BakedModelWrapper} rather than implementing {@link BakedModel}
 * directly -- this class used to do the latter, delegating only the handful of methods it
 * happened to call out explicitly, which silently missed {@code getRenderTypes(BlockState,
 * RandomSource, ModelData)}. Every state of every {@link LayeredBlock} gets wrapped in this model
 * UNCONDITIONALLY by {@link SlantedLayeredClientEvents} regardless of {@link
 * SlantedSlopesConfig#isEnabled()}, so a missed delegation here corrupts rendering even with the
 * feature flag off. {@code BakedModel}'s own default for that method defers to {@code
 * ItemBlockRenderTypes.getRenderLayers(state)}, which only knows about a small vanilla-hardcoded
 * block map and falls back to {@code RenderType.solid()} for anything else -- including every
 * layered block here. The REAL original model (baked from this block's {@code render_type:
 * "minecraft:cutout_mipped"} model JSON) overrides that method correctly, but this wrapper was
 * never forwarding to it, so the chunk renderer used {@code solid()} instead of {@code
 * cutoutMipped()} for every wrapped state. For layered grass's two-pass model specifically (a
 * base dirt-colored side quad plus a separately tinted, partially-transparent overlay quad -- see
 * {@code layered_grass_floor_N.json}), rendering via the solid pass means the overlay texture's
 * transparent pixels are no longer alpha-tested away: they paint through as their stored RGB,
 * which for this overlay texture is black -- exactly the "solid black side bands" symptom, and
 * exactly what this mod's own model-generator script already anticipated in a comment ("the
 * overlay texture has transparent pixels; in the solid layer they render black") when it set
 * {@code render_type} in the first place. {@link BakedModelWrapper} delegates every method
 * (including {@code getRenderTypes}, {@code getRenderPasses}, and the {@code TriState} AO
 * overload) to {@link #originalModel} by default, so only the geometry, model-data and lighting methods actually being changed
 * need overriding here, and no future NeoForge-added {@code BakedModel} method can be silently
 * missed the same way again.
 */
public final class SlantedLayeredBakedModel extends BakedModelWrapper<BakedModel> {
    @Nullable
    private final BakedModel nearlyFull;

    /**
     * @param nearlyFull for a 16-layer state, the same block's 15-layer model: a side that fills the
     *                   whole block does not show whether its texture belongs to the top edge
     */
    public SlantedLayeredBakedModel(BakedModel original, @Nullable BakedModel nearlyFull) {
        super(original);
        this.nearlyFull = nearlyFull;
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData modelData) {
        if (!SlantedSlopesConfig.isEnabled() || !(state.getBlock() instanceof LayeredBlock block)) {
            return modelData;
        }
        CornerHeights.ResolvedCorners corners = block.resolvedCorners(state, level, pos);
        boolean ceiling = state.getValue(LayeredBlock.ANCHOR) == Anchor.CEILING;
        CapLighting light = lighting(level, pos, corners, ceiling);
        return ModelData.builder().with(SlantedCornersProperty.CORNERS, corners)
                .with(SlantedCornersProperty.LIGHTING, light).build();
    }

    @Override
    public TriState useAmbientOcclusion(BlockState state, ModelData data, RenderType renderType) {
        // Directional flat-light mode shares one vanilla packed block/sky light
        // for all eight cap triangles. The AO path can choose a different
        // sample cell for an individual triangle whose Y bounds happen to
        // be flat against the block boundary, even with quad AO disabled.
        // Keep vanilla's AO behavior for the original unslanted model.
        return data.get(SlantedCornersProperty.LIGHTING) != null
                ? TriState.FALSE : originalModel.useAmbientOcclusion(state, data, renderType);
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand,
            ModelData data, @Nullable RenderType renderType) {
        CornerHeights.ResolvedCorners corners = data.get(SlantedCornersProperty.CORNERS);
        if (corners == null || state == null || !(state.getBlock() instanceof LayeredBlock)) {
            return originalModel.getQuads(state, side, rand, data, renderType);
        }
        boolean ceiling = state.getValue(LayeredBlock.ANCHOR) == Anchor.CEILING;
        return switch (FaceRoute.of(side, ceiling)) {
            // Every quad this model generates (the cap and the four sides) carries a real,
            // meaningful Direction (see capQuads/sideQuads' consumer.setDirection calls) -- none
            // of them belong in the null/"unculled" bucket. The chunk renderer calls getQuads
            // once per real Direction (each subject to neighbor-occlusion culling via
            // Block.shouldRenderFace) PLUS once with direction == null for quads that have no
            // cull face and must always render regardless of neighbors. Returning our directional
            // quads again there, on top of their own per-direction calls, rendered them TWICE and
            // made the null-bucket copy immune to neighbor culling (a real, reviewed defect on
            // this PR's first head -- see MINECRAFT-625 PR #7 review). The null bucket is NOT
            // always empty for a stock layered-block model, though (MINECRAFT-626 finding): a
            // model with a face that has no "cullface" in its JSON -- e.g. the tinted top, base
            // side, and overlay side faces of layered_grass_floor_N.json -- bakes that face into
            // this null bucket instead of its own directional bucket, even though the baked quad
            // still carries a real geometric Direction. Delegating that whole bucket unchanged (as
            // before) left the stock flat top/side/overlay quads rendering underneath/over this
            // model's generated ramp geometry at the same time -- the stippled-seam/z-fighting
            // symptom. Filter it down to only the faces this model has no generated replacement
            // for.
            case DELEGATE_NULL -> unreplacedNullBucketQuads(state, rand, data, renderType, ceiling);
            case DELEGATE_FLAT, DELEGATE_OTHER -> originalModel.getQuads(state, side, rand, data, renderType);
            case GENERATED_CAP -> capQuads(state, rand, corners, ceiling, renderType, data.get(SlantedCornersProperty.LIGHTING));
            case GENERATED_SIDE -> sideQuads(state, rand, corners, ceiling, side, renderType);
        };
    }

    /**
     * Which face-bucket a given {@code getQuads} call must be routed to -- isolated out of
     * {@link #getQuads(BlockState, Direction, RandomSource, ModelData, RenderType)} specifically
     * so it could be unit tested in isolation from everything else that method touches
     * (BlockState/ModelData/RenderType, none of which this logic actually needs). That attempt
     * confirmed a real, concrete constraint of this module rather than a style choice: this
     * module's {@code test} source set has no Minecraft classes on its compile classpath at all
     * -- only JUnit (see build.gradle's {@code dependencies} block) -- so even referencing the
     * plain {@link Direction} enum from a test here fails with "package net.minecraft.core does
     * not exist", confirmed by actually trying it. A {@code FaceRouteTest} is therefore not
     * feasible without promoting this module's test source set onto the Minecraft/NeoForge
     * classpath (a bigger, separate change) or laundering {@link Direction} through a
     * string/int surrogate the real call site doesn't use (which would stop testing the actual
     * code). Correctness here instead rests on this method's own small size, the inline reasoning
     * above, and {@code ./gradlew runGameTestServer} actually booting and passing with the
     * feature flipped both off and on (see MINECRAFT-625 PR #7 for that evidence) -- the
     * documented, ticket-sanctioned fallback for render-path behavior this module's unit tests
     * cannot reach.
     *
     * <p>This is the exact decision that had the duplication bug: {@code side == null} must
     * NEVER route to a generated bucket (that was the defect), and every real {@link Direction}
     * must route to EXACTLY one bucket, never two.
     */
    enum FaceRoute {
        /** The null/"unculled" bucket -- always delegates; never one of this model's own quads. */
        DELEGATE_NULL,
        /** The one face that stays flat either way (floor's underside, or ceiling's top). */
        DELEGATE_FLAT,
        /** A direction this model has no opinion on (shouldn't occur for a plain cube; kept as a safe fallback). */
        DELEGATE_OTHER,
        /** The reshaped cap: top for a floor cell, underside for a ceiling cell. */
        GENERATED_CAP,
        /** One of the four reshaped side walls. */
        GENERATED_SIDE;

        static FaceRoute of(@Nullable Direction side, boolean ceiling) {
            if (side == null) {
                return DELEGATE_NULL;
            }
            Direction capFace = ceiling ? Direction.DOWN : Direction.UP;
            Direction flatFace = ceiling ? Direction.UP : Direction.DOWN;
            if (side == flatFace) {
                return DELEGATE_FLAT;
            }
            if (side == capFace) {
                return GENERATED_CAP;
            }
            if (side.getAxis().isHorizontal()) {
                return GENERATED_SIDE;
            }
            return DELEGATE_OTHER;
        }
    }

    /**
     * Sample the four actual column surfaces around a WORLD corner. Derive
     * the reference cell from the shared vertex's world height, not the
     * rendering cell, so both cells (including vertical seams) obtain the
     * same normal. Inspect only the neighbouring columns and +/- 1 Y;
     * never force chunk loads. Missing air uses the shared surface itself.
     */
    private static Normal cornerNormal(SurfaceSamples samples, BlockPos pos,
            Corner corner, CornerHeights.ResolvedCorners corners, boolean ceiling) {
        int x = pos.getX() + (int)cornerX(corner);
        int z = pos.getZ() + (int)cornerZ(corner);
        double y = pos.getY() + (double)cornerY(corner, corners, ceiling);
        int reference = (int)Math.floor(y + (ceiling ? 1e-5 : -1e-5));
        return Normal.gradient(
                samples.near(x-1,z-1,reference,y),
                samples.near(x,  z-1,reference,y),
                samples.near(x-1,z,  reference,y),
                samples.near(x,  z,  reference,y), ceiling);
    }

    /** Cache the small 3x3x5 neighbourhood once per model-data request. */
    private static final class SurfaceSamples {
        private final BlockAndTintGetter level;
        private final BlockPos origin;
        private final Anchor anchor;
        private final double[] values = new double[45];
        private final byte[] kinds = new byte[45]; // zero unread, 1 no surface, 2 solid, 3 layer

        SurfaceSamples(BlockAndTintGetter level, BlockPos origin, boolean ceiling) {
            this.level = level;
            this.origin = origin;
            this.anchor = ceiling ? Anchor.CEILING : Anchor.FLOOR;
        }

        double near(int x, int z, int reference, double y) {
            double best = y;
            double bestDistance = Double.POSITIVE_INFINITY;
            boolean bestLayered = false;
            for (int dy = -1; dy <= 1; dy++) {
                int sy = reference + dy;
                if (sy < level.getMinBuildHeight() || sy >= level.getMaxBuildHeight()) continue;
                int index = ((sy-origin.getY()+2)*3 + (x-origin.getX()+1))*3 + z-origin.getZ()+1;
                if (kinds[index] == 0) read(index,new BlockPos(x,sy,z));
                if (kinds[index] == 1) continue;
                boolean layered = kinds[index] == 3;
                double surface = values[index];
                double distance = Math.abs(surface-y);
                // Strictly less than one block keeps the sampled slope within the
                // vanilla mesh-dirty radius even at an exact vertical section boundary.
                if (!CapLighting.withinCornerRange(distance)) continue;
                if (distance < bestDistance || (distance == bestDistance && layered && !bestLayered)) {
                    best = surface;
                    bestDistance = distance;
                    bestLayered = layered;
                }
            }
            return best;
        }

        private void read(int index, BlockPos sample) {
            kinds[index] = 1;
            BlockState nearby = CornerHeights.resolveLoadedState(level,sample);
            if (nearby == null) return;
            if (nearby.getBlock() instanceof LayeredBlock) {
                if (nearby.getValue(LayeredBlock.ANCHOR) != anchor) return;
                double height = nearby.getValue(LayeredBlock.LAYERS)/16.0;
                values[index] = sample.getY() + (anchor.isCeiling() ? 1.0-height : height);
                kinds[index] = 3;
            } else if (nearby.isCollisionShapeFullBlock(level,sample)) {
                values[index] = sample.getY() + (anchor.isCeiling() ? 0.0 : 1.0);
                kinds[index] = 2;
            }
        }
    }

    private static CapLighting lighting(BlockAndTintGetter level, BlockPos pos,
            CornerHeights.ResolvedCorners corners, boolean ceiling) {
        Direction direction = ceiling ? Direction.DOWN : Direction.UP;
        float flat = level.getShade(direction, true);
        float unshaded = level.getShade(direction, false);
        SurfaceSamples samples = new SurfaceSamples(level,pos,ceiling);
        return CapLighting.fromCorners(cornerNormal(samples,pos,Corner.NW,corners,ceiling),
                cornerNormal(samples,pos,Corner.NE,corners,ceiling),
                cornerNormal(samples,pos,Corner.SW,corners,ceiling),
                cornerNormal(samples,pos,Corner.SE,corners,ceiling), ceiling,
                n -> CapLighting.color(flat,level.getShade(n.x(),n.y(),n.z(),true),unshaded));
    }

    /** y in [0,1] (block-local fraction) for this corner, under {@code ceiling}'s mirrored mapping. */
    private static float cornerY(Corner corner, CornerHeights.ResolvedCorners corners, boolean ceiling) {
        double height = SlantedLayeredGeometry.heightOf(corner, corners.nw(), corners.ne(), corners.sw(), corners.se());
        return (float) ((ceiling ? (16 - height) : height) / 16.0);
    }

    private static float cornerX(Corner corner) {
        return (corner == Corner.NW || corner == Corner.SW) ? 0f : 1f;
    }

    private static float cornerZ(Corner corner) {
        return (corner == Corner.NW || corner == Corner.NE) ? 0f : 1f;
    }

    /**
     * The stock flat model's own {@code null}-bucket quads that this model has no generated
     * replacement for -- i.e. every face EXCEPT the reshaped cap and the four reshaped sides,
     * which this model regenerates itself from {@code corners} (see {@link #capQuads}/{@link
     * #sideQuads}). See the MINECRAFT-626 finding on {@link #getQuads(BlockState, Direction,
     * RandomSource, ModelData, RenderType)}'s {@code DELEGATE_NULL} case: a stock quad with no
     * "cullface" in its model JSON (e.g. layered grass's tinted top/side/overlay faces) bakes into
     * this null bucket keyed by its own real {@link BakedQuad#getDirection()}, not by which {@code
     * getQuads(..., direction, ...)} call retrieved it -- so simply forwarding the WHOLE bucket
     * left those flat faces rendering underneath/over this model's generated ramp geometry.
     */
    private List<BakedQuad> unreplacedNullBucketQuads(BlockState state, RandomSource rand, ModelData data,
            @Nullable RenderType renderType, boolean ceiling) {
        Direction capFace = ceiling ? Direction.DOWN : Direction.UP;
        List<BakedQuad> stock = originalModel.getQuads(state, null, rand, data, renderType);
        List<BakedQuad> kept = new ArrayList<>(stock.size());
        for (BakedQuad quad : stock) {
            Direction face = quad.getDirection();
            if (face != capFace && !face.getAxis().isHorizontal()) {
                kept.add(quad);
            }
        }
        return kept;
    }

    /**
     * Every stock quad -- across BOTH the {@code direction}-specific bucket and the null/unculled
     * bucket -- that actually, geometrically faces {@code direction} (per {@link
     * BakedQuad#getDirection()}), reused as-is for sprite/tint (no new texture assets). A stock
     * cube face commonly bakes into its matching directional bucket (e.g. a plain block's side),
     * but a face with no "cullface" in its model JSON bakes into the null bucket instead, keyed
     * only by its own geometric direction -- confirmed for layered grass's top/side/overlay faces
     * (MINECRAFT-626: {@code assets/.../layered_grass_floor_*.json} has no {@code cullface} on
     * any of those). Checking the directional bucket alone (the pre-fix behavior) found nothing
     * for grass and fell back to the particle icon -- the dirt-triangle/wrong-sprite symptom.
     * Grass's side also has TWO quads facing a given horizontal direction (a base pass and a
     * tinted overlay pass): both are returned here, in stock order, so a caller can regenerate
     * BOTH passes at the new ramp geometry instead of only the first one found.
     */
    private List<BakedQuad> referenceQuads(BlockState state, RandomSource rand, Direction direction) {
        return referenceQuads(originalModel, state, rand, direction);
    }

    private static List<BakedQuad> referenceQuads(BakedModel model, BlockState state, RandomSource rand,
            Direction direction) {
        List<BakedQuad> matches = new ArrayList<>();
        for (BakedQuad quad : model.getQuads(state, direction, rand)) {
            if (quad.getDirection() == direction) {
                matches.add(quad);
            }
        }
        if (!matches.isEmpty()) {
            return matches;
        }
        for (BakedQuad quad : model.getQuads(state, null, rand)) {
            if (quad.getDirection() == direction) {
                matches.add(quad);
            }
        }
        return matches;
    }

    /**
     * MINECRAFT-626 round 3 (John's selected face topology): the cap is no longer a single
     * 4-corner quad (2 triangles) -- it's an 8-triangle umbrella fan around a CENTER vertex at
     * this cell's own ORIGINAL, unadjusted flat surface height (never the mean of the four
     * resolved corners, and never one of the resolved corners itself -- {@code ownHeight} is the
     * same raw {@code LAYERS} value {@link CornerHeights#resolve} itself falls back to for an
     * unbridged corner, read straight off {@code state} here rather than threaded through {@link
     * ModelData}). The fan visits, in order, each of the four resolved OUTER corners and the four
     * EDGE MIDPOINTS between them -- a midpoint is simply the arithmetic mean of that edge's two
     * resolved corner endpoints (John: "a midpoint on the edge between the resolved corner
     * endpoints is a straightforward option"), which is automatically identical whichever of the
     * two edge-sharing cells computes it, since both already resolve those same two corners to
     * the same values (the existing corner-joining guarantee this topology builds on, not a new
     * one). Two triangles per quadrant (e.g. NW: center-Wmid-NW, then center-NW-Nmid) -- the
     * "umbrella" fan order below walks the eight perimeter points consecutively, so consecutive
     * pairs with the center are exactly those two triangles for every quadrant in turn.
     *
     * <p>Winding: {@link #fanPerimeter}'s floor order winds every one of its eight (center,
     * perimeter[i], perimeter[i+1]) triangles with a positive-Y (upward) geometric normal --
     * confirmed by hand-computing the cross product for the first triangle, the same way {@link
     * SlantedLayeredGeometry}'s own class doc confirms the old 2-triangle quad's winding. A
     * ceiling underside needs the OPPOSITE winding (see that same class doc for why remapping Y
     * alone can never flip a triangle's winding): {@link #fanPerimeter} returns the floor order
     * reversed for ceiling, the same "reverse the traversal order" fix already used for the old
     * quad and for the side walls.
     */
    private List<BakedQuad> capQuads(BlockState state, RandomSource rand, CornerHeights.ResolvedCorners corners,
            boolean ceiling, @Nullable RenderType renderType, @Nullable CapLighting light) {
        Direction capFace = ceiling ? Direction.DOWN : Direction.UP;
        List<BakedQuad> references = referenceQuads(state, rand, capFace);
        BakedQuad reference = references.isEmpty() ? null : references.get(0);
        TextureAtlasSprite sprite = reference != null ? reference.getSprite() : originalModel.getParticleIcon();
        int tintIndex = reference != null ? reference.getTintIndex() : -1;

        int ownHeight = state.getValue(LayeredBlock.LAYERS);
        float centerY = (float) ((ceiling ? (16 - ownHeight) : ownHeight) / 16.0);
        float[] center = {0.5f, centerY, 0.5f};
        float[][] perimeter = fanPerimeter(corners, ceiling);

        List<BakedQuad> quads = new ArrayList<>(perimeter.length);
        for (int i = 0; i < perimeter.length; i++) {
            float[] a = perimeter[i];
            float[] b = perimeter[(i + 1) % perimeter.length];
            QuadBakingVertexConsumer consumer = new QuadBakingVertexConsumer();
            consumer.setDirection(capFace);
            consumer.setSprite(sprite);
            consumer.setTintIndex(tintIndex);
            // Vanilla AO assigns the four rectangular face-corner light values to
            // vertex indices, not arbitrary triangle positions. The fan duplicates
            // a vertex and shares its center across 8 different bounds; that made
            // one physical point receive 8 different lighting values. Apply one
            // continuous per-vertex diffuse color instead, keeping the vanilla
            // lightmap, sky/torch illumination, biome tint and sprite unchanged.
            consumer.setShade(light == null);
            consumer.setHasAmbientOcclusion(false);
            CapLighting.Vertex fallback = new CapLighting.Vertex(new Normal(0f,ceiling ? -1f : 1f,0f),255);
            CapLighting.Vertex c = light == null ? fallback : light.center();
            CapLighting.Vertex va = light == null ? fallback : light.perimeter()[i];
            CapLighting.Vertex vb = light == null ? fallback : light.perimeter()[(i+1)%perimeter.length];
            float[][] positions = {center,a,b,b};
            CapLighting.Vertex[] lights = {c,va,vb,vb};
            for (int v = 0; v < 4; v++) {
                float[] point = positions[v];
                CapLighting.Vertex vertexLight = lights[v];
                Normal n = vertexLight.normal();
                int shade = vertexLight.shade();
                consumer.addVertex(point[0], point[1], point[2]).setColor(shade,shade,shade,255)
                        .setUv(sprite.getU(point[0]), sprite.getV(point[2]))
                        .setNormal(n.x(),n.y(),n.z());
            }
            quads.add(consumer.bakeQuad());
        }
        return quads;
    }

    /**
     * The eight {@code (x, y, z)} fan perimeter points, in winding order for {@code ceiling} --
     * see {@link #capQuads}'s doc. {@code y} for an outer corner is that corner's own resolved
     * height; {@code y} for a midpoint is the arithmetic mean of its two adjoining corners'
     * resolved heights (both already converted to this face's local {@code [0,1]} fraction, per
     * {@link #cornerY}).
     */
    private static float[][] fanPerimeter(CornerHeights.ResolvedCorners corners, boolean ceiling) {
        float nw = cornerY(Corner.NW, corners, ceiling);
        float ne = cornerY(Corner.NE, corners, ceiling);
        float se = cornerY(Corner.SE, corners, ceiling);
        float sw = cornerY(Corner.SW, corners, ceiling);
        float nMid = (nw + ne) / 2f;
        float eMid = (ne + se) / 2f;
        float sMid = (se + sw) / 2f;
        float wMid = (sw + nw) / 2f;
        // In (x, y, z) order, matching cornerX/cornerZ's NW=(0,0), NE=(1,0), SE=(1,1), SW=(0,1).
        float[][] floorOrder = {
            {0f, sw, 1f}, {0.5f, sMid, 1f}, {1f, se, 1f}, {1f, eMid, 0.5f},
            {1f, ne, 0f}, {0.5f, nMid, 0f}, {0f, nw, 0f}, {0f, wMid, 0.5f},
        };
        if (!ceiling) {
            return floorOrder;
        }
        float[][] reversed = new float[floorOrder.length][];
        for (int i = 0; i < floorOrder.length; i++) {
            reversed[i] = floorOrder[floorOrder.length - 1 - i];
        }
        return reversed;
    }

    /**
     * One planar quad per reference pass found for {@code direction}'s side face (see {@link
     * #referenceQuads}), running from the flat reference edge (floor y=0 for a floor-anchored
     * cell, ceiling y=1 for a ceiling-anchored one) to the two shared corner heights at that edge
     * -- always planar since one edge is a fixed constant and the other is a straight line
     * between two points, mirroring {@code SlantedLayeredBlockEntityRenderer#renderSideFace} from
     * the MINECRAFT-621 prototype. Most layered materials have exactly one reference pass (their
     * one side texture); layered grass has two -- its base side texture AND its separately tinted
     * overlay (see {@code layered_grass_floor_N.json}) -- and MINECRAFT-626 requires preserving
     * both passes (and their own tint/alpha) at the new ramp geometry, the same way the stock
     * model stacks them at the flat one. When no reference is found at all, generate the single
     * particle-icon fallback the pre-existing code used, rather than silently generating nothing.
     */
    private List<BakedQuad> sideQuads(BlockState state, RandomSource rand, CornerHeights.ResolvedCorners corners,
            boolean ceiling, Direction direction, @Nullable RenderType renderType) {
        Corner leftTop;
        Corner rightTop;
        switch (direction) {
            case NORTH -> { leftTop = Corner.NE; rightTop = Corner.NW; }
            case SOUTH -> { leftTop = Corner.SW; rightTop = Corner.SE; }
            case WEST -> { leftTop = Corner.NW; rightTop = Corner.SW; }
            case EAST -> { leftTop = Corner.SE; rightTop = Corner.NE; }
            default -> throw new IllegalArgumentException("not a horizontal side: " + direction);
        }
        float leftX = cornerX(leftTop);
        float leftZ = cornerZ(leftTop);
        float rightX = cornerX(rightTop);
        float rightZ = cornerZ(rightTop);
        float leftY = cornerY(leftTop, corners, ceiling);
        float rightY = cornerY(rightTop, corners, ceiling);
        float flatY = ceiling ? 1f : 0f;

        float nx = direction.getStepX();
        float nz = direction.getStepZ();

        List<BakedQuad> references = referenceQuads(state, rand, direction);
        if (references.isEmpty()) {
            return List.of(sideQuad(originalModel.getParticleIcon(), SideTexture.BLOCK, -1, direction, nx, nz,
                    leftX, leftZ, leftY, rightX, rightZ, rightY, flatY, ceiling));
        }
        List<BakedQuad> textured = nearlyFull == null ? references : referenceQuads(nearlyFull,
                state.setValue(LayeredBlock.LAYERS, LayerMath.MAX_LAYERS - 1), rand, direction);
        if (textured.size() != references.size()) {
            textured = references;
        }
        List<BakedQuad> quads = new ArrayList<>(references.size());
        for (int i = 0; i < references.size(); i++) {
            BakedQuad reference = references.get(i);
            quads.add(sideQuad(reference.getSprite(), sideTexture(textured.get(i), ceiling),
                    reference.getTintIndex(), direction, nx, nz,
                    leftX, leftZ, leftY, rightX, rightZ, rightY, flatY, ceiling));
        }
        return quads;
    }

    /**
     * MINECRAFT-626: {@code ceiling} reverses the emitted vertex order, exactly like {@link
     * #capQuads}'s {@code clockwiseVertexOrder(corners, ceiling)} already does for the cap face,
     * and for the same underlying reason (see {@link SlantedLayeredGeometry}'s class doc: a
     * triangle's geometric-normal Y-component depends only on X/Z, never Y, so remapping {@code
     * flatY}/{@code leftY}/{@code rightY} alone for the ceiling case can NOT flip which way this
     * quad's WINDING faces -- confirmed by hand-computing the cross product for both anchors: the
     * floor vertex order's two triangles correctly cross-product to this face's own outward
     * normal, but the identical order with ceiling's Y values flips that cross product to the
     * OPPOSITE sign, even though {@link #vertex}'s explicit per-vertex normal (used only for
     * shading, never for winding/back-face culling) stays the same regardless of anchor). Without
     * this, a ceiling cell's side walls wind backwards: back-face culled from the correct viewing
     * angle and visible (or see-through, depending on the GL state in play) from the wrong one --
     * the MINECRAFT-626 "see-through polygons" finding on the ceiling preview. Reversing the full
     * 4-vertex sequence (not just swapping two of them) flips the sign of BOTH triangles this
     * quad's buffer triangulates into ({0,1,2} and {0,2,3}), the same reversal trick
     * {@code clockwiseVertexOrder} already relies on.
     *
     * <p>Texture positions come from {@link SideTexture}, never from which corner of the quad this is:
     * always giving the flat edge the bottom row and the sloped edge the top row put ceiling sides upside
     * down, squeezed the whole texture into a low side, and skewed a triangular side on one hand only.
     */
    private static BakedQuad sideQuad(TextureAtlasSprite sprite, SideTexture texture, int tintIndex, Direction direction, float nx, float nz,
            float leftX, float leftZ, float leftY, float rightX, float rightZ, float rightY, float flatY, boolean ceiling) {
        QuadBakingVertexConsumer consumer = new QuadBakingVertexConsumer();
        consumer.setDirection(direction);
        consumer.setSprite(sprite);
        consumer.setTintIndex(tintIndex);
        consumer.setShade(true);
        consumer.setHasAmbientOcclusion(false);
        float[][] vertices = {
            {leftX, flatY, leftZ, 0f, texture.v(flatY, leftY)},
            {rightX, flatY, rightZ, 1f, texture.v(flatY, rightY)},
            {rightX, rightY, rightZ, 1f, texture.v(rightY, rightY)},
            {leftX, leftY, leftZ, 0f, texture.v(leftY, leftY)},
        };
        for (int i = 0; i < vertices.length; i++) {
            float[] v = vertices[ceiling ? vertices.length - 1 - i : i];
            vertex(consumer, sprite, v[0], v[1], v[2], v[3], v[4], nx, 0f, nz);
        }
        return consumer.bakeQuad();
    }

    /** How a flat model's side quad holds its texture, from the texture positions at its two ends. */
    private static SideTexture sideTexture(BakedQuad flat, boolean ceiling) {
        int[] vertices = flat.getVertices();
        float lowY = Float.POSITIVE_INFINITY;
        float highY = Float.NEGATIVE_INFINITY;
        float lowV = 1f;
        float highV = 0f;
        for (int offset = 0; offset < 4 * IQuadTransformer.STRIDE; offset += IQuadTransformer.STRIDE) {
            float y = Float.intBitsToFloat(vertices[offset + IQuadTransformer.POSITION + 1]);
            float v = Float.intBitsToFloat(vertices[offset + IQuadTransformer.UV0 + 1]);
            if (y < lowY) {
                lowY = y;
                lowV = v;
            }
            if (y > highY) {
                highY = y;
                highV = v;
            }
        }
        TextureAtlasSprite sprite = flat.getSprite();
        float span = sprite.getV1() - sprite.getV0();
        float low = (lowV - sprite.getV0()) / span;
        float high = (highV - sprite.getV0()) / span;
        return ceiling ? SideTexture.of(high, low, true) : SideTexture.of(low, high, false);
    }

    private static void vertex(QuadBakingVertexConsumer consumer, TextureAtlasSprite sprite,
            float x, float y, float z, float u, float v, float nx, float ny, float nz) {
        consumer.addVertex(x, y, z)
                .setColor(255, 255, 255, 255)
                .setUv(sprite.getU(u), sprite.getV(v))
                .setNormal(nx, ny, nz);
    }

}
