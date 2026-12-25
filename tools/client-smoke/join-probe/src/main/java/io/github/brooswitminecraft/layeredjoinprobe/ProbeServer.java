package io.github.brooswitminecraft.layeredjoinprobe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import io.github.brooswitminecraft.layeredslopes.LayeredBlock;
import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;
import io.github.brooswitminecraft.layeredslopes.slanted.SlantedSlopesConfig;

/**
 * Server half of the join probe: builds the test cell when the server starts, then on every login
 * (the first join and each reconnect) moves the player next to it and appends one JSON line to
 * {@code joinprobe-server.jsonl} with the server's own effective state, its loaded
 * {@code enableSlantedSlopes} value and the cell's server-side collision shape.
 */
@EventBusSubscriber(modid = LayeredJoinProbe.MODID)
public final class ProbeServer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static int logins;

    private ProbeServer() {}

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        ServerLevel level = event.getServer().overworld();
        BlockPos cell = LayeredJoinProbe.CELL;
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                level.setBlock(new BlockPos(x, cell.getY() - 1, z), Blocks.STONE.defaultBlockState(), 3);
                for (int y = 0; y <= 3; y++) {
                    level.setBlock(new BlockPos(x, cell.getY() + y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        level.setBlock(cell, LayeredSlopesMod.LAYERED_DIRT.get().defaultBlockState().setValue(LayeredBlock.LAYERS, 4), 3);
        level.setBlock(cell.east(), Blocks.STONE.defaultBlockState(), 3);
        // The old-world migration fixture is intentionally outside the cleared render test pad.
        BlockPos sentinel = cell.offset(6,0,0);
        BlockState expected = LayeredSlopesMod.LAYERED_DIRT.get().defaultBlockState().setValue(LayeredBlock.LAYERS,7);
        if (Files.exists(Path.of("joinprobe-require-old-world"))) {
            if (!level.getBlockState(sentinel).equals(expected) || !level.getBlockState(sentinel.below()).is(Blocks.STONE)) {
                throw new IllegalStateException("old-world layered sentinel was lost or changed on upgrade: " + level.getBlockState(sentinel));
            }
            LOGGER.info("LAYERED_JOIN_PROBE_OLD_SENTINEL_PRESERVED");
        } else {
            level.setBlock(sentinel.below(),Blocks.STONE.defaultBlockState(),3);
            level.setBlock(sentinel,expected,3);
            LOGGER.info("LAYERED_JOIN_PROBE_OLD_SENTINEL_CREATED");
        }
        level.setDefaultSpawnPos(cell.west(2), 0.0F);
        LOGGER.info("LAYERED_JOIN_PROBE_SERVER_READY");
    }

    @SubscribeEvent
    public static void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        BlockPos cell = LayeredJoinProbe.CELL;
        player.setInvulnerable(true);
        player.teleportTo(level, cell.getX() - 1.5, cell.getY(), cell.getZ() + 0.5, -90.0F, 30.0F);

        logins++;
        BlockState state = level.getBlockState(cell);
        VoxelShape collision = state.getCollisionShape(level, cell);
        String line = String.format(Locale.ROOT,
                "{\"login\":%d,\"block\":%s,\"enabled\":%s,\"configured\":%s,\"collision\":%s,\"collisionTop\":%.5f}",
                logins, LayeredJoinProbe.quote(String.valueOf(state)), SlantedSlopesConfig.isEnabled(),
                SlantedSlopesConfig.ENABLE_SLANTED_SLOPES.get(), LayeredJoinProbe.quote(LayeredJoinProbe.describe(collision)),
                LayeredJoinProbe.top(collision));
        LOGGER.info("LAYERED_JOIN_PROBE_SERVER {}", line);
        try {
            Files.writeString(Path.of("joinprobe-server.jsonl"), line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException failure) {
            throw new IllegalStateException("could not write the server probe report", failure);
        }
    }
}
