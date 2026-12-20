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
 * Real-server evidence for the one slopes switch: the effective state every shape and render path
 * reads equals the server's loaded {@code enableSlantedSlopes} value, the default NeoForge used for
 * a new file follows {@link LayeredBlockSlopes#slopesOnByDefault()}, and a real layered block's
 * collision is flat when the value is {@code false} and slanted when it is {@code true}.
 *
 * <p>In this repo's own {@code runGameTestServer} (no add-on installed, fresh world) the file is
 * created with {@code false}, so this proves Layered Blocks alone stays flat; CI pins that with
 * {@value #EXPECT_ENV}{@code =false}. The Layered Block Slopes add-on's CI runs the {@code true}
 * case (fresh world with the add-on). Client agreement over a real connection is the
 * dedicated-server join check in {@code tools/client-smoke/join_check.py}.
 */
@GameTestHolder(LayeredSlopesMod.MODID)
@PrefixGameTestTemplate(false)
public final class LayeredBlockSlopesGameTests {
    static final String EXPECT_ENV = "LAYEREDSLOPES_GAMETEST_EXPECT_SLOPES";

    private LayeredBlockSlopesGameTests() {}

    @GameTest(template = "flat_platform")
    public static void slopeCollisionFollowsTheServerConfig(GameTestHelper helper) {
        // Server thread, server config loaded: reading the live value is safe here.
        boolean configured = SlantedSlopesConfig.ENABLE_SLANTED_SLOPES.get();
        boolean defaultValue = SlantedSlopesConfig.ENABLE_SLANTED_SLOPES.getDefault();
        boolean enabled = SlantedSlopesConfig.isEnabled();
        String state = "enableSlantedSlopes=" + configured + ", default=" + defaultValue
                + ", requesters=" + LayeredBlockSlopes.defaultRequesters() + ", effective=" + enabled;

        helper.assertTrue(enabled == configured,
                "the effective state must be the server's enableSlantedSlopes value and nothing else: " + state);
        helper.assertTrue(defaultValue == LayeredBlockSlopes.slopesOnByDefault(),
                "the default must be true exactly when a mod asked for slopes by default: " + state);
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
