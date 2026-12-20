package io.github.brooswitminecraft.layeredjoinprobe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.fml.common.Mod;

/**
 * CI-only probe for {@code tools/client-smoke/join_check.py}; never shipped. The same probe runs
 * on a real dedicated server ({@link ProbeServer}) and on a real client that joins it
 * ({@link ProbeClient}), beside whichever Layered Blocks jar each process was given, and both
 * report what they see at one sloped test cell so the script can compare them.
 *
 * <p>It is compiled against the OLDEST supported Layered Blocks release (v0.7.0), so it only uses
 * API every Layered Blocks build it runs beside has: {@code SlantedSlopesConfig.isEnabled()},
 * {@code SlantedSlopesConfig.ENABLE_SLANTED_SLOPES}, {@code LayeredSlopesMod.LAYERED_DIRT} and
 * {@code LayeredBlock.LAYERS}.
 */
@Mod(LayeredJoinProbe.MODID)
public final class LayeredJoinProbe {
    public static final String MODID = "layeredjoinprobe";

    /**
     * The test cell: a 4-layer floor {@code layered_dirt} with full stone to its east, on a stone
     * floor. With slopes on its east corners rise to the full neighbor (collision and render top
     * above the flat 4/16); with slopes off it is the stock flat 4/16 box. Same fixture as
     * Layered Blocks' own {@code LayeredBlockSlopesGameTests}.
     */
    public static final BlockPos CELL = new BlockPos(0, 100, 0);

    public static final String ADDRESS = "127.0.0.1:25565";

    public LayeredJoinProbe() {}

    /** The collision boxes, sorted and rounded, so server and client output compare as strings. */
    static String describe(VoxelShape shape) {
        List<String> boxes = new ArrayList<>();
        for (AABB box : shape.toAabbs()) {
            boxes.add(String.format(Locale.ROOT, "%.5f,%.5f,%.5f,%.5f,%.5f,%.5f",
                    box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ));
        }
        boxes.sort(null);
        return String.join(";", boxes);
    }

    static double top(VoxelShape shape) {
        return shape.isEmpty() ? 0.0 : shape.max(net.minecraft.core.Direction.Axis.Y);
    }

    static String quote(String value) {
        return value == null ? "null" : "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\"";
    }
}
