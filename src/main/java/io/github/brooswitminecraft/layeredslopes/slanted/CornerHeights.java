package io.github.brooswitminecraft.layeredslopes.slanted;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

import io.github.brooswitminecraft.layeredslopes.Anchor;
import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSnowBlock;

/**
 * Samples the four shared corner heights of a {@link LayeredBlock} cell from whatever neighbor
 * state is already resident in memory.
 *
 * <p>Moved into the root {@code layeredslopes} module for MINECRAFT-625 (reshaping the EXISTING
 * registered layered blocks in place) from its MINECRAFT-621 origin in the now-separate
 * {@code slanted-layered-slopes-prototype} companion subproject, which depends on this copy
 * rather than keeping its own. Generalized from that prototype's floor-anchored-only
 * {@code SlantedLayeredBlock} case to work for EITHER anchor: callers pass the {@link Anchor} a
 * neighbor must share with the center cell to bridge at all (see MINECRAFT-625's "neighboring
 * eligible ceiling layers must share slanted underside corners" requirement) -- a floor cell only
 * ever bridges with floor neighbors, a ceiling cell only ever bridges with ceiling neighbors,
 * never mixed, since the two anchors measure height from opposite references.
 *
 * <p>Every one of the eight neighbor lookups here (all four edge neighbors AND all four
 * diagonal ones) reads the neighbor's state through {@link #resolveLoadedState}, never a bare
 * {@link BlockGetter#getBlockState} alone. On a real {@link Level} this reads the already-cached
 * {@link LevelChunk} via {@link net.minecraft.world.level.chunk.ChunkSource#getChunkNow} and
 * reads its in-memory state directly, rather than going through {@code Level#getBlockState}'s own
 * {@code ChunkSource#getChunk} path -- a real, confirmed difference, not a style choice
 * (MINECRAFT-626 investigation of NeoForge 21.1.265's decompiled {@code ServerChunkCache}):
 * {@code ServerChunkCache#getChunk(x, z, status, requireChunk)} checks {@code
 * Thread.currentThread() != this.mainThread} BEFORE even consulting its own small chunk cache, and
 * when true (i.e. called from any thread other than the level's own, such as the async lighting
 * worker) unconditionally reschedules the real chunk fetch onto the main thread and {@code
 * CompletableFuture.join()}s on it -- regardless of whether that chunk is already fully resident.
 * That cross-thread join is exactly what deadlocked Save and Quit (MINECRAFT-626): the lighting
 * worker's shape query joined on a main-thread task that the main thread -- itself blocked
 * elsewhere during shutdown -- never got around to running. {@code ServerChunkCache#getChunkNow},
 * by contrast, is overridden specifically to return {@code null} immediately when called off the
 * main thread, never dispatching or blocking; this class relies on exactly that property, not on
 * {@link LevelReader#hasChunkAt}, which only proves the chunk is resident right now and says
 * nothing about whether the very next {@code getBlockState} call on it would take the
 * cross-thread path. {@code level} is typed as the more general {@link BlockGetter} (matching
 * {@code Block#getShape}/{@code getCollisionShape}'s own parameter type); the {@link LevelReader}
 * fallback below covers any caller that hands in some other non-{@link Level} {@link BlockGetter}
 * (e.g. a unit-test fake, or the client's render-time {@code RenderChunkRegion}, which is never
 * allowed to touch an unloaded chunk in the first place).
 *
 * <p>Corner naming follows compass points looking down at the cell from
 * above: NW/NE/SW/SE, where north is -Z and west is -X, matching
 * {@code Direction.NORTH}/{@code Direction.WEST}. Each corner is a 4-way
 * junction shared with the two edge-adjacent neighbors and the one
 * diagonal neighbor on that side.
 */
public final class CornerHeights {
    private CornerHeights() {}

    /** The four shared corner heights (sixteenths, possibly fractional), or empty where that corner doesn't bridge. */
    public record Corners(java.util.OptionalDouble nw, java.util.OptionalDouble ne,
            java.util.OptionalDouble sw, java.util.OptionalDouble se) {
    }

