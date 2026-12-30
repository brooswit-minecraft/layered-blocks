package io.github.brooswitminecraft.layeredslopes.slanted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import io.github.brooswitminecraft.layeredslopes.Anchor;

/**
 * MINECRAFT-626 round 10 (Wroosbit review on PR #13: "keep five existing boot gates", find a
 * no-boot path for the round-9 material-classification coverage instead of bumping the gate):
 * calls the REAL, package-private {@link CornerHeights#resolve(BlockState, Anchor, net.minecraft.world.level.BlockGetter, BlockPos)}
 * -- the exact method {@link io.github.brooswitminecraft.layeredslopes.LayeredBlock#resolvedCorners}
 * reaches through {@link CornerHeights#sample} -- against real vanilla {@code BlockState}s, with
 * no mod {@code Block} construction and no game boot at all. See {@link VanillaRegistryBootstrap}
 * for exactly how real vanilla block data becomes usable here without one.
 *
 * <p>{@code anchor} only matters inside {@code resolve}'s LAYERED branch (a {@link
 * io.github.brooswitminecraft.layeredslopes.LayeredBlock} neighbor's anchor must match) -- every
 * case below is a non-{@code LayeredBlock} vanilla neighbor, so the result is anchor-independent
 * by construction; {@code Anchor.FLOOR} is used throughout rather than looping both for no reason.
 */
class CornerHeightsSolidityTest {

    @BeforeAll
    static void bootstrapVanillaRegistries() {
        VanillaRegistryBootstrap.ensure();
    }

    private static SharedCornerMath.Cell resolve(BlockState neighbor) {
        return CornerHeights.resolve(neighbor, Anchor.FLOOR, EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    @Test
    void solidFullCubeResolvesFull() {
        assertEquals(SharedCornerMath.Kind.FULL, resolve(Blocks.STONE.defaultBlockState()).kind(),
                "a solid full cube (stone) must classify as FULL");
    }

    @Test
    void soulSandUsesVisibleFullCubeBoundaryWithoutChangingVanillaCollision() {
        BlockState soulSand = Blocks.SOUL_SAND.defaultBlockState();
        var level = EmptyBlockGetter.INSTANCE;
        assertEquals(14.0 / 16.0, soulSand.getCollisionShape(level, BlockPos.ZERO)
                .max(net.minecraft.core.Direction.Axis.Y), 1e-9);
        assertEquals(SharedCornerMath.Kind.FULL, resolve(soulSand).kind());
        assertEquals(SharedCornerMath.Kind.FULL,
                CornerHeights.resolve(soulSand, Anchor.CEILING, level, BlockPos.ZERO).kind());
        assertEquals(SharedCornerMath.Kind.FULL, resolve(Blocks.SOUL_SOIL.defaultBlockState()).kind());
        var layer = SharedCornerMath.Cell.of(8);
        var full = resolve(soulSand);
        assertEquals(16.0, SharedCornerMath.junctionHeight(layer, layer, full,
                SharedCornerMath.Cell.EMPTY_SPACE).orElseThrow());
        assertEquals(16.0, SharedCornerMath.edgeMidpoint(layer, full).orElseThrow());
    }

    @Test
    void airResolvesEmpty() {
        assertEquals(SharedCornerMath.Kind.EMPTY, resolve(Blocks.AIR.defaultBlockState()).kind(),
                "air must classify as EMPTY");
    }

    @Test
    void bambooResolvesEmptyNotFull() {
        assertEquals(SharedCornerMath.Kind.EMPTY, resolve(Blocks.BAMBOO.defaultBlockState()).kind(),
                "bamboo (non-solid, non-full-cube) must classify as EMPTY, not FULL -- John's named example");
    }

    @Test
    void flowerResolvesEmptyNotFull() {
        assertEquals(SharedCornerMath.Kind.EMPTY, resolve(Blocks.DANDELION.defaultBlockState()).kind(),
                "a flower (non-solid, non-full-cube) must classify as EMPTY, not FULL -- John's other named example");
    }

    /**
     * The case added on top of John's original ask: a block that is NEITHER fully air NOR a full
     * cube, but does have SOME real (non-empty) collision shape -- a bottom slab occupies the
     * lower half of its cell, clearly "solid-ish" to a casual read, but {@code
     * isCollisionShapeFullBlock} is specifically about the FULL cube, not "has any collision at
     * all", so this must land in the same EMPTY tier as air/bamboo/flowers, not get a free pass
     * into FULL just for being partially solid.
     */
    @Test
    void collidingPartialBlockResolvesEmptyNotFull() {
        BlockState bottomSlab = Blocks.OAK_SLAB.defaultBlockState();
        assertNotEquals(net.minecraft.world.phys.shapes.Shapes.empty(),
                bottomSlab.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO),
                "sanity check: a bottom slab must actually have a non-empty collision shape, or this"
                        + " test isn't exercising the 'partial but not empty' case it claims to");
        assertEquals(SharedCornerMath.Kind.EMPTY, resolve(bottomSlab).kind(),
                "a colliding but non-full-cube block (a bottom slab) must classify as EMPTY, not FULL");
    }

    /**
     * The existing full-beats-empty junction precedence ({@link SharedCornerMath}'s own tests
     * already cover this in the abstract with plain {@code Cell} constants), exercised here with
     * the REAL classifications this round fixed: a solid neighbor and a non-solid neighbor at the
     * SAME junction, solid wins.
     */
    @Test
    void mixedSolidAndNonSolidJunctionPrefersFull() {
        SharedCornerMath.Cell solid = resolve(Blocks.STONE.defaultBlockState());
        SharedCornerMath.Cell nonSolid = resolve(Blocks.DANDELION.defaultBlockState());
        java.util.OptionalDouble result = SharedCornerMath.junctionHeight(solid, nonSolid, solid, nonSolid);
        assertEquals(16.0, result.orElseThrow(),
                "a junction touching both a solid full cube and a non-solid block must resolve full (solid wins)");
    }
}
