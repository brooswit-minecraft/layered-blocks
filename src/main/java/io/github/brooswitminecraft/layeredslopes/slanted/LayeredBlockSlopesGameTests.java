package io.github.brooswitminecraft.layeredslopes.slanted;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;

/**
 * Real-server evidence for the Layered Block Slopes hook: the effective state the server reports
 * matches the truth table ({@code legacy enableSlantedSlopes OR activation registered}), and a
 * real layered block's collision shape follows it -- flat when off, slanted when on.
 *
 * <p>In this repo's own {@code runGameTestServer} (no add-on installed, fresh default config) this
 * proves that Layered Blocks alone stays flat. The Layered Block Slopes add-on's CI runs the
 * opposite case. Set the environment variable {@value #EXPECT_ENV} to {@code true} or {@code false}
 * to additionally pin the expected outcome (a fresh GameTest world is not otherwise asserted to
 * have the legacy key at its default).
 */
@GameTestHolder(LayeredSlopesMod.MODID)
@PrefixGameTestTemplate(false)
public final class LayeredBlockSlopesGameTests {
    static final String EXPECT_ENV = "LAYEREDSLOPES_GAMETEST_EXPECT_SLOPES";

    private LayeredBlockSlopesGameTests() {}

    @GameTest(template = "flat_platform")
    public static void slopeCollisionFollowsLegacyKeyAndActivation(GameTestHelper helper) {
        boolean legacy = SlantedSlopesConfig.legacyEnabled();
        boolean activated = LayeredBlockSlopes.isActive();
        boolean enabled = SlantedSlopesConfig.isEnabled();
        String state = "legacy enableSlantedSlopes=" + legacy + ", activations=" + LayeredBlockSlopes.activations()
                + ", effective=" + enabled;

        helper.assertTrue(SlopesActivationState.INSTANCE.attachedServerActivated() == activated,
                "the logical server must capture this game's activations at start: " + state);
        helper.assertTrue(enabled == SlopesActivationState.effective(legacy, activated),
                "effective state must be legacy OR activation: " + state);
        String expected = System.getenv(EXPECT_ENV);
        if (expected != null && !expected.isBlank()) {
            helper.assertTrue(enabled == Boolean.parseBoolean(expected.trim()),
                    EXPECT_ENV + "=" + expected + " but " + state);
        }

        // A 4-layer floor cell with a full stone block to its east: the shared east corners touch
        // a FULL cell, so with slopes on they resolve to full height (SharedCornerMath's FULL tier)
        // and the cell's collision rises above its flat 4/16 top; with slopes off it stays the
        // stock flat box.
        LayeredBlock block = LayeredSlopesMod.LAYERED_DIRT.get();
        BlockPos pos = new BlockPos(1, 1, 1);
        helper.setBlock(pos, block.defaultBlockState().setValue(LayeredBlock.LAYERS, 4));
        helper.setBlock(pos.east(), Blocks.STONE.defaultBlockState());
        helper.setBlock(pos.west(), Blocks.AIR.defaultBlockState());
        helper.setBlock(pos.north(), Blocks.AIR.defaultBlockState());
        helper.setBlock(pos.south(), Blocks.AIR.defaultBlockState());

        BlockPos absolute = helper.absolutePos(pos);
        BlockState placed = helper.getLevel().getBlockState(absolute);
        VoxelShape collision = placed.getCollisionShape(helper.getLevel(), absolute);
        double top = collision.max(Direction.Axis.Y);
        double flatTop = 4 / 16.0;
        if (enabled) {
            helper.assertTrue(top > flatTop + 1.0e-6,
                    "slopes on: collision should rise toward the full neighbor above the flat 4/16 top, got " + top
                            + " (" + state + ")");
        } else {
            helper.assertTrue(Math.abs(top - flatTop) < 1.0e-6 && Math.abs(collision.min(Direction.Axis.Y)) < 1.0e-6,
                    "slopes off: collision must be the flat 4/16 box, got top " + top + " (" + state + ")");
        }
        helper.succeed();
    }
}