    /**
     * {@link Corners} with every empty (non-bridging) corner filled in with this cell's own flat
     * height -- the single source of truth both the shape override and the client render model
     * read from, so the two paths can never disagree about what height a given corner actually
     * has (see MINECRAFT-621 review finding on PR #5: render and collision must share the exact
     * same corner profile). {@code double}, not {@code int}: MINECRAFT-626 round 3 (John) requires
     * the exact equal-weight mean of an all-LAYERED junction, which is not always an integral
     * sixteenth (four participants at 4, 8, 11, 14 must resolve to exactly 9.25, not 9).
     */
    public record ResolvedCorners(double nw, double ne, double sw, double se) {
    }

    /**
     * Resolves {@code corners} against {@code ownHeight}, the cell's own flat (non-bridged)
     * height. No clamping needed: {@link SharedCornerMath#junctionHeight} only ever returns a
     * value that's already representable by every LAYERED participant it bridged (or the fixed
     * full/empty override value, always representable) -- this cell included -- so any present
     * value here is already within this cell's own {@code [0,16]} range.
     */
    public static ResolvedCorners resolve(Corners corners, int ownHeight) {
        return new ResolvedCorners(
                corners.nw().orElse(ownHeight),
                corners.ne().orElse(ownHeight),
                corners.sw().orElse(ownHeight),
                corners.se().orElse(ownHeight));
    }

    /**
     * Resolves a neighbor cell's classification for a corner touching {@code anchor}'s side:
     * {@code Kind.LAYERED} with a known height for ANY {@link LayeredBlock} instance anchored the
     * same way as the center cell -- MINECRAFT-626 round 3 (John): material identity is no longer
     * a reason to exclude a participant ("exclude a layer just because of material" is explicitly
     * disallowed); only the anchor must match, since a floor cell and a ceiling cell measure
     * height from opposite references and can never share one corner. A {@link LayeredBlock} with
     * the WRONG anchor classifies as {@code Kind.NEUTRAL} (contributes to neither the full/empty
     * override nor the mean -- this specific cross-anchor-adjacency case isn't addressed by
     * John's three-tier rule, and NEUTRAL preserves this suite's pre-round-3 "don't invent
     * anything, fall back to flat" behavior for it). {@code Kind.EMPTY} for air, else {@code
     * Kind.FULL} for a SOLID, FULL-CUBE, non-layered block (including visible full-cube soul sand) -- see {@link SharedCornerMath}'s
     * own class doc for the full three-tier precedence rule this feeds, and {@link
     * #resolve(BlockState, Anchor, BlockGetter, BlockPos, int)}'s own doc for the round-9
     * correction to what counts as FULL versus EMPTY.
     *
     * <p>MINECRAFT-626 round 10 (no-boot test coverage for the round-9 fix): no parameter here
     * ever actually carries the CENTER cell's own block identity into this decision -- round 3
     * already settled that a neighbor's specific registered material never matters, only whether
     * it is AN eligible {@link LayeredBlock} at all (checked via {@code neighbor.getBlock()
     * instanceof LayeredBlock} alone) -- so a leftover {@code LayeredBlock} parameter here was
     * always dead weight, not a real dependency. Removing it means this whole classification can
     * be exercised against real vanilla {@code BlockState}s (stone, bamboo, a slab, air) with no
     * mod {@code Block} instance needed at all, which is exactly the no-boot seam {@code
     * CornerHeightsSolidityTest} uses -- constructing a real registered mod {@code Block} itself
     * turns out to be impossible after ANY vanilla bootstrap, modded or not: {@code Block}'s own
     * constructor reserves an "intrusive holder" in the live block registry, which vanilla's own
     * bootstrap freezes once it finishes -- confirmed empirically, not assumed, by actually
     * constructing one afterward and reading the real {@code IllegalStateException: Registry is
     * already frozen} it throws from {@code MappedRegistry#createIntrusiveHolder}.
     */
    static SharedCornerMath.Cell resolve(BlockState neighbor, Anchor anchor, BlockGetter level, BlockPos pos) {
        return resolve(neighbor, anchor, level, pos, 0);
    }

