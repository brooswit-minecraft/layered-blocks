package io.github.brooswitminecraft.layeredslopes;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Only compiled with -PclientAcceptance, never part of a normal release. Prepares a small flat
 * platform with representative layered blocks -- including {@link LayeredSlopesMod#LAYERED_GRASS}
 * next to the spawn point, so the connecting client can observe its real render-time grass tint
 * (see {@link AcceptanceClient}).
 */
@EventBusSubscriber(modid = LayeredSlopesMod.MODID)
public final class AcceptanceServer {
    private static int ticks;

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var players = event.getServer().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.getFirst();
        var level = player.serverLevel();
        if (ticks++ == 0) {
            player.setInvulnerable(true);
            for (int x = -4; x <= 4; x++) {
                for (int z = -4; z <= 4; z++) {
                    level.setBlock(new BlockPos(x, 99, z), Blocks.STONE.defaultBlockState(), 3);
                }
            }
            level.setBlock(new BlockPos(0, 100, 0),
                    LayeredSlopesMod.LAYERED_DIRT.get().defaultBlockState()
                            .setValue(LayeredBlock.LAYERS, 8), 3);
            level.setBlock(new BlockPos(2, 100, 0),
                    LayeredSlopesMod.LAYERED_GRASS.get().defaultBlockState()
                            .setValue(LayeredBlock.LAYERS, 8), 3);
            level.setBlock(new BlockPos(4, 100, 0),
                    LayeredSlopesMod.LAYERED_STONE.get().defaultBlockState()
                            .setValue(LayeredBlock.LAYERS, 4), 3);
            // A continuous snow hillside: several joined cells with varying
            // heights and two-dimensional gradients, including uneven fans.
            for (int x = 5; x <= 15; x++) {
                for (int z = -4; z <= 4; z++) {
                    level.setBlock(new BlockPos(x,99,z),Blocks.STONE.defaultBlockState(),3);
                    if (x >= 6) {
                        int h = Math.min(15, 2 + (x-6)*2 + Math.abs(z)/2);
                        level.setBlock(new BlockPos(x,100,z),LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()
                                .defaultBlockState().setValue(LayeredBlock.LAYERS,h),3);
                    }
                }
            }
            prepareSlopeSides(level);
            prepareWalls(level);
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            player.connection.teleport(4.9, 101.2, 0.5, -90f, 24f);
            // The client (AcceptanceClient) stops itself as soon as it has sampled the tint,
            // which can happen well before any later tick count here -- so this is logged once
            // the fixture is in place, not gated behind a tick count the client might outrace.
            LayeredSlopesMod.LOGGER.info("LAYERED_ACCEPTANCE_SERVER_READY");
        }
    }

    /**
     * Cells whose sloped sides are open to view, so their side textures can be photographed and checked
     * (see AcceptanceClient). A side is only visible where the cell in front is not a layer or a full
     * block, and there the shared corners sit at 0, or at 16 beside a full block. So the usual visible
     * side is a triangle leaning on a full block; both directions are here, on floors and on ceilings.
     */
    private static void prepareSlopeSides(ServerLevel level) {
        slopeSides(level, 0, Blocks.PODZOL, LayeredSlopesMod.LAYERED_PODZOL.get());
        slopeSides(level, 5, Blocks.STONE_BRICKS, LayeredSlopesMod.LAYERED_STONE_BRICKS.get());
        // Nylium ceiling layers carry their side texture turned over, nylium at the lower edge. Netherrack
        // beside them because covered nylium decays to it.
        slopeSides(level, 10, Blocks.NETHERRACK, LayeredSlopesMod.LAYERED_CRIMSON_NYLIUM.get());
        slopeSides(level, -9, Blocks.NETHERRACK, LayeredSlopesMod.LAYERED_WARPED_NYLIUM.get());
        slopeSides(level, 15, Blocks.POLISHED_BLACKSTONE_BRICKS,
                LayeredSlopesMod.LAYERED_POLISHED_BLACKSTONE_BRICKS.get());
        slopeSides(level, -14, Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS,
                LayeredSlopesMod.LAYERED_CRACKED_POLISHED_BLACKSTONE_BRICKS.get());
        // Behind the camera, model check only: grass has two side passes, and a 16-layer side looks the
        // same in the flat model whether its strip belongs to the top edge or not.
        leaning(level, new BlockPos(1, 102, -3), LayeredSlopesMod.LAYERED_GRASS.get(), 8, Anchor.FLOOR);
        leaning(level, new BlockPos(4, 102, -3), LayeredSlopesMod.LAYERED_PODZOL.get(), 16, Anchor.FLOOR);
        leaning(level, new BlockPos(7, 102, -3), LayeredSlopesMod.LAYERED_STONE_BRICKS.get(), 16, Anchor.FLOOR);
        leaning(level, new BlockPos(1, 102, -7), LayeredSlopesMod.LAYERED_CRIMSON_NYLIUM.get(), 16, Anchor.CEILING);
        leaning(level, new BlockPos(4, 102, -7), LayeredSlopesMod.LAYERED_WARPED_NYLIUM.get(), 16, Anchor.CEILING);
        // Ceiling layers next to a floor layer decide nothing about its corners, so this one keeps its own
        // height all round: the only open side that is lower than a whole block along its full width.
        for (int x = -3; x <= -1; x++) {
            for (int z = 3; z <= 5; z++) {
                BlockPos pos = new BlockPos(x, 102, z);
                level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(pos.above(), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(pos, layers(LayeredSlopesMod.LAYERED_STONE_BRICKS.get(), 4,
                        x == -2 && z == 4 ? Anchor.FLOOR : Anchor.CEILING), 3);
            }
        }
        lowCeiling(level, new BlockPos(-3, 102, -7), LayeredSlopesMod.LAYERED_CRIMSON_NYLIUM.get());
        lowCeiling(level, new BlockPos(-7, 102, -7), LayeredSlopesMod.LAYERED_WARPED_NYLIUM.get());
    }

    /** The same for a ceiling layer: floor layers all round it. Nothing below, or nylium would decay. */
    private static void lowCeiling(ServerLevel level, BlockPos center, Block layered) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos pos = center.offset(dx, 0, dz);
                level.setBlock(pos.above(), Blocks.STONE.defaultBlockState(), 3);
                if (dx == 0 && dz == 0) {
                    level.setBlock(pos, layers(layered, 4, Anchor.CEILING), 3);
                } else {
                    level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), 3);
                    level.setBlock(pos, layers(LayeredSlopesMod.LAYERED_STONE_BRICKS.get(), 4, Anchor.FLOOR), 3);
                }
            }
        }
    }

    /** Full, layer, gap, layer, full: a floor row at y 102 and a ceiling row at y 103, facing north. */
    private static void slopeSides(ServerLevel level, int x, Block full, Block layered) {
        for (int dx = 0; dx <= 4; dx++) {
            for (int y = 101; y <= 104; y++) {
                if (y == 101 || y == 104 || dx == 0 || dx == 4) {
                    level.setBlock(new BlockPos(x + dx, y, 5), full.defaultBlockState(), 3);
                }
            }
        }
        for (int dx : new int[] {1, 3}) {
            level.setBlock(new BlockPos(x + dx, 102, 5), layers(layered, 8, Anchor.FLOOR), 3);
            level.setBlock(new BlockPos(x + dx, 103, 5), layers(layered, 8, Anchor.CEILING), 3);
        }
    }

    /** One supported layer with a full block to its west and open air on its other sides. */
    private static void leaning(ServerLevel level, BlockPos pos, Block layered, int layers, Anchor anchor) {
        level.setBlock(anchor == Anchor.FLOOR ? pos.below() : pos.above(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(pos.west(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(pos, layers(layered, layers, anchor), 3);
    }

    /**
     * Layers on all four walls, west of the camera: a room open to the east with layers on its back and
     * side walls, and a post whose far side carries them too, seen from the side.
     */
    private static void prepareWalls(ServerLevel level) {
        for (int y = 101; y <= 104; y++) {
            for (int z = -2; z <= 2; z++) {
                level.setBlock(new BlockPos(-3, y, z), Blocks.STONE.defaultBlockState(), 3);
            }
            for (int x = -2; x <= -1; x++) {
                level.setBlock(new BlockPos(x, y, -2), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x, y, 2), Blocks.STONE.defaultBlockState(), 3);
            }
            level.setBlock(new BlockPos(1, y, 2), Blocks.STONE.defaultBlockState(), 3);
        }
        onWall(level, new BlockPos(-2, 101, 0), Direction.WEST);
        onWall(level, new BlockPos(-1, 101, -1), Direction.NORTH);
        onWall(level, new BlockPos(-1, 101, 1), Direction.SOUTH);
        onWall(level, new BlockPos(0, 101, 2), Direction.EAST);
    }

    /** Dirt, slime and glowstone above each other. */
    private static void onWall(ServerLevel level, BlockPos lowest, Direction support) {
        LayeredSideBlock[] sides = {LayeredSlopesMod.LAYERED_DIRT_SIDE.get(), LayeredSlopesMod.LAYERED_SLIME_BLOCK_SIDE.get(),
                LayeredSlopesMod.LAYERED_GLOWSTONE_SIDE.get()};
        for (int i = 0; i < sides.length; i++) {
            level.setBlock(lowest.above(i), sides[i].defaultBlockState().setValue(LayeredSideBlock.SUPPORT, support)
                    .setValue(LayeredSideBlock.LAYERS, 3 + 2 * i), 3);
        }
    }

    private static BlockState layers(Block layered, int layers, Anchor anchor) {
        return layered.defaultBlockState().setValue(LayeredBlock.LAYERS, layers).setValue(LayeredBlock.ANCHOR, anchor);
    }
}
