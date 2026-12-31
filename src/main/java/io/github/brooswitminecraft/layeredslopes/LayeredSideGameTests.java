package io.github.brooswitminecraft.layeredslopes;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Layers on all four walls, on a real server: {@link LayeredSideBlock} and what the layer API does with it. */
@GameTestHolder(LayeredSlopesMod.MODID)
@PrefixGameTestTemplate(false)
public final class LayeredSideGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final int[] THICKNESSES = {1, 7, 16};

    private LayeredSideGameTests() {}

    private static LayeredBlock[] materials() {
        return new LayeredBlock[] {LayeredSlopesMod.LAYERED_SLIME_BLOCK.get(), LayeredSlopesMod.LAYERED_GLOWSTONE.get(),
                LayeredSlopesMod.LAYERED_DIRT.get()};
    }

    private static BlockState wall(LayeredBlock material, Direction support, int layers) {
        return LayeredMaterials.sideOf(material).orElseThrow().defaultBlockState()
                .setValue(LayeredSideBlock.SUPPORT, support).setValue(LayeredSideBlock.LAYERS, layers);
    }

    private static BlockState flat(LayeredBlock material, Anchor anchor, int layers) {
        return material.defaultBlockState().setValue(LayeredBlock.ANCHOR, anchor).setValue(LayeredBlock.LAYERS, layers);
    }

    private static BlockPos center(GameTestHelper helper) {
        return helper.absolutePos(new BlockPos(1, 2, 1));
    }

    /** Empties the test's room, of which the lowest cells are at 1. What was its floor goes too. */
    private static void clear(GameTestHelper helper) {
        for (BlockPos cell : BlockPos.betweenClosed(new BlockPos(0, 1, 0), new BlockPos(2, 3, 2))) {
            helper.getLevel().setBlock(helper.absolutePos(cell), AIR, QUIET);
        }
    }

    /** Puts stone under the room's middle and the four cells beside it, so that layers land and fluids spread at 1. */
    private static void ground(GameTestHelper helper) {
        BlockPos middle = helper.absolutePos(new BlockPos(1, 0, 1));
        helper.getLevel().setBlock(middle, STONE, QUIET);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            helper.getLevel().setBlock(middle.relative(side), STONE, QUIET);
        }
    }

    // ---- Growing and shrinking ----

    @GameTest(template = "flat_platform")
    public static void wallLayersGrowAndShrinkOneAtATimeOnAllFourWalls(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = center(helper);
        for (Direction support : Direction.Plane.HORIZONTAL) {
            BlockPos wallPos = pos.relative(support);
            for (LayeredBlock material : materials()) {
                clear(helper);
                helper.assertFalse(LayeredCells.addLayer(level, pos, material, support), "a layer started on no wall");
                level.setBlock(wallPos, STONE, QUIET);
                for (int layers = 1; layers <= 16; layers++) {
                    helper.assertTrue(LayeredCells.canAddLayer(level, pos, material, support)
                            && LayeredCells.addLayer(level, pos, material, support), "layer " + layers + " refused: " + support);
                    holdsExactly(helper, level, pos, material, support, layers);
                }
                refuses(helper, level, pos, material, support, "a seventeenth layer");
                for (int left = 15; left >= 0; left--) {
                    helper.assertTrue(LayeredCells.canTakeLayer(level, pos, material)
                            && LayeredCells.takeLayer(level, pos, material), "no layer taken with " + (left + 1) + " left");
                    if (left > 0) {
                        holdsExactly(helper, level, pos, material, support, left);
                    }
                }
                helper.assertTrue(level.getBlockState(pos).isAir() && !LayeredCells.takeLayer(level, pos, material),
                        "the last layer should leave air, left " + level.getBlockState(pos));
                helper.assertTrue(level.getBlockState(wallPos) == STONE, "the wall itself changed");
            }
            refusesWhatIsNoRoomOrNoWall(helper, level, pos, support);
        }
        clear(helper);
        helper.succeed();
    }

    private static void holdsExactly(GameTestHelper helper, ServerLevel level, BlockPos pos, LayeredBlock material,
            Direction support, int layers) {
        BlockState state = level.getBlockState(pos);
        helper.assertTrue(state == wall(material, support, layers), "expected " + layers + " on the " + support + " wall, got " + state);
        double thick = layers / 16.0;
        AABB expected = switch (support) {
            case NORTH -> new AABB(0, 0, 0, 1, 1, thick);
            case SOUTH -> new AABB(0, 0, 1 - thick, 1, 1, 1);
            case WEST -> new AABB(0, 0, 0, thick, 1, 1);
            default -> new AABB(1 - thick, 0, 0, 1, 1, 1);
        };
        helper.assertTrue(state.getShape(level, pos).bounds().equals(expected)
                && state.getCollisionShape(level, pos).bounds().equals(expected), state + " has shape " + state.getShape(level, pos).bounds());
        helper.assertTrue(state.isCollisionShapeFullBlock(level, pos) == (layers == 16), state + " must be a full block only at sixteen");
        helper.assertTrue(state.isPathfindable(PathComputationType.LAND) == (layers <= 3)
                && !state.isPathfindable(PathComputationType.WATER), "mobs and " + state);
        // Light, name, item and material are those of the same layers on the floor.
        BlockState floor = flat(material, Anchor.FLOOR, layers);
        helper.assertTrue(state.getLightEmission(level, pos) == floor.getLightEmission(level, pos),
                state + " shines at " + state.getLightEmission(level, pos) + ", on the floor at " + floor.getLightEmission(level, pos));
        LayeredForm form = LayeredMaterials.formOf(state).orElse(null);
        helper.assertTrue(form != null && form.block() == material && form.layers() == layers
                && state.getBlock().asItem() == material.asItem()
                && state.getBlock().getDescriptionId().equals(material.getDescriptionId()), state + " is made of " + form);
    }

    private static void refuses(GameTestHelper helper, ServerLevel level, BlockPos pos, LayeredBlock material,
            Direction support, String what) {
        BlockState before = level.getBlockState(pos);
        helper.assertTrue(!LayeredCells.canAddLayer(level, pos, material, support)
                && !LayeredCells.addLayer(level, pos, material, support) && level.getBlockState(pos) == before,
                what + " was accepted on the " + support + " wall: " + before + " is now " + level.getBlockState(pos));
    }

    private static void refusesWhatIsNoRoomOrNoWall(GameTestHelper helper, ServerLevel level, BlockPos pos, Direction support) {
        BlockPos wallPos = pos.relative(support);
        LayeredBlock dirt = LayeredSlopesMod.LAYERED_DIRT.get();
        LayeredBlock slime = LayeredSlopesMod.LAYERED_SLIME_BLOCK.get();
        level.setBlock(wallPos, STONE, QUIET);
        refuses(helper, level, pos, LayeredSlopesMod.LAYERED_STONE.get(), support, "a material without a wall form");
        for (BlockState there : new BlockState[] {Blocks.WATER.defaultBlockState(), Blocks.SHORT_GRASS.defaultBlockState(), STONE,
                flat(dirt, Anchor.FLOOR, 3), flat(dirt, Anchor.CEILING, 3), wall(slime, support, 3),
                wall(dirt, support.getClockWise(), 3), wall(dirt, support.getOpposite(), 3)}) {
            level.setBlock(pos, there, QUIET);
            refuses(helper, level, pos, dirt, support, "a layer over " + there);
        }
        level.setBlock(pos, AIR, QUIET);
        for (BlockState noWall : new BlockState[] {AIR, Blocks.WATER.defaultBlockState(), Blocks.OAK_FENCE.defaultBlockState(),
                Blocks.STONE_SLAB.defaultBlockState(), flat(dirt, Anchor.FLOOR, 15), Blocks.SHORT_GRASS.defaultBlockState()}) {
            level.setBlock(wallPos, noWall, QUIET);
            refuses(helper, level, pos, dirt, support, "a first layer on " + noWall);
        }
        // Layers that are there already stay and grow on a wall that was worn thinner.
        level.setBlock(wallPos, flat(dirt, Anchor.FLOOR, 2), QUIET);
        level.setBlock(pos, wall(dirt, support, 4), QUIET);
        helper.assertTrue(LayeredCells.addLayer(level, pos, dirt, support)
                && level.getBlockState(pos) == wall(dirt, support, 5), "a worn wall lets go of its layers");
        level.setBlock(wallPos, AIR, QUIET);
        refuses(helper, level, pos, dirt, support, "a layer on a wall that is gone");
    }

    // ---- A player's clicks ----

    @GameTest(template = "flat_platform")
    public static void clickingAWallPlacesLayersOnIt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = center(helper);
        FakePlayer player = FakePlayerFactory.getMinecraft(level);
        player.setGameMode(GameType.SURVIVAL);
        for (Direction support : Direction.Plane.HORIZONTAL) {
            BlockPos wallPos = pos.relative(support);
            Direction open = support.getOpposite();
            for (LayeredBlock material : materials()) {
                clear(helper);
                level.setBlock(wallPos, STONE, QUIET);
                click(helper, player, material, wallPos, open, false, 1);
                helper.assertTrue(level.getBlockState(pos) == wall(material, support, 1),
                        "a click on the " + support + " wall made " + level.getBlockState(pos));
                click(helper, player, material, pos, open, false, 1);
                helper.assertTrue(level.getBlockState(pos) == wall(material, support, 2), "a second click made " + level.getBlockState(pos));
                // Its top edge isn't the face that grows, so that click goes to the cell above.
                click(helper, player, material, pos, Direction.UP, false, 1);
                helper.assertTrue(level.getBlockState(pos) == wall(material, support, 2)
                        && level.getBlockState(pos.above()) == flat(material, Anchor.FLOOR, 1),
                        "a click on the edge made " + level.getBlockState(pos) + " and " + level.getBlockState(pos.above()));
                level.setBlock(pos.above(), AIR, QUIET);
                level.setBlock(pos, wall(material, support, 16), QUIET);
                click(helper, player, material, pos, open, false, 1);
                helper.assertTrue(level.getBlockState(pos) == wall(material, support, 16)
                        && level.getBlockState(pos.relative(open)) == wall(material, support, 1),
                        "a click on a full stack made " + level.getBlockState(pos.relative(open)));
                level.setBlock(pos.relative(open), AIR, QUIET);

                // With ground right below, a click keeps doing what it always did, unless the player sneaks.
                level.setBlock(pos.below(), STONE, QUIET);
                level.setBlock(pos, AIR, QUIET);
                click(helper, player, material, wallPos, open, false, 1);
                helper.assertTrue(level.getBlockState(pos) == flat(material, Anchor.FLOOR, 1),
                        "a click above the ground made " + level.getBlockState(pos));
                level.setBlock(pos, AIR, QUIET);
                click(helper, player, material, wallPos, open, true, 1);
                helper.assertTrue(level.getBlockState(pos) == wall(material, support, 1),
                        "a sneaking click above the ground made " + level.getBlockState(pos));
            }
            clicksThatStayWhatTheyWere(helper, player, pos, support);
        }
        player.setShiftKeyDown(false);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        clear(helper);
        helper.succeed();
    }

    private static void clicksThatStayWhatTheyWere(GameTestHelper helper, FakePlayer player, BlockPos pos, Direction support) {
        ServerLevel level = helper.getLevel();
        BlockPos wallPos = pos.relative(support);
        Direction open = support.getOpposite();
        LayeredBlock dirt = LayeredSlopesMod.LAYERED_DIRT.get();
        LayeredBlock stone = LayeredSlopesMod.LAYERED_STONE.get();
        level.setBlock(pos.below(), AIR, QUIET);
        level.setBlock(pos, AIR, QUIET);
        click(helper, player, stone, wallPos, open, false, 1);
        helper.assertTrue(level.getBlockState(pos) == flat(stone, Anchor.FLOOR, 1),
                "a material without a wall form made " + level.getBlockState(pos));
        level.setBlock(pos, Blocks.WATER.defaultBlockState(), QUIET);
        click(helper, player, dirt, wallPos, open, false, 1);
        helper.assertTrue(level.getBlockState(pos) == flat(dirt, Anchor.FLOOR, 1), "a click into water made " + level.getBlockState(pos));
        level.setBlock(pos, AIR, QUIET);
        level.setBlock(wallPos, Blocks.OAK_FENCE.defaultBlockState(), QUIET);
        click(helper, player, dirt, wallPos, open, false, 1);
        helper.assertTrue(level.getBlockState(pos) == flat(dirt, Anchor.FLOOR, 1), "a click on a fence made " + level.getBlockState(pos));
        // Another material's item doesn't thicken the stack.
        level.setBlock(wallPos, STONE, QUIET);
        level.setBlock(pos, wall(dirt, support, 3), QUIET);
        click(helper, player, stone, pos, open, false, 1);
        helper.assertTrue(level.getBlockState(pos) == wall(dirt, support, 3), "another material changed the stack: " + level.getBlockState(pos));
        level.setBlock(pos.relative(open), AIR, QUIET);
    }

    /** What the server does when a player right-clicks {@code face} of the block at {@code clicked}. */
    private static void click(GameTestHelper helper, FakePlayer player, LayeredBlock material, BlockPos clicked, Direction face,
            boolean sneaking, int spent) {
        ItemStack stack = new ItemStack(material, 5);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        player.setShiftKeyDown(sneaking);
        Vec3 where = Vec3.atCenterOf(clicked).relative(face, 0.5);
        player.gameMode.useItemOn(player, helper.getLevel(), stack, InteractionHand.MAIN_HAND,
                new BlockHitResult(where, face, clicked, false));
        helper.assertTrue(stack.getCount() == 5 - spent, "a click spent " + (5 - stack.getCount()) + " items, not " + spent);
    }

    // ---- The wall goes away ----

    @GameTest(template = "flat_platform")
    public static void withoutTheirWallLayersFallInFullNumber(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = center(helper);
        ground(helper);
        for (Direction support : Direction.Plane.HORIZONTAL) {
            BlockPos wallPos = pos.relative(support);
            for (LayeredBlock material : materials()) {
                for (int layers : THICKNESSES) {
                    BlockState onWall = wall(material, support, layers);
                    // A wall is still there: they stay, also when it is swapped or worn down to one layer.
                    clear(helper);
                    for (BlockState still : new BlockState[] {STONE, Blocks.GLASS.defaultBlockState(), flat(material, Anchor.FLOOR, 1),
                            flat(material, Anchor.CEILING, 1)}) {
                        level.setBlock(wallPos, still, QUIET);
                        settle(level, pos, onWall);
                        helper.assertTrue(level.getBlockState(pos) == onWall, still + " should still hold " + onWall);
                    }
                    for (BlockState gone : new BlockState[] {AIR, Blocks.SHORT_GRASS.defaultBlockState()}) {
                        level.setBlock(wallPos, gone, QUIET);
                        level.setBlock(pos.below(), STONE, QUIET);
                        settle(level, pos, onWall);
                        helper.assertTrue(level.getBlockState(pos) == flat(material, Anchor.FLOOR, layers),
                                onWall + " above the ground became " + level.getBlockState(pos));

                        level.setBlock(pos.below(), AIR, QUIET);
                        level.setBlock(pos.above(), STONE, QUIET);
                        settle(level, pos, onWall);
                        helper.assertTrue(level.getBlockState(pos) == flat(material, Anchor.CEILING, layers),
                                onWall + " under a ceiling became " + level.getBlockState(pos));

                        level.setBlock(pos.above(), AIR, QUIET);
                        settle(level, pos, onWall);
                        BlockState falling = level.getBlockState(pos);
                        falling.tick(level, pos, level.random);
                        helper.assertTrue(level.getBlockState(pos).isAir()
                                && level.getBlockState(pos.below()) == flat(material, Anchor.FLOOR, layers),
                                onWall + " in the open left " + level.getBlockState(pos) + " over " + level.getBlockState(pos.below()));
                        level.setBlock(pos.below(), AIR, QUIET);
                    }
                }
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** What the scheduled block tick does after the wall changed, at once. */
    private static void settle(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, QUIET);
        state.tick(level, pos, level.random);
    }

    /** The same through the game's own neighbor updates and scheduled ticks, on all four sides of one pillar. */
    @GameTest(template = "flat_platform")
    public static void breakingTheWallDropsItsLayers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pillar = center(helper);
        LayeredBlock dirt = LayeredSlopesMod.LAYERED_DIRT.get();
        clear(helper);
        ground(helper);
        level.setBlock(pillar, STONE, QUIET);
        int layers = 3;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            level.setBlock(pillar.relative(side), wall(dirt, side.getOpposite(), layers++), QUIET);
        }
        helper.runAfterDelay(5, () -> {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                helper.assertTrue(level.getBlockState(pillar.relative(side)).getBlock() instanceof LayeredSideBlock,
                        "control: layers stay while the pillar stands");
            }
            level.destroyBlock(pillar, false);
        });
        helper.runAfterDelay(15, () -> {
            int expected = 3;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos cell = pillar.relative(side);
                helper.assertTrue(level.getBlockState(cell).isAir()
                        && level.getBlockState(cell.below()) == flat(dirt, Anchor.FLOOR, expected),
                        expected + " layers left " + level.getBlockState(cell) + " over " + level.getBlockState(cell.below()));
                expected++;
            }
            clear(helper);
            helper.succeed();
        });
    }

    /** A wall replaced by something that is no wall, with the neighbor updates that really happen then. */
    @GameTest(template = "flat_platform")
    public static void whatIsNoWallHoldsNoLayers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = center(helper);
        clear(helper);
        level.setBlock(pos.below(), STONE, QUIET);
        for (Direction support : Direction.Plane.HORIZONTAL) {
            BlockPos wallPos = pos.relative(support);
            for (LayeredBlock material : materials()) {
                for (int layers : THICKNESSES) {
                    BlockState onWall = wall(material, support, layers);
                    // The ladder as one climbs it: on the next block along, open towards the layers.
                    for (BlockState noWall : new BlockState[] {Blocks.OAK_FENCE.defaultBlockState(),
                            Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, support.getOpposite()),
                            Blocks.TORCH.defaultBlockState(), Blocks.GLASS_PANE.defaultBlockState(), Blocks.STONE_SLAB.defaultBlockState()}) {
                        replaceWall(level, pos, onWall, wallPos, noWall);
                        helper.assertTrue(level.getBlockTicks().hasScheduledTick(pos, onWall.getBlock()),
                                noWall + " in the wall's place left " + onWall + " hanging");
                        refuses(helper, level, pos, material, support, "a layer held by " + noWall);
                        onWall.tick(level, pos, level.random);
                        helper.assertTrue(level.getBlockState(pos) == flat(material, Anchor.FLOOR, layers),
                                onWall + " beside " + noWall + " became " + level.getBlockState(pos));
                    }
                    // Still a wall, or a wall of layers that has been worn.
                    for (BlockState stillWall : new BlockState[] {Blocks.GLASS.defaultBlockState(), Blocks.DIRT_PATH.defaultBlockState(),
                            flat(material, Anchor.FLOOR, 1), flat(material, Anchor.CEILING, 1), wall(material, support.getOpposite(), 15)}) {
                        replaceWall(level, pos, onWall, wallPos, stillWall);
                        helper.assertFalse(level.getBlockTicks().hasScheduledTick(pos, onWall.getBlock()),
                                stillWall + " should hold " + onWall);
                        onWall.tick(level, pos, level.random);
                        helper.assertTrue(level.getBlockState(pos) == onWall, stillWall + " let go of " + onWall);
                    }
                }
            }
            level.setBlock(wallPos, AIR, QUIET);
        }
        clear(helper);
        helper.succeed();
    }

    private static void replaceWall(ServerLevel level, BlockPos pos, BlockState onWall, BlockPos wallPos, BlockState by) {
        level.setBlock(wallPos, STONE, QUIET);
        level.setBlock(pos, onWall, QUIET);
        level.getBlockTicks().clearArea(new BoundingBox(pos));
        level.setBlock(wallPos, by, Block.UPDATE_ALL);
    }

    // ---- Across a chunk border ----

    /**
     * Layers at the edge of a loaded chunk, their wall in the next one, far away from every other test.
     * {@code near} is the chunk to keep loaded: then the layers' chunk is only just loaded, without
     * ticking, and the wall's isn't.
     */
    private record Seam(ServerLevel level, ChunkPos near, BlockPos cell, BlockPos wall) {
        static final int LAYERS = 5;

        static Seam at(GameTestHelper helper, int chunksAway) {
            BlockPos origin = helper.absolutePos(BlockPos.ZERO);
            ChunkPos home = new ChunkPos(origin);
            ChunkPos near = new ChunkPos(home.x + chunksAway, home.z);
            BlockPos cell = new BlockPos(new ChunkPos(near.x + 2, near.z).getMaxBlockX(), origin.getY() + 1, near.getMiddleBlockZ());
            return new Seam(helper.getLevel(), near, cell, cell.east());
        }

        void keepLoaded(ChunkPos chunk, boolean loaded) {
            level.setChunkForced(chunk.x, chunk.z, loaded);
        }

        BlockState onWall() {
            return LayeredSideGameTests.wall(LayeredSlopesMod.LAYERED_DIRT.get(), Direction.EAST, LAYERS);
        }

        void build() {
            keepLoaded(near, true);
            level.setBlock(cell.below(), STONE, QUIET);
            level.setBlock(wall, STONE, QUIET);
            level.setBlock(cell, onWall(), QUIET);
        }

        boolean willLookAgain() {
            return level.getBlockTicks().hasScheduledTick(cell, onWall().getBlock());
        }

        /** The layers' chunk, or null while it is away. Asking the level for it, or for a block in it, would keep it loaded. */
        LevelChunk layersChunk() {
            ChunkPos chunk = new ChunkPos(cell);
            return level.getChunkSource().getChunkNow(chunk.x, chunk.z);
        }

        boolean settled() {
            LevelChunk chunk = layersChunk();
            return chunk != null && chunk.getBlockState(cell) == flat(LayeredSlopesMod.LAYERED_DIRT.get(), Anchor.FLOOR, LAYERS);
        }

        /** Whether scheduled ticks run in the layers' chunk. */
        boolean ticks() {
            long chunk = ChunkPos.asLong(cell);
            return level.getChunkSource().isPositionTicking(chunk) && level.areEntitiesLoaded(chunk);
        }

        /**
         * Waits for something the game does with chunks on other threads. The test server runs its ticks as
         * fast as it can: a chunk that takes half a second may take five ticks or over a thousand, so counting
         * them says nothing about such work. While it isn't done, each tick here takes a little real time. That is
         * well under a tick's 50 ms, because the game only unloads chunks in the time its ticks have to spare.
         */
        void waitForChunks(GameTestHelper helper, GameTestSequence sequence, BooleanSupplier done, String what) {
            sequence.thenWaitUntil(() -> {
                if (!done.getAsBoolean()) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                    helper.fail(what + "; " + describe());
                }
            });
        }

        /** Breaks the wall while the layers' chunk can't tick, so the check is still to come. */
        void breakWall(GameTestHelper helper) {
            level.setBlock(wall, AIR, Block.UPDATE_ALL);
            helper.assertTrue(level.getBlockState(cell) == onWall() && willLookAgain(),
                    "the broken wall should make its layers look; " + describe());
        }

        /** Lets both chunks go, until the layers' chunk is really gone and not only out of reach. */
        void goAway(GameTestHelper helper, GameTestSequence sequence) {
            sequence.thenExecute(() -> keepLoaded(near, false));
            // The scheduled ticks leave the level with their chunk. Until then a returning chunk is the old one.
            waitForChunks(helper, sequence, () -> !level.isLoaded(cell) && !level.isLoaded(wall) && !willLookAgain(),
                    "both chunks should unload");
            sequence.thenIdle(20);
        }

        /** Loads the wall's chunk, and so lets the layers' chunk tick. Then the layers have to come down at once. */
        void comeBackAndSettle(GameTestHelper helper, GameTestSequence sequence) {
            sequence.thenExecute(() -> keepLoaded(new ChunkPos(wall), true));
            waitForChunks(helper, sequence, this::ticks, "the layers' chunk should load and tick");
            sequence.thenExecute(() -> helper.assertTrue(settled() || willLookAgain(),
                            "the check of the layers was lost on the way; " + describe()))
                    .thenIdle(LayeredSideBlock.LOOK_AGAIN_TICKS + 2)
                    .thenExecute(() -> {
                        helper.assertTrue(settled(),
                                "layers without a wall stayed as they were after their wall's chunk came back; " + describe());
                        for (BlockPos used : List.of(cell, cell.below(), wall)) {
                            level.setBlock(used, AIR, QUIET);
                        }
                        keepLoaded(near, false);
                        keepLoaded(new ChunkPos(wall), false);
                    });
        }

        /** What a failure needs to tell a slow chunk from a lost check. */
        private String describe() {
            LevelChunk chunk = layersChunk();
            return "layers' chunk loaded=" + level.isLoaded(cell) + " ticking=" + ticks() + ", wall's chunk loaded=" + level.isLoaded(wall)
                    + ", check scheduled=" + willLookAgain() + ", block=" + (chunk == null ? "away" : chunk.getBlockState(cell));
        }
    }

    /** The check itself comes while the wall's chunk is away: it loads nothing, and isn't lost. */
    @GameTest(template = "flat_platform", timeoutTicks = 1200)
    public static void layersLookAgainForAWallWhoseChunkIsAway(GameTestHelper helper) {
        Seam seam = Seam.at(helper, 64);
        ServerLevel level = seam.level();
        seam.build();
        level.setBlock(seam.wall(), AIR, QUIET);
        GameTestSequence sequence = helper.startSequence();
        seam.waitForChunks(helper, sequence, () -> level.isLoaded(seam.cell()) && !level.isLoaded(seam.wall()),
                "the wall's chunk should unload and the layers' chunk stay");
        sequence.thenExecute(() -> {
            helper.assertFalse(seam.willLookAgain(), "control: nothing should be scheduled yet");
            seam.onWall().tick(level, seam.cell(), level.random);
            helper.assertTrue(level.getBlockState(seam.cell()) == seam.onWall(), "layers changed without knowing about their wall");
            helper.assertFalse(level.isLoaded(seam.wall()), "looking for the wall loaded its chunk");
            helper.assertTrue(seam.willLookAgain(), "the check was dropped because the wall's chunk is away");
        });
        seam.comeBackAndSettle(helper, sequence);
        sequence.thenSucceed();
    }

    /**
     * The wall breaks, and both chunks unload before the layers have had their tick. Once with the layers only
     * just built, and once with their chunk saved since, as it nearly always is in a world: then nothing but
     * the scheduled check itself is left to save.
     */
    @GameTest(template = "flat_platform", timeoutTicks = 1200)
    public static void layersSettleWhenBothChunksUnloadedRightAfterTheWallBroke(GameTestHelper helper) {
        Seam justBuilt = Seam.at(helper, 96);
        justBuilt.build();
        justBuilt.breakWall(helper);
        GameTestSequence sequence = helper.startSequence();
        unloadAndComeBack(helper, sequence, justBuilt);

        Seam saved = Seam.at(helper, 128);
        sequence.thenExecute(saved::build);
        saved.waitForChunks(helper, sequence, () -> {
            saved.level().getChunkSource().save(false);
            return !saved.layersChunk().isUnsaved();
        }, "the layers' chunk should be saved");
        sequence.thenExecute(() -> {
            helper.assertFalse(saved.layersChunk().isUnsaved() || saved.willLookAgain(), "control: nothing should be left to save");
            saved.breakWall(helper);
        });
        unloadAndComeBack(helper, sequence, saved);
        sequence.thenSucceed();
    }

    private static void unloadAndComeBack(GameTestHelper helper, GameTestSequence sequence, Seam seam) {
        AtomicReference<LevelChunk> before = new AtomicReference<>();
        sequence.thenExecute(() -> before.set(seam.layersChunk()));
        seam.goAway(helper, sequence);
        seam.comeBackAndSettle(helper, sequence);
        sequence.thenExecute(() -> helper.assertTrue(before.get() != null && seam.layersChunk() != before.get(),
                "control: the layers' chunk never unloaded"));
    }

    // ---- Fluids ----

    @GameTest(template = "flat_platform")
    public static void bucketsAndFluidsDoNotReplaceWallLayers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = center(helper);
        clear(helper);
        for (Direction support : Direction.Plane.HORIZONTAL) {
            level.setBlock(pos.relative(support), STONE, QUIET);
            for (LayeredBlock material : materials()) {
                for (int layers : THICKNESSES) {
                    BlockState state = wall(material, support, layers);
                    level.setBlock(pos, state, QUIET);
                    LayeredSideBlock side = (LayeredSideBlock) state.getBlock();
                    for (Fluid fluid : new Fluid[] {Fluids.WATER, Fluids.LAVA}) {
                        BucketItem bucket = (BucketItem) fluid.getBucket();
                        helper.assertTrue(!bucket.emptyContents(null, level, pos, null) && !state.canBeReplaced(fluid)
                                && !side.canPlaceLiquid(null, level, pos, state, fluid)
                                && !side.placeLiquid(level, pos, state, fluid.defaultFluidState())
                                && level.getBlockState(pos) == state, fluid + " replaced " + state + " by " + level.getBlockState(pos));
                    }
                }
            }
            level.setBlock(pos.relative(support), AIR, QUIET);
        }
        clear(helper);
        helper.succeed();
    }

    /**
     * Water and lava flow for real from a source in the middle. Three of the cells around it hold wall
     * layers, turned to the fluid with their open face, one edge or the other; the fourth is empty and
     * must fill up, which shows that the fluid did flow.
     */
    @GameTest(template = "flat_platform", timeoutTicks = 600)
    public static void flowingWaterAndLavaLeaveWallLayersAlone(GameTestHelper helper) {
        Runnable[] ends = new Runnable[1];
        int delay = 1;
        for (int i = 0; i < 8; i++) {
            Fluid fluid = i < 4 ? Fluids.WATER : Fluids.LAVA;
            int round = i;
            helper.runAfterDelay(delay, () -> ends[0] = flow(helper, fluid, round));
            delay += fluid == Fluids.WATER ? 15 : 45;
            helper.runAfterDelay(delay++, () -> ends[0].run());
        }
        helper.runAfterDelay(delay, helper::succeed);
    }

    /** Lets a fluid go; the answer checks what it did and tidies up. */
    private static Runnable flow(GameTestHelper helper, Fluid fluid, int round) {
        ServerLevel level = helper.getLevel();
        BlockPos source = helper.absolutePos(new BlockPos(1, 1, 1));
        List<Direction> sides = Direction.Plane.HORIZONTAL.stream().toList();
        clear(helper);
        ground(helper);
        // The corners and the cells behind the four sides, which lie just outside the test's room.
        BlockState[] outside = new BlockState[4];
        BlockState[] around = new BlockState[4];
        for (int i = 0; i < 4; i++) {
            Direction side = sides.get(i);
            level.setBlock(source.relative(side).relative(side.getClockWise()), STONE, QUIET);
            outside[i] = level.getBlockState(source.relative(side, 2));
            level.setBlock(source.relative(side, 2), STONE, QUIET);
        }
        int open = round % 4;
        for (int i = 0; i < 4; i++) {
            if (i == open) {
                continue;
            }
            Direction side = sides.get(i);
            int turn = Math.floorMod(i - open, 4) - 1 + round / 4;
            Direction support = switch (turn % 3) {
                case 0 -> side;
                case 1 -> side.getClockWise();
                default -> side.getCounterClockWise();
            };
            around[i] = wall(materials()[(turn + round) % 3], support, THICKNESSES[(turn + open) % 3]);
            level.setBlock(source.relative(side), around[i], QUIET);
        }
        level.setBlock(source, fluid.defaultFluidState().createLegacyBlock(), QUIET);
        level.scheduleTick(source, fluid, 1);
        return () -> {
            helper.assertTrue(level.getFluidState(source.relative(sides.get(open))).getType().isSame(fluid),
                    "control: " + fluid + " must flow into the empty cell beside it");
            for (int i = 0; i < 4; i++) {
                helper.assertTrue(i == open || level.getBlockState(source.relative(sides.get(i))) == around[i],
                        fluid + " changed " + around[i] + " into " + level.getBlockState(source.relative(sides.get(i))));
            }
            clear(helper);
            for (int i = 0; i < 4; i++) {
                level.setBlock(source.relative(sides.get(i), 2), outside[i], QUIET);
            }
        };
    }

    // ---- Harvesting, moving house, saving ----

    @GameTest(template = "flat_platform")
    public static void wallLayersDropWhatTheSameLayersDropOnTheFloor(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = center(helper);
        clear(helper);
        ItemStack silk = new ItemStack(Items.DIAMOND_PICKAXE);
        silk.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH), 1);
        LayeredBlock glowstone = LayeredSlopesMod.LAYERED_GLOWSTONE.get();
        for (Direction support : Direction.Plane.HORIZONTAL) {
            level.setBlock(pos.relative(support), STONE, QUIET);
            for (int layers = 1; layers <= 16; layers++) {
                for (LayeredBlock material : materials()) {
                    BlockState state = wall(material, support, layers);
                    List<ItemStack> withSilk = drops(level, pos, state, silk);
                    helper.assertTrue(withSilk.size() == 1 && ItemStack.matches(withSilk.getFirst(), new ItemStack(material, layers)),
                            state + " should drop its " + layers + " layers, got " + withSilk);
                    List<ItemStack> byHand = drops(level, pos, state, ItemStack.EMPTY);
                    int count = byHand.stream().mapToInt(ItemStack::getCount).sum();
                    // A block of glowstone gives two to four dust, so n layers give n sixteenths of that.
                    helper.assertTrue(material == glowstone
                            ? byHand.stream().allMatch(drop -> drop.is(Items.GLOWSTONE_DUST))
                                    && count >= layers * 2 / 16 && count <= (layers * 4 + 15) / 16
                            : count == layers && byHand.getFirst().is(material.asItem()), state + " dropped by hand " + byHand);
                }
            }
            // Broken in the world: items really appear.
            BlockState mined = wall(LayeredSlopesMod.LAYERED_DIRT.get(), support, 6);
            level.setBlock(pos, mined, QUIET);
            level.destroyBlock(pos, true);
            List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1));
            int found = items.stream().filter(item -> item.getItem().is(LayeredSlopesMod.LAYERED_DIRT.get().asItem()))
                    .mapToInt(item -> item.getItem().getCount()).sum();
            items.forEach(ItemEntity::discard);
            helper.assertTrue(level.getBlockState(pos).isAir() && found == 6, mined + " left " + found + " items");
            level.setBlock(pos.relative(support), AIR, QUIET);
        }
        clear(helper);
        helper.succeed();
    }

    private static List<ItemStack> drops(ServerLevel level, BlockPos pos, BlockState state, ItemStack tool) {
        return state.getDrops(new LootParams.Builder(level).withParameter(LootContextParams.TOOL, tool)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos)));
    }

    @GameTest(template = "flat_platform")
    public static void wallFormsLeaveEveryOldStateAsItWas(GameTestHelper helper) {
        int old = 0, litter = 0;
        for (var holder : LayeredSlopesMod.BLOCKS.getEntries()) {
            Block block = holder.get();
            String name = holder.getId().toString();
            Set<String> properties = block.getStateDefinition().getProperties().stream()
                    .map(Property::getName).collect(Collectors.toSet());
            if (block instanceof LayeredSideBlock) {
                helper.assertTrue(properties.equals(Set.of("layers", "support")), name + " has " + properties);
                for (String support : List.of("north", "south", "west", "east")) {
                    for (int layers = 1; layers <= 16; layers++) {
                        BlockState read = read(name, layers, "support", support);
                        helper.assertTrue(read.is(block) && read.getValue(LayeredSideBlock.LAYERS) == layers
                                && read.getValue(LayeredSideBlock.SUPPORT).getSerializedName().equals(support), name + " read as " + read);
                    }
                }
                continue;
            }
            if (block instanceof LeafLitterBlock leaf) {
                litter++;
                helper.assertTrue(LayeredMaterials.sideOf(leaf).isEmpty()
                        && LayeredMaterials.fullBlockOf(leaf).isEmpty(), name + " has an unintended wall/full form");
            } else {
                old++;
            }
            String extra = block == LayeredSlopesMod.LAYERED_GRASS.get() ? "snowy" : block instanceof LayeredSnowBlock ? "migrated" : null;
            helper.assertTrue(properties.equals(extra == null ? Set.of("layers", "anchor") : Set.of("layers", "anchor", extra))
                    && block.getStateDefinition().getPossibleStates().size() == (extra == null ? 32 : 64), name + " has " + properties);
            for (Anchor anchor : Anchor.values()) {
                for (int layers = 1; layers <= 16; layers++) {
                    BlockState read = read(name, layers, "anchor", anchor.isCeiling() ? "ceiling" : "floor");
                    helper.assertTrue(read.is(block) && read.getValue(LayeredBlock.LAYERS) == layers
                            && read.getValue(LayeredBlock.ANCHOR) == anchor, name + " read as " + read);
                }
            }
        }
        helper.assertTrue(old == 74, "expected the 74 materials of before, found " + old);
        helper.assertTrue(litter == 10, "expected ten layer-only species, found " + litter);
        helper.succeed();
    }

    /** A block state as chunks and structures have it on disk, spelled out. */
    private static BlockState read(String name, int layers, String property, String value) {
        CompoundTag properties = new CompoundTag();
        properties.putString("layers", Integer.toString(layers));
        properties.putString(property, value);
        CompoundTag saved = new CompoundTag();
        saved.putString("Name", name);
        saved.put("Properties", properties);
        BlockState state = BlockState.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
        if (!BlockState.CODEC.encodeStart(NbtOps.INSTANCE, state).getOrThrow().toString().contains(property + ":\"" + value + "\"")) {
            throw new IllegalStateException(state + " is written differently than it was read");
        }
        return state;
    }

    @GameTest(template = "flat_platform")
    public static void wallLayersTurnWithTheirWall(GameTestHelper helper) {
        for (LayeredBlock material : materials()) {
            for (Direction support : Direction.Plane.HORIZONTAL) {
                BlockState state = wall(material, support, 5);
                helper.assertTrue(state.rotate(Rotation.CLOCKWISE_90) == wall(material, support.getClockWise(), 5)
                        && state.rotate(Rotation.CLOCKWISE_180) == wall(material, support.getOpposite(), 5)
                        && state.rotate(Rotation.COUNTERCLOCKWISE_90) == wall(material, support.getCounterClockWise(), 5),
                        state + " turned wrong");
                boolean northSouth = support.getAxis() == Direction.Axis.Z;
                // The game's names: LEFT_RIGHT swaps north and south, FRONT_BACK east and west.
                helper.assertTrue(state.mirror(Mirror.LEFT_RIGHT) == wall(material, northSouth ? support.getOpposite() : support, 5)
                        && state.mirror(Mirror.FRONT_BACK) == wall(material, northSouth ? support : support.getOpposite(), 5),
                        state + " mirrored wrong");
            }
        }
        helper.succeed();
    }

    // ---- Next to slopes, and slime ----

    /** Floor and ceiling layers keep the slope they'd have beside air, or beside a full block at sixteen layers. */
    @GameTest(template = "flat_platform")
    public static void wallLayersDoNotBendTheSlopesBesideThem(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = center(helper);
        clear(helper);
        LayeredBlock dirt = LayeredSlopesMod.LAYERED_DIRT.get();
        for (LayeredBlock material : new LayeredBlock[] {dirt, LayeredSlopesMod.LAYERED_SNOW_BLOCK.get()}) {
            for (Anchor anchor : Anchor.values()) {
                BlockState slope = flat(material, anchor, 8);
                level.setBlock(pos, slope, QUIET);
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    BlockPos beside = pos.relative(side);
                    // One real slope on the other side, so there is something to bend.
                    BlockPos across = pos.relative(side.getOpposite());
                    level.setBlock(across, flat(material, anchor, 12), QUIET);
                    var besideAir = material.resolvedCorners(slope, level, pos);
                    level.setBlock(beside, STONE, QUIET);
                    var besideStone = material.resolvedCorners(slope, level, pos);
                    helper.assertTrue(!besideAir.equals(besideStone), "control: stone and air beside a slope differ");
                    for (Direction support : Direction.Plane.HORIZONTAL) {
                        for (int layers = 1; layers <= 16; layers++) {
                            level.setBlock(beside, wall(dirt, support, layers), QUIET);
                            var corners = material.resolvedCorners(slope, level, pos);
                            helper.assertTrue(corners.equals(layers == 16 ? besideStone : besideAir),
                                    slope + " beside " + level.getBlockState(beside) + " has corners " + corners);
                        }
                    }
                    level.setBlock(beside, AIR, QUIET);
                    level.setBlock(across, AIR, QUIET);
                }
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** The top of slime on a wall has a whole block of slime under it, however thin the layers are. */
    @GameTest(template = "flat_platform")
    public static void theTopEdgeOfSlimeOnAWallBouncesLikeABlock(GameTestHelper helper) {
        LayeredBlock slime = LayeredSlopesMod.LAYERED_SLIME_BLOCK.get();
        LayeredBlock dirt = LayeredSlopesMod.LAYERED_DIRT.get();
        for (Direction support : Direction.Plane.HORIZONTAL) {
            for (int layers : THICKNESSES) {
                Pig control = LayeredSlimeGameTests.land(helper, wall(dirt, support, layers), false);
                helper.assertTrue(control.getDeltaMovement().y == 0 && control.getHealth() < control.getMaxHealth(),
                        "control: dirt on a wall doesn't bounce or soften");
                control.discard();
                Pig pig = LayeredSlimeGameTests.land(helper, wall(slime, support, layers), false);
                helper.assertTrue(Math.abs(pig.getDeltaMovement().y - 1) < 1.0e-4 && pig.getHealth() == pig.getMaxHealth(),
                        "the edge of " + wall(slime, support, layers) + " bounced at " + pig.getDeltaMovement().y);
                pig.discard();
                Pig sneaking = LayeredSlimeGameTests.land(helper, wall(slime, support, layers), true);
                helper.assertTrue(sneaking.getDeltaMovement().y == 0, "slime on a wall must not bounce a sneaking animal");
                sneaking.discard();
            }
        }
        clear(helper);
        helper.succeed();
    }

    // ---- Moving layers between floor, ceiling and wall ----

    @GameTest(template = "flat_platform")
    public static void layersMoveBetweenFloorAndWallAndNoneIsLost(GameTestHelper helper) {
        for (LayeredBlock material : materials()) {
            movesBetweenFloorAndWalls(helper, material);
            lastLayerCantHoldUpItsOwnTargetOnAWall(helper, material);
        }
        helper.succeed();
    }

    /** Sixteen layers of a floor stack onto a wall and back, one by one. */
    public static void movesBetweenFloorAndWalls(GameTestHelper helper, LayeredBlock material) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = center(helper);
        for (Direction support : Direction.Plane.HORIZONTAL) {
            clear(helper);
            BlockPos floor = pos.relative(support.getOpposite());
            level.setBlock(floor.below(), STONE, QUIET);
            level.setBlock(pos.relative(support), STONE, QUIET);
            level.setBlock(floor, flat(material, Anchor.FLOOR, 16), QUIET);
            for (int moved = 1; moved <= 16; moved++) {
                helper.assertTrue(LayeredCells.canMoveLayer(level, floor, pos, material, support)
                        && LayeredCells.moveLayer(level, floor, pos, material, support), "layer " + moved + " stayed on the floor");
                expect(helper, "after " + moved + " to the " + support + " wall", floor,
                        moved == 16 ? AIR : flat(material, Anchor.FLOOR, 16 - moved), pos, wall(material, support, moved));
            }
            for (int back = 1; back <= 16; back++) {
                helper.assertTrue(LayeredCells.moveLayer(level, pos, floor, material, Anchor.FLOOR), "layer " + back + " stayed on the wall");
                expect(helper, "after " + back + " back from the " + support + " wall", floor, flat(material, Anchor.FLOOR, back),
                        pos, back == 16 ? AIR : wall(material, support, 16 - back));
            }
        }
        clear(helper);
    }

    /** The layer that leaves may be what the target rests on, hangs from or sticks to. Then it stays. */
    public static void lastLayerCantHoldUpItsOwnTargetOnAWall(GameTestHelper helper, LayeredBlock material) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = center(helper);
        for (Direction support : Direction.Plane.HORIZONTAL) {
            // From a wall to the floor stack or the ceiling stack that only it holds.
            for (Anchor anchor : Anchor.values()) {
                BlockPos holder = anchor.isCeiling() ? pos.above() : pos.below();
                for (BlockState target : new BlockState[] {AIR, flat(material, anchor, 3)}) {
                    clear(helper);
                    level.setBlock(holder.relative(support), STONE, QUIET);
                    level.setBlock(holder, wall(material, support, 1), QUIET);
                    level.setBlock(pos, target, QUIET);
                    helper.assertTrue(LayeredCells.canAddLayer(level, pos, material, anchor), "control: with the wall layer there it fits");
                    staysPut(helper, holder, pos, material, support(anchor));
                    // With a second layer something is left to rest on.
                    level.setBlock(holder, wall(material, support, 2), QUIET);
                    helper.assertTrue(LayeredCells.moveLayer(level, holder, pos, material, anchor), "one of two layers should move");
                    expect(helper, "one of two", holder, wall(material, support, 1), pos,
                            flat(material, anchor, target.isAir() ? 1 : 4));
                }
            }
            // From the floor stack or full block that is itself the wall.
            BlockPos wallPos = pos.relative(support);
            BlockState full = LayeredMaterials.fullBlockOf(material).orElseThrow().defaultBlockState();
            for (BlockState source : new BlockState[] {flat(material, Anchor.FLOOR, 16), full, flat(material, Anchor.FLOOR, 1)}) {
                clear(helper);
                level.setBlock(wallPos.below(), STONE, QUIET);
                level.setBlock(wallPos, source, QUIET);
                // No first layer: what is left is no solid wall. A stack that is there holds on to anything but nothing.
                staysPut(helper, wallPos, pos, material, support);
                level.setBlock(pos, wall(material, support, 3), QUIET);
                if (source == flat(material, Anchor.FLOOR, 1)) {
                    staysPut(helper, wallPos, pos, material, support);
                } else {
                    helper.assertTrue(LayeredCells.moveLayer(level, wallPos, pos, material, support), source + " should give a layer");
                    expect(helper, "from the wall itself", wallPos, flat(material, Anchor.FLOOR, 15), pos, wall(material, support, 4));
                }
            }
        }
        clear(helper);
    }

    private static Direction support(Anchor anchor) {
        return anchor.isCeiling() ? Direction.UP : Direction.DOWN;
    }

    private static void staysPut(GameTestHelper helper, BlockPos from, BlockPos to, LayeredBlock material, Direction support) {
        ServerLevel level = helper.getLevel();
        BlockState source = level.getBlockState(from);
        BlockState target = level.getBlockState(to);
        helper.assertFalse(LayeredCells.canMoveLayer(level, from, to, material, support)
                || LayeredCells.moveLayer(level, from, to, material, support), "moved the layer that held up " + target + ": " + source);
        expect(helper, "a refused move", from, source, to, target);
    }

    private static void expect(GameTestHelper helper, String when, BlockPos one, BlockState wantedOne, BlockPos two, BlockState wantedTwo) {
        ServerLevel level = helper.getLevel();
        helper.assertTrue(level.getBlockState(one) == wantedOne && level.getBlockState(two) == wantedTwo,
                when + ": " + level.getBlockState(one) + " and " + level.getBlockState(two) + ", expected " + wantedOne + " and " + wantedTwo);
    }
}