    /**
     * {@code dy} re-expresses a neighbor found {@code dy} blocks above/below the center cell's own
     * Y into the center's frame (MINECRAFT-626: see {@link #resolveNeighbor}), so two eligible
     * cells at different world Y but the same effective world-space reference surface still
     * compare equal -- in BOTH {@link SharedCornerMath.Cell}'s {@code height} and {@code
     * windowLow}, with the SAME sign, because they are the same {@code s*height} transform
     * applied to two different base quantities (the raw height, and the cell's own {@code [0,16]}
     * span) and so must move together, not independently:
     *
     * <p>A FLOOR cell's reference surface (its top) is {@code Y*16 + height} -- i.e. {@code
     * s = +1} -- so a neighbor's height, AND its own {@code [0,16]} window, both shift by {@code
     * +dy*16} to land in the center's frame: {@code height' = height + dy*16}, {@code windowLow =
     * dy*16}.
     *
     * <p>A CEILING cell's reference surface (its underside) is {@code Y*16 + (16 - height)} --
     * i.e. {@code s = -1} -- so solving {@code centerY*16 + (16-centerHeight) = (centerY+dy)*16 +
     * (16-neighborHeight)} for what height the center frame would need gives {@code neighborHeight
     * - dy*16}, and -- confirmed by directly deriving what RANGE that shifted value can actually
     * take as {@code neighborHeight} ranges over its own real {@code [0,16]}: {@code [-dy*16,
     * -dy*16+16]}, NOT {@code [dy*16, dy*16+16]} -- the window must shift by that SAME {@code -1}
     * factor too: {@code windowLow = -dy*16}. Giving {@code height} the ceiling sign while leaving
     * {@code windowLow} unsigned (an earlier draft of this fix did exactly that) checks the
     * correctly-shifted height against the WRONG window, which can silently make every real
     * ceiling cross-Y bridge fail (or spuriously pass) depending on the specific heights involved
     * -- caught only by actually deriving and world-verifying a concrete ceiling example end to
     * end, not by pattern-matching the floor case.
     *
     * <p>MINECRAFT-626 round 9 (John, post-v0.5.5 Zippy preview correctness pass): the previous
     * "air is EMPTY, anything else non-layered is FULL" check wrongly classified every non-solid,
     * non-full-cube neighbor -- bamboo, flowers, tall grass, torches, and anything else that is
     * not a normal solid cube, John's examples, not an allowlist -- as a FULL-height override.
     * Only a SOLID, FULL-CUBE neighbor may force the full-height override (with the intrinsic
     * recessed-collision exception for vanilla soul sand); everything else that
     * isn't an eligible {@link LayeredBlock} (air included) is EMPTY, same tier. {@link
     * BlockState#isCollisionShapeFullBlock(BlockGetter, BlockPos)} is the idiomatic vanilla check
     * for exactly this -- it's how vanilla itself distinguishes a normal solid block from anything
     * with a partial/non-full collision shape (see e.g. {@code BlockBehaviour}'s own
     * {@code isRedstoneConductor}/{@code isSuffocating} predicates, both built on the same check):
     * {@code Block.isShapeFullBlock(state.getCollisionShape(...))} under the hood, i.e. "is this
     * state's own collision shape exactly the full {@code [0,16]} cube" -- true for stone, dirt,
     * ordinary full grass; false for air, bamboo, flowers, tall grass, torches, slabs, stairs,
     * fences, and every other non-full shape. {@code level}/{@code pos} are the neighbor's OWN
     * real position (not the center cell's), matching how a few vanilla full-cube checks (walls,
     * fences) actually vary by what's touching THEM -- reading the wrong position could silently
     * misclassify those.
     */
    private static SharedCornerMath.Cell resolve(BlockState neighbor, Anchor anchor, BlockGetter level, BlockPos pos, int dy) {
        if (neighbor.getBlock() instanceof LayeredBlock && neighbor.getValue(LayeredBlock.ANCHOR) == anchor) {
            int s = anchor.isCeiling() ? -1 : 1;
            return SharedCornerMath.Cell.of(neighbor.getValue(LayeredBlock.LAYERS) + s * dy * 16, s * dy * 16);
        }
        if (neighbor.getBlock() instanceof LayeredBlock) {
            return SharedCornerMath.Cell.NEUTRAL;
        }
        // Soul sand is a full visible terrain cube with a deliberately recessed (14/16)
        // vanilla collision surface. Treat its visible boundary like an ordinary solid
        // terrain block, not like air; otherwise both adjacent shared corners fall to 0.
        // Keep this narrow: slabs, stairs, flowers and other partial blocks remain EMPTY.
        return neighbor.is(Blocks.SOUL_SAND) || neighbor.isCollisionShapeFullBlock(level, pos)
                ? SharedCornerMath.Cell.FULL_BLOCK : SharedCornerMath.Cell.EMPTY_SPACE;
    }

