package io.github.brooswitminecraft.layeredslopes;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Layered slime on a real server: a real animal lands and slides on it, and no layer is lost. */
@GameTestHolder(LayeredSlopesMod.MODID)
@PrefixGameTestTemplate(false)
public final class LayeredSlimeGameTests {
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final int[] THICKNESSES = {1, 4, 8, 16};

    private LayeredSlimeGameTests() {}

    private static BlockState slime(Anchor anchor, int layers) {
        return LayeredSlopesMod.LAYERED_SLIME_BLOCK.get().defaultBlockState()
                .setValue(LayeredBlock.ANCHOR, anchor).setValue(LayeredBlock.LAYERS, layers);
    }

    @GameTest(template = "flat_platform")
    public static void slimeLayersBounceSlideAndSlowLikeSlime(GameTestHelper helper) {
        BlockState vanilla = Blocks.SLIME_BLOCK.defaultBlockState();
        Pig onVanilla = land(helper, vanilla, false);
        double bounce = onVanilla.getDeltaMovement().y;
        helper.assertTrue(near(bounce, 1) && onVanilla.getHealth() == onVanilla.getMaxHealth(),
                "control: vanilla slime returns the full speed and no damage, got " + bounce);
        double slide = slide(onVanilla, 0);
        onVanilla.discard();

        // The floor under the test is packed ice, so a layer that lets the block below through shows.
        Pig onDirt = land(helper, LayeredSlopesMod.LAYERED_DIRT.get().defaultBlockState(), false);
        helper.assertTrue(onDirt.getDeltaMovement().y == 0 && slide(onDirt, 0) > slide + 0.005,
                "control: one layer of dirt doesn't bounce, and the ice under it is what an animal slides on");
        onDirt.discard();

        for (Anchor anchor : Anchor.values()) {
            for (int layers : THICKNESSES) {
                BlockState state = slime(anchor, layers);
                Pig pig = land(helper, state, false);
                double share = LayerMath.slimeBounce(layers);
                helper.assertTrue(near(pig.getDeltaMovement().y, share * bounce),
                        state + " should bounce at " + share * bounce + ", got " + pig.getDeltaMovement().y);
                // Eight blocks of falling cost five health on an ordinary block.
                double hurt = Math.ceil(5 * LayerMath.slimeFallDamage(layers));
                helper.assertTrue(near(pig.getMaxHealth() - pig.getHealth(), hurt),
                        state + " should cost " + hurt + " health, cost " + (pig.getMaxHealth() - pig.getHealth()));
                double slid = slide(pig, 0);
                helper.assertTrue(near(slid, slide), state + " should slide like vanilla slime (" + slide + "), got " + slid);
                pig.discard();

                Pig walker = land(helper, state, false);
                double walked = slide(walker, -0.05);
                double slowed = slide * (0.4 + 0.05 * share * 0.2);
                helper.assertTrue(near(walked, slowed), state + " should slow a step to " + slowed + ", got " + walked);
                walker.discard();

                Pig sneaking = land(helper, state, true);
                helper.assertTrue(sneaking.getDeltaMovement().y == 0
                        && near(sneaking.getMaxHealth() - sneaking.getHealth(), 5), state + " must not bounce or soften while sneaking");
                sneaking.discard();
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** Drops a pig from eight blocks at one block a tick onto a three by three patch of {@code surface}. */
    static Pig land(GameTestHelper helper, BlockState surface, boolean sneaking) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(1, 2, 1));
        for (BlockPos cell : BlockPos.betweenClosed(pos.offset(-1, 0, -1), pos.offset(1, 0, 1))) {
            level.setBlock(cell.below(), Blocks.PACKED_ICE.defaultBlockState(), QUIET);
            level.setBlock(cell, surface, QUIET);
        }
        double top = pos.getY() + surface.getCollisionShape(level, pos).bounds().maxY;
        Pig pig = EntityType.PIG.create(level);
        pig.moveTo(pos.getX() + 0.5, top + 0.5, pos.getZ() + 0.5, 0, 0);
        level.addFreshEntity(pig);
        pig.setShiftKeyDown(sneaking);
        pig.fallDistance = 8;
        Vec3 falling = new Vec3(0, -1, 0);
        pig.setDeltaMovement(falling);
        pig.move(MoverType.SELF, falling);
        helper.assertTrue(pig.onGround() && near(pig.getY(), top), "the pig should stand on " + surface + ", is at " + pig.position());
        return pig;
    }

    /** Sideways speed left of a tenth of a block a tick after one tick of ordinary movement. */
    private static double slide(Pig pig, double vertical) {
        pig.setDeltaMovement(0.1, vertical, 0);
        pig.travel(Vec3.ZERO);
        return pig.getDeltaMovement().x;
    }

    /** An item is small enough to stay inside the cell of the ceiling layer that it hits from below. */
    @GameTest(template = "flat_platform")
    public static void slimeCeilingsStopWhatHitsThemFromBelow(GameTestHelper helper) {
        BlockState dirt = LayeredSlopesMod.LAYERED_DIRT.get().defaultBlockState();
        for (int layers : new int[] {1, 4, 8}) {
            BlockState ceiling = slime(Anchor.CEILING, layers);
            Vec3 stopped = hit(helper, dirt.setValue(LayeredBlock.ANCHOR, Anchor.CEILING).setValue(LayeredBlock.LAYERS, layers), true);
            helper.assertTrue(stopped.y == 0 && stopped.x > 0, "control: a dirt ceiling stops the item, got " + stopped);
            Vec3 bumped = hit(helper, ceiling, true);
            helper.assertTrue(bumped.equals(stopped), ceiling + " should stop the item like dirt (" + stopped + "), got " + bumped);

            for (Anchor anchor : Anchor.values()) {
                double bounce = hit(helper, slime(anchor, layers), false).y;
                double expected = 0.2 * 0.8 * LayerMath.slimeBounce(layers);
                helper.assertTrue(near(bounce, expected), "control: an item landing on " + slime(anchor, layers)
                        + " should bounce at " + expected + ", got " + bounce);
            }
        }
        clear(helper);
        helper.succeed();
    }

    /** Moves an item at a fifth of a block a tick against the bottom or the top of {@code surface}. */
    private static Vec3 hit(GameTestHelper helper, BlockState surface, boolean fromBelow) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(1, 2, 1));
        level.setBlock(pos, surface, QUIET);
        var shape = surface.getCollisionShape(level, pos).bounds();
        ItemEntity item = new ItemEntity(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, new ItemStack(Items.STICK));
        double stop = pos.getY() + (fromBelow ? shape.minY - item.getBbHeight() : shape.maxY);
        double away = fromBelow ? -0.1 : 0.1;
        item.setPos(item.getX(), stop + away, item.getZ());
        Vec3 movement = new Vec3(0.01, fromBelow ? 0.2 : -0.2, 0);
        item.setDeltaMovement(movement);
        item.move(MoverType.SELF, movement);
        helper.assertTrue(near(item.getY(), stop) && item.onGround() != fromBelow, "the item should stop at " + surface + ", is at " + item.position());
        if (fromBelow) {
            helper.assertTrue(BlockPos.containing(item.position().subtract(0, 0.2, 0)).equals(pos), "the item should still be in the ceiling layer's cell");
        }
        return item.getDeltaMovement();
    }

    @GameTest(template = "flat_platform")
    public static void slimeLayersKeepTheirCountAndLeaveOtherBlocksAlone(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(1, 2, 1));
        LayeredBlock slime = LayeredSlopesMod.LAYERED_SLIME_BLOCK.get();
        // A flat-height assertion requires a flat neighborhood when slopes are
        // enabled too. The old test queried an unplaced state beside air, so
        // the actual slope correctly tapered and failed the flat assertion.
        // Preserve the real fixture and populate identical neighbors for each
        // tested anchor/thickness; the subsequent support/settling checks must
        // still begin with exactly the original cells.
        BlockState[][] original = new BlockState[3][3];
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                original[dx + 1][dz + 1] = level.getBlockState(pos.offset(dx, 0, dz));
            }
        }
        for (Anchor anchor : Anchor.values()) {
            for (int layers = LayerMath.MIN_LAYERS; layers <= LayerMath.MAX_LAYERS; layers++) {
                BlockState state = slime(anchor, layers);
                var drops = state.getDrops(new LootParams.Builder(level));
                helper.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(slime, layers)),
                        state + " should drop its " + layers + " layers, got " + drops);
                // How chunks and structures write a block state to disk.
                var saved = BlockState.CODEC.encodeStart(NbtOps.INSTANCE, state).getOrThrow();
                BlockState loaded = BlockState.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
                helper.assertTrue(loaded == state, state + " came back from disk as " + loaded);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        level.setBlock(pos.offset(dx, 0, dz), state, QUIET);
                    }
                }
                var shape = level.getBlockState(pos).getCollisionShape(level, pos).bounds();
                helper.assertTrue(near(shape.minY * 16, LayerMath.minY(anchor.isCeiling(), layers))
                        && near(shape.maxY * 16, LayerMath.maxY(anchor.isCeiling(), layers)), state + " has shape " + shape);
            }
        }

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(pos.offset(dx, 0, dz), original[dx + 1][dz + 1], QUIET);
            }
        }

        // Support below goes away under a floor stack: it hangs from the block above, layers unchanged.
        BlockPos below = pos.below();
        level.setBlock(below, AIR, QUIET);
        level.setBlock(pos.above(), Blocks.STONE.defaultBlockState(), QUIET);
        settle(level, pos, slime(Anchor.FLOOR, 5));
        helper.assertTrue(level.getBlockState(pos).equals(slime(Anchor.CEILING, 5)), "should hang: " + level.getBlockState(pos));

        // Nothing above either: it falls onto slime layers and keeps what doesn't fit.
        level.setBlock(pos.above(), AIR, QUIET);
        BlockPos ground = below.below();
        BlockState groundBefore = level.getBlockState(ground);
        level.setBlock(ground, slime(Anchor.FLOOR, 9), QUIET);
        settle(level, pos, slime(Anchor.CEILING, 10));
        helper.assertTrue(level.getBlockState(ground).equals(slime(Anchor.FLOOR, 16))
                && level.getBlockState(below).equals(slime(Anchor.FLOOR, 3)) && level.getBlockState(pos).isAir(),
                "9 and 10 layers should make 16 and 3: " + level.getBlockState(ground) + ", " + level.getBlockState(below));

        // Full blocks it falls on stay what they are, vanilla slime included.
        for (Block block : new Block[] {Blocks.SLIME_BLOCK, Blocks.HONEY_BLOCK, Blocks.MOSS_BLOCK, Blocks.STONE}) {
            level.setBlock(ground, block.defaultBlockState(), QUIET);
            level.setBlock(below, AIR, QUIET);
            settle(level, pos, slime(Anchor.FLOOR, 10));
            helper.assertTrue(level.getBlockState(ground).equals(block.defaultBlockState())
                    && level.getBlockState(below).equals(slime(Anchor.FLOOR, 10)), "falling slime changed " + block);
        }
        level.setBlock(ground, groundBefore, QUIET);
        clear(helper);
        helper.succeed();
    }

    /** What the scheduled block tick does after a neighbor changes, at once. */
    private static void settle(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, QUIET);
        state.tick(level, pos, level.random);
    }

    private static void clear(GameTestHelper helper) {
        for (BlockPos cell : BlockPos.betweenClosed(new BlockPos(0, 1, 0), new BlockPos(2, 3, 2))) {
            helper.getLevel().setBlock(helper.absolutePos(cell), AIR, QUIET);
        }
    }

    private static boolean near(double actual, double expected) {
        return Math.abs(actual - expected) < 1.0e-4;
    }
}
