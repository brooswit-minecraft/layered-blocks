package io.github.brooswitminecraft.layeredslopes.slanted;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.phys.shapes.CollisionContext;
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
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if ((dx == 0 && dz == 0) || (dx == 1 && dz == 0)) continue;
            helper.setBlock(pos.offset(dx, 0, dz), Blocks.AIR.defaultBlockState());
        }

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
        // A normal soul-sand cube looks full but its vanilla collision is 14/16 high.
        // The ramp must meet the visible edge while leaving that sink/slow mechanic alone.
        helper.setBlock(pos.east(), Blocks.SOUL_SAND.defaultBlockState());
        var soulCorners = block.resolvedCorners(placed, helper.getLevel(), absolute);
        helper.assertTrue(soulCorners.ne() == 16 && soulCorners.se() == 16
                && soulCorners.nw() == 0 && soulCorners.sw() == 0,
                "soul sand must join the two east corners, not classify as air: " + soulCorners);
        var soulPos = absolute.east();
        helper.assertTrue(Math.abs(helper.getLevel().getBlockState(soulPos)
                .getCollisionShape(helper.getLevel(), soulPos).max(Direction.Axis.Y) - .875) < 1e-6,
                "vanilla soul sand collision must stay recessed at 14/16");
        double soulTop = placed.getCollisionShape(helper.getLevel(), absolute).max(Direction.Axis.Y);
        helper.assertTrue(enabled ? soulTop > flatTop : Math.abs(soulTop - flatTop) < 1e-6,
                "soul sand must obey the existing slope activation setting");
        helper.setBlock(pos.east(), Blocks.OAK_SLAB.defaultBlockState());
        var slabCorners = block.resolvedCorners(placed, helper.getLevel(), absolute);
        helper.assertTrue(slabCorners.ne() == 0 && slabCorners.se() == 0,
                "a real partial block must still classify as empty: " + slabCorners);
        helper.succeed();
    }

    @GameTest(template = "flat_platform")
    public static void powderSnowMeetsOnlySnowRampAndRetainsVanillaHazard(GameTestHelper helper) {
        BlockPos pos = new BlockPos(1, 1, 1);
        BlockPos absolute = helper.absolutePos(pos);
        LayeredBlock snow = LayeredSlopesMod.LAYERED_SNOW_BLOCK.get();
        LayeredBlock dirt = LayeredSlopesMod.LAYERED_DIRT.get();
        BlockState snowState = snow.defaultBlockState().setValue(LayeredBlock.LAYERS, 8);
        BlockState dirtState = dirt.defaultBlockState().setValue(LayeredBlock.LAYERS, 8);
        for (int dx=-1; dx<=1; dx++) for (int dz=-1; dz<=1; dz++) {
            helper.setBlock(pos.offset(dx, 0, dz), Blocks.AIR.defaultBlockState());
            helper.setBlock(pos.offset(dx,-1,dz), Blocks.STONE.defaultBlockState());
        }
        helper.setBlock(pos, snowState);
        var before = snow.resolvedCorners(snowState, helper.getLevel(), absolute);
        helper.assertTrue(before.ne() == 0 && before.se() == 0, "air control stays at zero corners");
        helper.setBlock(pos.east(), Blocks.POWDER_SNOW.defaultBlockState());
        var joined = snow.resolvedCorners(snowState, helper.getLevel(), absolute);
        helper.assertTrue(joined.ne() == 16 && joined.se() == 16 && joined.nw() == before.nw()
            && joined.sw() == before.sw(), "powder joins snow's east edge only, got " + joined);
        var ramp = SlantedRampShapes.build(io.github.brooswitminecraft.layeredslopes.Anchor.FLOOR, joined, 8);
        helper.assertTrue(ramp.max(Direction.Axis.Y) > .5, "snow's shared profile must be a walkable rising ramp");
        double actualTop = snowState.getCollisionShape(helper.getLevel(), absolute).max(Direction.Axis.Y);
        helper.assertTrue(SlantedSlopesConfig.isEnabled() ? actualTop > .5 : Math.abs(actualTop - .5) < 1e-6,
            "activation remains the sole control over actual snow slope collision, got " + actualTop);

        helper.setBlock(pos.north(), dirtState);
        var mixedSnow = snow.resolvedCorners(snowState, helper.getLevel(), absolute);
        var mixedDirt = dirt.resolvedCorners(dirtState, helper.getLevel(), absolute.north());
        helper.assertTrue(mixedSnow.ne() == mixedDirt.se() && mixedSnow.ne() == 0 && mixedSnow.se() == 16,
            "mixed snow/dirt corner remains shared without raising ordinary dirt: " + mixedSnow + " / " + mixedDirt);
        helper.setBlock(pos.north(), Blocks.AIR.defaultBlockState());
        helper.setBlock(pos, dirtState);
        var dirtOnly = dirt.resolvedCorners(dirtState, helper.getLevel(), absolute);
        helper.assertTrue(dirtOnly.ne() == 0 && dirtOnly.se() == 0, "powder remains non-full for ordinary layers");
        helper.setBlock(pos, snowState);
        BlockState ordinary = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS,4);
        helper.assertTrue(Math.abs(ordinary.getCollisionShape(helper.getLevel(), absolute).max(Direction.Axis.Y) - .375) < 1e-6,
            "vanilla thin snow collision remains 3/8 for four layers");
        var powderPos = absolute.east(); var powder = helper.getLevel().getBlockState(powderPos);
        helper.assertTrue(powder.is(Blocks.POWDER_SNOW) && powder.getCollisionShape(helper.getLevel(), powderPos).isEmpty(),
            "powder snow still has no ordinary collision");
        var zombie = EntityType.ZOMBIE.create(helper.getLevel());
        helper.assertTrue(zombie != null, "test zombie unavailable");
        zombie.setPos(powderPos.getX()+.5, powderPos.getY()+1.1, powderPos.getZ()+.5);
        helper.assertTrue(powder.getCollisionShape(helper.getLevel(),powderPos,CollisionContext.of(zombie)).isEmpty(),
            "ordinary unbooted entity can sink");
        zombie.setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.LEATHER_BOOTS));
        helper.assertTrue(!powder.getCollisionShape(helper.getLevel(),powderPos,CollisionContext.of(zombie)).isEmpty(),
            "leather boots retain vanilla powder walkability");
        zombie.discard();
        // Invoke the real vanilla inside-volume callback on a living entity in the block.
        // GameTest's far-away fixtures do not guarantee a live mob tick (or gravity), so
        // checking the exact flag used by LivingEntity's freezing tick is the deterministic
        // hazard witness, independently of whether GameTest schedules an entity tick.
        var cow = EntityType.COW.create(helper.getLevel());
        helper.assertTrue(cow != null, "test cow unavailable");
        cow.setPos(powderPos.getX()+.5, powderPos.getY()+.1, powderPos.getZ()+.5);
        powder.entityInside(helper.getLevel(), powderPos, cow);
        helper.assertTrue(cow.isInPowderSnow && cow.canFreeze(),
            "vanilla powder's entityInside still sets the freezing condition on an unprotected living entity");
        cow.discard();
        helper.succeed();
    }
}