    /**
     * The state at {@code pos} if it can be read without any risk of a cross-thread chunk-load
     * dispatch/join, else {@code null}. See the class doc for why a bare {@code
     * LevelReader#hasChunkAt} check is not sufficient on its own.
     */
    @Nullable
    static BlockState resolveLoadedState(BlockGetter level, BlockPos pos) {
        if (level instanceof Level realLevel) {
            LevelChunk chunk = realLevel.getChunkSource().getChunkNow(
                    SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
            return chunk != null ? chunk.getBlockState(pos) : null;
        }
        if (level instanceof LevelReader reader && !reader.hasChunkAt(pos)) {
            return null;
        }
        return level.getBlockState(pos);
    }

    /** Y offsets (in blocks, relative to the center cell) tried for a cross-Y bridging LAYERED partner, in priority order. */
    private static final int[] CROSS_Y_DY = {1, -1};

    /**
     * Resolves the neighbor column at {@code pos}'s XZ. The cell actually, physically adjacent to
     * the center (at the center's own Y) decides a FULL or EMPTY classification outright -- that's
     * a statement about what's really touching the center at this position, never searched past.
     * Only when the same-Y cell is {@code Kind.NEUTRAL} (most commonly: not a {@link LayeredBlock}
     * at all is impossible here since that's FULL/EMPTY already, so in practice a wrong-anchor
     * {@link LayeredBlock}) does this also try one block above/below (see {@link #CROSS_Y_DY}) for
     * an eligible LAYERED partner -- a natural terrain step routinely puts the actual touching
     * eligible layered column at an adjacent Y, never the center's own (MINECRAFT-626: a natural
     * four-column corner where two columns meet only because one sits a block higher/lower than
     * the other). {@link #resolve(BlockState, Anchor, BlockGetter, BlockPos, int)} re-expresses a
     * cross-Y find's height in the center's own Y frame so it stays directly comparable
     * regardless of which Y it was actually found at. Every candidate position goes through
     * {@link #resolveLoadedState} first, so an unloaded (or unsafe-to-synchronously-read) chunk
     * -- edge, diagonal, or a different Y in the same already-loaded column alike -- is always
     * treated as neutral rather than read.
     */
    /** Preserve the original classification; snow/powder metadata is used only per shared junction. */
    private record Contact(SharedCornerMath.Cell cell, boolean snowLayer, boolean powder) {
        private static final Contact NEUTRAL = new Contact(SharedCornerMath.Cell.NEUTRAL, false, false);

        static Contact of(BlockState state, Anchor anchor, SharedCornerMath.Cell cell, int dy) {
            return new Contact(cell, cell.eligible() && state.getBlock() instanceof LayeredSnowBlock,
                    dy == 0 && anchor == Anchor.FLOOR && state.is(Blocks.POWDER_SNOW));
        }

        boolean otherLayer() { return cell.eligible() && !snowLayer; }
        SharedCornerMath.Cell forJunction(boolean snowy) {
            return snowy && powder ? SharedCornerMath.Cell.FULL_BLOCK : cell;
        }
    }

    /**
     * Powder snow occupies a full visible volume despite having no ordinary collision. Join
     * it to floor snow layers only at all-snow junctions, using the same profile for mesh
     * and collision. A mixed-material corner retains the original empty classification so
     * adjacent non-snow layered blocks still share exactly the same corner with snow.
     * Powder snow itself remains the unmodified vanilla block.
     */
    private static java.util.OptionalDouble snowJunction(Contact a, Contact b, Contact c, Contact d) {
        boolean snowy = (a.snowLayer || b.snowLayer || c.snowLayer || d.snowLayer)
                && !(a.otherLayer() || b.otherLayer() || c.otherLayer() || d.otherLayer());
        return SharedCornerMath.junctionHeight(a.forJunction(snowy), b.forJunction(snowy),
                c.forJunction(snowy), d.forJunction(snowy));
    }

    private static SharedCornerMath.Cell resolveNeighbor(BlockGetter level, BlockPos pos, Anchor anchor) {
        BlockState sameY = resolveLoadedState(level, pos);
        if (sameY == null) {
            return SharedCornerMath.Cell.NEUTRAL;
        }
        SharedCornerMath.Cell classified = resolve(sameY, anchor, level, pos, 0);
        if (classified.kind() != SharedCornerMath.Kind.NEUTRAL) {
            return classified;
        }
        for (int dy : CROSS_Y_DY) {
            BlockPos abovePos = pos.above(dy);
            BlockState neighbor = resolveLoadedState(level, abovePos);
            if (neighbor == null) {
                continue;
            }
            SharedCornerMath.Cell resolved = resolve(neighbor, anchor, level, abovePos, dy);
            if (resolved.eligible()) {
                return resolved;
            }
        }
        return SharedCornerMath.Cell.NEUTRAL;
    }

    private static Contact resolveSnowNeighbor(BlockGetter level, BlockPos pos, Anchor anchor) {
        BlockState sameY = resolveLoadedState(level, pos);
        if (sameY == null) {
            return Contact.NEUTRAL;
        }
        SharedCornerMath.Cell classified = resolve(sameY, anchor, level, pos, 0);
        if (classified.kind() != SharedCornerMath.Kind.NEUTRAL) {
            return Contact.of(sameY, anchor, classified, 0);
        }
        for (int dy : CROSS_Y_DY) {
            BlockPos abovePos = pos.above(dy);
            BlockState neighbor = resolveLoadedState(level, abovePos);
            if (neighbor == null) continue;
            SharedCornerMath.Cell resolved = resolve(neighbor, anchor, level, abovePos, dy);
            if (resolved.eligible()) return Contact.of(neighbor, anchor, resolved, dy);
        }
        return Contact.NEUTRAL;
    }

    /**
     * Computes all four shared corner heights for the cell at {@code pos}, bridging only with
     * neighbors anchored the same way as {@code self} (see class doc).
     */
    public static Corners sample(BlockGetter level, BlockPos pos, BlockState self) {
        var metrics = LayeredShapeMetrics.instance();
        var measurement = metrics.beginCorner();
        Corners corners = sampleUnmeasured(level,pos,self);
        metrics.finishCorner(measurement);
        return corners;
    }

    private static Corners sampleUnmeasured(BlockGetter level, BlockPos pos, BlockState self) {
        Anchor anchor = self.getValue(LayeredBlock.ANCHOR);
        if (anchor == Anchor.FLOOR && self.getBlock() instanceof LayeredSnowBlock)
            return sampleSnowFloor(level, pos, self);
        SharedCornerMath.Cell center = resolve(self, anchor, level, pos);

        SharedCornerMath.Cell north = resolveNeighbor(level, pos.north(), anchor);
        SharedCornerMath.Cell south = resolveNeighbor(level, pos.south(), anchor);
        SharedCornerMath.Cell west = resolveNeighbor(level, pos.west(), anchor);
        SharedCornerMath.Cell east = resolveNeighbor(level, pos.east(), anchor);
        SharedCornerMath.Cell northWest = resolveNeighbor(level, pos.north().west(), anchor);
        SharedCornerMath.Cell northEast = resolveNeighbor(level, pos.north().east(), anchor);
        SharedCornerMath.Cell southWest = resolveNeighbor(level, pos.south().west(), anchor);
        SharedCornerMath.Cell southEast = resolveNeighbor(level, pos.south().east(), anchor);

        return new Corners(
                SharedCornerMath.junctionHeight(northWest, north, west, center),
                SharedCornerMath.junctionHeight(north, northEast, center, east),
                SharedCornerMath.junctionHeight(west, center, southWest, south),
                SharedCornerMath.junctionHeight(center, east, south, southEast));
    }

    private static Corners sampleSnowFloor(BlockGetter level, BlockPos pos, BlockState self) {
        Anchor anchor = self.getValue(LayeredBlock.ANCHOR);
        Contact center = Contact.of(self, anchor, resolve(self, anchor, level, pos), 0);

        Contact north = resolveSnowNeighbor(level, pos.north(), anchor);
        Contact south = resolveSnowNeighbor(level, pos.south(), anchor);
        Contact west = resolveSnowNeighbor(level, pos.west(), anchor);
        Contact east = resolveSnowNeighbor(level, pos.east(), anchor);
        Contact northWest = resolveSnowNeighbor(level, pos.north().west(), anchor);
        Contact northEast = resolveSnowNeighbor(level, pos.north().east(), anchor);
        Contact southWest = resolveSnowNeighbor(level, pos.south().west(), anchor);
        Contact southEast = resolveSnowNeighbor(level, pos.south().east(), anchor);

        return new Corners(
                snowJunction(northWest, north, west, center),
                snowJunction(north, northEast, center, east),
                snowJunction(west, center, southWest, south),
                snowJunction(center, east, south, southEast));
    }
}
