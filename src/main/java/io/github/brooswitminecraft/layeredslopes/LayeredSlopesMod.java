package io.github.brooswitminecraft.layeredslopes;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;

import io.github.brooswitminecraft.layeredslopes.slanted.SlantedRampShapes;
import io.github.brooswitminecraft.layeredslopes.slanted.SlantedSlopesConfig;

/**
 * Entry point and registry for the layered block family, extracted from Dynamic Terrain
 * (MINECRAFT-499). Registry names keep the pre-split {@code dynamicterrain} namespace
 * (not {@value #MODID}) so existing saved worlds, data packs and tags that reference e.g.
 * {@code dynamicterrain:layered_dirt} keep resolving unchanged once this mod provides it
 * instead of Dynamic Terrain -- same compatibility convention Courier Craft established
 * for the Dynamic Vehicles split (MINECRAFT-493).
 */
@Mod(LayeredSlopesMod.MODID)
public class LayeredSlopesMod {
    public static final String MODID = "layeredslopes";
    /** Legacy registry namespace preserved for save/data-pack compatibility; see class doc. */
    public static final String LEGACY_NAMESPACE = "dynamicterrain";
    public static final Logger LOGGER = LogUtils.getLogger();

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(LEGACY_NAMESPACE);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(LEGACY_NAMESPACE);

    public static final DeferredBlock<LayeredBlock> LAYERED_DIRT = registerLayered("layered_dirt", Blocks.DIRT);
    public static final DeferredBlock<LayeredBlock> LAYERED_DIRT_PATH = registerLayered("layered_dirt_path", Blocks.DIRT_PATH);
    public static final DeferredBlock<LayeredBlock> LAYERED_SAND = registerLayered("layered_sand", Blocks.SAND);
    public static final DeferredBlock<LayeredBlock> LAYERED_GRAVEL = registerLayered("layered_gravel", Blocks.GRAVEL);

    public static final DeferredBlock<LayeredBlock> LAYERED_STONE = registerLayered("layered_stone", Blocks.STONE);
    public static final DeferredBlock<LayeredBlock> LAYERED_COBBLESTONE = registerLayered("layered_cobblestone", Blocks.COBBLESTONE);
    public static final DeferredBlock<LayeredBlock> LAYERED_SMOOTH_STONE = registerLayered("layered_smooth_stone", Blocks.SMOOTH_STONE);
    public static final DeferredBlock<LayeredBlock> LAYERED_DEEPSLATE = registerLayered("layered_deepslate", Blocks.DEEPSLATE);
    public static final DeferredBlock<LayeredBlock> LAYERED_COBBLED_DEEPSLATE = registerLayered("layered_cobbled_deepslate", Blocks.COBBLED_DEEPSLATE);
    public static final DeferredBlock<LayeredBlock> LAYERED_TERRACOTTA = registerLayered("layered_terracotta", Blocks.TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_RED_TERRACOTTA = registerLayered("layered_red_terracotta", Blocks.RED_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_ORANGE_TERRACOTTA = registerLayered("layered_orange_terracotta", Blocks.ORANGE_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_YELLOW_TERRACOTTA = registerLayered("layered_yellow_terracotta", Blocks.YELLOW_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_BROWN_TERRACOTTA = registerLayered("layered_brown_terracotta", Blocks.BROWN_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_WHITE_TERRACOTTA = registerLayered("layered_white_terracotta", Blocks.WHITE_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_LIGHT_GRAY_TERRACOTTA = registerLayered("layered_light_gray_terracotta", Blocks.LIGHT_GRAY_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_MAGENTA_TERRACOTTA = registerLayered("layered_magenta_terracotta", Blocks.MAGENTA_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_LIGHT_BLUE_TERRACOTTA = registerLayered("layered_light_blue_terracotta", Blocks.LIGHT_BLUE_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_LIME_TERRACOTTA = registerLayered("layered_lime_terracotta", Blocks.LIME_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_PINK_TERRACOTTA = registerLayered("layered_pink_terracotta", Blocks.PINK_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_GRAY_TERRACOTTA = registerLayered("layered_gray_terracotta", Blocks.GRAY_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_CYAN_TERRACOTTA = registerLayered("layered_cyan_terracotta", Blocks.CYAN_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_PURPLE_TERRACOTTA = registerLayered("layered_purple_terracotta", Blocks.PURPLE_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_BLUE_TERRACOTTA = registerLayered("layered_blue_terracotta", Blocks.BLUE_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_GREEN_TERRACOTTA = registerLayered("layered_green_terracotta", Blocks.GREEN_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_BLACK_TERRACOTTA = registerLayered("layered_black_terracotta", Blocks.BLACK_TERRACOTTA);
    public static final DeferredBlock<LayeredBlock> LAYERED_RED_SAND = registerLayered("layered_red_sand", Blocks.RED_SAND);
    public static final DeferredBlock<LayeredBlock> LAYERED_ICE = registerLayered("layered_ice", Blocks.ICE);
    public static final DeferredBlock<LayeredBlock> LAYERED_PACKED_ICE = registerLayered("layered_packed_ice", Blocks.PACKED_ICE);
    public static final DeferredBlock<LayeredBlock> LAYERED_SNOW_BLOCK = registerLayeredSnow("layered_snow_block", Blocks.SNOW_BLOCK);
    public static final DeferredBlock<LayeredBlock> LAYERED_COARSE_DIRT = registerLayered("layered_coarse_dirt", Blocks.COARSE_DIRT);
    public static final DeferredBlock<LayeredBlock> LAYERED_PODZOL = registerLayered("layered_podzol", Blocks.PODZOL);
    public static final DeferredBlock<LayeredBlock> LAYERED_MYCELIUM = registerLayered("layered_mycelium", Blocks.MYCELIUM);
    public static final DeferredBlock<LayeredBlock> LAYERED_MUD = registerLayered("layered_mud", Blocks.MUD);
    public static final DeferredBlock<LayeredBlock> LAYERED_CLAY = registerLayered("layered_clay", Blocks.CLAY);
    public static final DeferredBlock<LayeredBlock> LAYERED_SANDSTONE = registerLayered("layered_sandstone", Blocks.SANDSTONE);
    public static final DeferredBlock<LayeredBlock> LAYERED_RED_SANDSTONE = registerLayered("layered_red_sandstone", Blocks.RED_SANDSTONE);
    public static final DeferredBlock<LayeredBlock> LAYERED_TUFF = registerLayered("layered_tuff", Blocks.TUFF);
    public static final DeferredBlock<LayeredBlock> LAYERED_ANDESITE = registerLayered("layered_andesite", Blocks.ANDESITE);
    public static final DeferredBlock<LayeredBlock> LAYERED_GRANITE = registerLayered("layered_granite", Blocks.GRANITE);
    public static final DeferredBlock<LayeredBlock> LAYERED_DIORITE = registerLayered("layered_diorite", Blocks.DIORITE);
    public static final DeferredBlock<LayeredBlock> LAYERED_NETHERRACK = registerLayered("layered_netherrack", Blocks.NETHERRACK);
    public static final DeferredBlock<LayeredBlock> LAYERED_BLACKSTONE = registerLayered("layered_blackstone", Blocks.BLACKSTONE);

    public static final DeferredBlock<LayeredBlock> LAYERED_END_STONE = registerLayered("layered_end_stone", Blocks.END_STONE);

    /**
     * MINECRAFT-633: natural and weathered full-block materials, including blocks that
     * appear on generated structures. Every entry below uses the same {@link #registerLayered}
     * path as everything above it -- {@code Properties.ofFullCopy} carries over the vanilla
     * base's hardness/resistance/sound/light/speed-factor properties, so e.g. {@code
     * LAYERED_SOUL_SAND} still slows movement and {@code LAYERED_CRYING_OBSIDIAN} still emits
     * light. Two intentional, documented differences from vanilla, true of every material here
     * (not something newly introduced for these): (1) {@link LayeredBlock#getDrops} always
     * drops the block itself regardless of the tool used, so {@code LAYERED_OBSIDIAN}/{@code
     * LAYERED_CRYING_OBSIDIAN} do not enforce vanilla's diamond-pickaxe-to-drop requirement --
     * true of every other tool-gated material already in this registry, not an obsidian-only
     * gap; (2) {@code Properties} carries no behavioral overrides, so {@code
     * LAYERED_MAGMA_BLOCK} does NOT replicate vanilla Magma Block's fire-damage-on-stand
     * entity-inside behavior -- deliberately left out (a layered terrain/decoration block
     * silently hurting anyone who steps on a partial stack is not a feature), not an oversight.
     */
    public static final DeferredBlock<LayeredBlock> LAYERED_SCULK = BLOCKS.registerBlock("layered_sculk",
            LayeredSculkBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.SCULK).noOcclusion());
    public static final DeferredBlock<LayeredBlock> LAYERED_WARPED_NYLIUM = BLOCKS.registerBlock("layered_warped_nylium",
            LayeredNyliumBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.WARPED_NYLIUM).noOcclusion().randomTicks());
    public static final DeferredBlock<LayeredBlock> LAYERED_CRIMSON_NYLIUM = BLOCKS.registerBlock("layered_crimson_nylium",
            LayeredNyliumBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.CRIMSON_NYLIUM).noOcclusion().randomTicks());
    public static final DeferredBlock<LayeredBlock> LAYERED_GLOWSTONE = BLOCKS.registerBlock("layered_glowstone",
            LayeredGlowstoneBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.GLOWSTONE).noOcclusion().lightLevel(LayeredGlowstoneBlock::emission));
    public static final DeferredBlock<LayeredBlock> LAYERED_BEDROCK = BLOCKS.registerBlock("layered_bedrock",
            LayeredBedrockBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.BEDROCK).noOcclusion());
    public static final DeferredBlock<LayeredBlock> LAYERED_MOSS_BLOCK = registerLayered("layered_moss_block", Blocks.MOSS_BLOCK);
    public static final DeferredBlock<LayeredBlock> LAYERED_CALCITE = registerLayered("layered_calcite", Blocks.CALCITE);
    public static final DeferredBlock<LayeredBlock> LAYERED_DRIPSTONE_BLOCK = registerLayered("layered_dripstone_block", Blocks.DRIPSTONE_BLOCK);
    public static final DeferredBlock<LayeredBlock> LAYERED_BASALT = registerLayered("layered_basalt", Blocks.BASALT);
    public static final DeferredBlock<LayeredBlock> LAYERED_SMOOTH_BASALT = registerLayered("layered_smooth_basalt", Blocks.SMOOTH_BASALT);
    public static final DeferredBlock<LayeredBlock> LAYERED_SOUL_SAND = registerLayered("layered_soul_sand", Blocks.SOUL_SAND);
    public static final DeferredBlock<LayeredBlock> LAYERED_SOUL_SOIL = registerLayered("layered_soul_soil", Blocks.SOUL_SOIL);
    public static final DeferredBlock<LayeredBlock> LAYERED_OBSIDIAN = registerLayered("layered_obsidian", Blocks.OBSIDIAN);
    public static final DeferredBlock<LayeredBlock> LAYERED_CRYING_OBSIDIAN = registerLayered("layered_crying_obsidian", Blocks.CRYING_OBSIDIAN);
    public static final DeferredBlock<LayeredBlock> LAYERED_MAGMA_BLOCK = registerLayered("layered_magma_block", Blocks.MAGMA_BLOCK);
    public static final DeferredBlock<LayeredBlock> LAYERED_STONE_BRICKS = registerLayered("layered_stone_bricks", Blocks.STONE_BRICKS);
    public static final DeferredBlock<LayeredBlock> LAYERED_CRACKED_STONE_BRICKS = registerLayered("layered_cracked_stone_bricks", Blocks.CRACKED_STONE_BRICKS);
    public static final DeferredBlock<LayeredBlock> LAYERED_MOSSY_STONE_BRICKS = registerLayered("layered_mossy_stone_bricks", Blocks.MOSSY_STONE_BRICKS);
    public static final DeferredBlock<LayeredBlock> LAYERED_MOSSY_COBBLESTONE = registerLayered("layered_mossy_cobblestone", Blocks.MOSSY_COBBLESTONE);
    public static final DeferredBlock<LayeredBlock> LAYERED_DEEPSLATE_BRICKS = registerLayered("layered_deepslate_bricks", Blocks.DEEPSLATE_BRICKS);
    public static final DeferredBlock<LayeredBlock> LAYERED_CRACKED_DEEPSLATE_BRICKS = registerLayered("layered_cracked_deepslate_bricks", Blocks.CRACKED_DEEPSLATE_BRICKS);
    public static final DeferredBlock<LayeredBlock> LAYERED_DEEPSLATE_TILES = registerLayered("layered_deepslate_tiles", Blocks.DEEPSLATE_TILES);
    public static final DeferredBlock<LayeredBlock> LAYERED_CRACKED_DEEPSLATE_TILES = registerLayered("layered_cracked_deepslate_tiles", Blocks.CRACKED_DEEPSLATE_TILES);
    public static final DeferredBlock<LayeredBlock> LAYERED_NETHER_BRICKS = registerLayered("layered_nether_bricks", Blocks.NETHER_BRICKS);
    public static final DeferredBlock<LayeredBlock> LAYERED_RED_NETHER_BRICKS = registerLayered("layered_red_nether_bricks", Blocks.RED_NETHER_BRICKS);
    public static final DeferredBlock<LayeredBlock> LAYERED_CRACKED_NETHER_BRICKS = registerLayered("layered_cracked_nether_bricks", Blocks.CRACKED_NETHER_BRICKS);
    public static final DeferredBlock<LayeredBlock> LAYERED_POLISHED_BLACKSTONE_BRICKS = registerLayered("layered_polished_blackstone_bricks", Blocks.POLISHED_BLACKSTONE_BRICKS);
    public static final DeferredBlock<LayeredBlock> LAYERED_CRACKED_POLISHED_BLACKSTONE_BRICKS = registerLayered("layered_cracked_polished_blackstone_bricks", Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS);

    public static final DeferredBlock<LayeredBlock> LAYERED_GRASS = BLOCKS.registerBlock("layered_grass",
            LayeredGrassBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.GRASS_BLOCK).noOcclusion());
    public static final DeferredBlock<LayeredSlimeBlock> LAYERED_SLIME_BLOCK = BLOCKS.registerBlock("layered_slime_block",
            LayeredSlimeBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.SLIME_BLOCK).noOcclusion());


    // Leaf litter exists only as its own pile, never as a living leaf full-block conversion.
    public static final DeferredBlock<LeafLitterBlock> LAYERED_OAK_LEAF_LITTER = registerLeafLitter("layered_oak_leaf_litter");
    public static final DeferredBlock<LeafLitterBlock> LAYERED_SPRUCE_LEAF_LITTER = registerLeafLitter("layered_spruce_leaf_litter");
    public static final DeferredBlock<LeafLitterBlock> LAYERED_BIRCH_LEAF_LITTER = registerLeafLitter("layered_birch_leaf_litter");
    public static final DeferredBlock<LeafLitterBlock> LAYERED_JUNGLE_LEAF_LITTER = registerLeafLitter("layered_jungle_leaf_litter");
    public static final DeferredBlock<LeafLitterBlock> LAYERED_ACACIA_LEAF_LITTER = registerLeafLitter("layered_acacia_leaf_litter");
    public static final DeferredBlock<LeafLitterBlock> LAYERED_DARK_OAK_LEAF_LITTER = registerLeafLitter("layered_dark_oak_leaf_litter");
    public static final DeferredBlock<LeafLitterBlock> LAYERED_MANGROVE_LEAF_LITTER = registerLeafLitter("layered_mangrove_leaf_litter");
    public static final DeferredBlock<LeafLitterBlock> LAYERED_CHERRY_LEAF_LITTER = registerLeafLitter("layered_cherry_leaf_litter");
    public static final DeferredBlock<LeafLitterBlock> LAYERED_AZALEA_LEAF_LITTER = registerLeafLitter("layered_azalea_leaf_litter");
    public static final DeferredBlock<LeafLitterBlock> LAYERED_FLOWERING_AZALEA_LEAF_LITTER = registerLeafLitter("layered_flowering_azalea_leaf_litter");

    // The same materials on walls. No items: see LayeredSideBlock.
    public static final DeferredBlock<LayeredSideBlock> LAYERED_DIRT_SIDE = registerSide("layered_dirt_side",
            LayeredSideBlock::new, LAYERED_DIRT, BlockBehaviour.Properties.ofFullCopy(Blocks.DIRT));
    public static final DeferredBlock<LayeredSideBlock> LAYERED_GLOWSTONE_SIDE = registerSide("layered_glowstone_side",
            LayeredSideBlock::new, LAYERED_GLOWSTONE,
            BlockBehaviour.Properties.ofFullCopy(Blocks.GLOWSTONE).lightLevel(LayeredGlowstoneBlock::emission));
    public static final DeferredBlock<LayeredSlimeSideBlock> LAYERED_SLIME_BLOCK_SIDE = registerSide("layered_slime_block_side",
            LayeredSlimeSideBlock::new, LAYERED_SLIME_BLOCK, BlockBehaviour.Properties.ofFullCopy(Blocks.SLIME_BLOCK));

    private static final List<DeferredItem<BlockItem>> LAYERED_ITEMS = List.of(
            ITEMS.registerSimpleBlockItem(LAYERED_DIRT),
            ITEMS.registerSimpleBlockItem(LAYERED_DIRT_PATH),
            ITEMS.registerSimpleBlockItem(LAYERED_GRASS),
            ITEMS.registerSimpleBlockItem(LAYERED_STONE),
            ITEMS.registerSimpleBlockItem(LAYERED_COBBLESTONE),
            ITEMS.registerSimpleBlockItem(LAYERED_SMOOTH_STONE),
            ITEMS.registerSimpleBlockItem(LAYERED_DEEPSLATE),
            ITEMS.registerSimpleBlockItem(LAYERED_COBBLED_DEEPSLATE),
            ITEMS.registerSimpleBlockItem(LAYERED_SAND),
            ITEMS.registerSimpleBlockItem(LAYERED_GRAVEL),
            ITEMS.registerSimpleBlockItem(LAYERED_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_RED_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_ORANGE_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_YELLOW_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_BROWN_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_WHITE_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_LIGHT_GRAY_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_MAGENTA_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_LIGHT_BLUE_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_LIME_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_PINK_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_GRAY_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_CYAN_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_PURPLE_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_BLUE_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_GREEN_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_BLACK_TERRACOTTA),
            ITEMS.registerSimpleBlockItem(LAYERED_RED_SAND),
            ITEMS.registerSimpleBlockItem(LAYERED_ICE),
            ITEMS.registerSimpleBlockItem(LAYERED_PACKED_ICE),
            ITEMS.registerSimpleBlockItem(LAYERED_SNOW_BLOCK),
            ITEMS.registerSimpleBlockItem(LAYERED_COARSE_DIRT),
            ITEMS.registerSimpleBlockItem(LAYERED_PODZOL),
            ITEMS.registerSimpleBlockItem(LAYERED_MYCELIUM),
            ITEMS.registerSimpleBlockItem(LAYERED_MUD),
            ITEMS.registerSimpleBlockItem(LAYERED_CLAY),
            ITEMS.registerSimpleBlockItem(LAYERED_SANDSTONE),
            ITEMS.registerSimpleBlockItem(LAYERED_RED_SANDSTONE),
            ITEMS.registerSimpleBlockItem(LAYERED_TUFF),
            ITEMS.registerSimpleBlockItem(LAYERED_ANDESITE),
            ITEMS.registerSimpleBlockItem(LAYERED_GRANITE),
            ITEMS.registerSimpleBlockItem(LAYERED_DIORITE),
            ITEMS.registerSimpleBlockItem(LAYERED_NETHERRACK),
            ITEMS.registerSimpleBlockItem(LAYERED_BLACKSTONE),
            ITEMS.registerSimpleBlockItem(LAYERED_END_STONE),
            ITEMS.registerSimpleBlockItem(LAYERED_SCULK),
            ITEMS.registerSimpleBlockItem(LAYERED_WARPED_NYLIUM),
            ITEMS.registerSimpleBlockItem(LAYERED_CRIMSON_NYLIUM),
            ITEMS.registerSimpleBlockItem(LAYERED_GLOWSTONE),
            ITEMS.registerSimpleBlockItem(LAYERED_BEDROCK),
            ITEMS.registerSimpleBlockItem(LAYERED_MOSS_BLOCK),
            ITEMS.registerSimpleBlockItem(LAYERED_CALCITE),
            ITEMS.registerSimpleBlockItem(LAYERED_DRIPSTONE_BLOCK),
            ITEMS.registerSimpleBlockItem(LAYERED_BASALT),
            ITEMS.registerSimpleBlockItem(LAYERED_SMOOTH_BASALT),
            ITEMS.registerSimpleBlockItem(LAYERED_SOUL_SAND),
            ITEMS.registerSimpleBlockItem(LAYERED_SOUL_SOIL),
            ITEMS.registerSimpleBlockItem(LAYERED_OBSIDIAN),
            ITEMS.registerSimpleBlockItem(LAYERED_CRYING_OBSIDIAN),
            ITEMS.registerSimpleBlockItem(LAYERED_MAGMA_BLOCK),
            ITEMS.registerSimpleBlockItem(LAYERED_STONE_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_CRACKED_STONE_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_MOSSY_STONE_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_MOSSY_COBBLESTONE),
            ITEMS.registerSimpleBlockItem(LAYERED_DEEPSLATE_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_CRACKED_DEEPSLATE_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_DEEPSLATE_TILES),
            ITEMS.registerSimpleBlockItem(LAYERED_CRACKED_DEEPSLATE_TILES),
            ITEMS.registerSimpleBlockItem(LAYERED_NETHER_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_RED_NETHER_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_CRACKED_NETHER_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_POLISHED_BLACKSTONE_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_CRACKED_POLISHED_BLACKSTONE_BRICKS),
            ITEMS.registerSimpleBlockItem(LAYERED_SLIME_BLOCK),
            ITEMS.registerSimpleBlockItem(LAYERED_OAK_LEAF_LITTER),
            ITEMS.registerSimpleBlockItem(LAYERED_SPRUCE_LEAF_LITTER),
            ITEMS.registerSimpleBlockItem(LAYERED_BIRCH_LEAF_LITTER),
            ITEMS.registerSimpleBlockItem(LAYERED_JUNGLE_LEAF_LITTER),
            ITEMS.registerSimpleBlockItem(LAYERED_ACACIA_LEAF_LITTER),
            ITEMS.registerSimpleBlockItem(LAYERED_DARK_OAK_LEAF_LITTER),
            ITEMS.registerSimpleBlockItem(LAYERED_MANGROVE_LEAF_LITTER),
            ITEMS.registerSimpleBlockItem(LAYERED_CHERRY_LEAF_LITTER),
            ITEMS.registerSimpleBlockItem(LAYERED_AZALEA_LEAF_LITTER),
            ITEMS.registerSimpleBlockItem(LAYERED_FLOWERING_AZALEA_LEAF_LITTER));

    /**
     * Every material registered here is backed by {@link GravityLayeredBlock}
     * so it reacts to losing support below/above it (upward re-anchoring,
     * falling, merging -- see that class); ordinary placement/stacking is
     * unchanged from the base {@link LayeredBlock} either way. The declared
     * type stays {@code DeferredBlock<LayeredBlock>} since callers only ever
     * need the base API.
     */
    private static DeferredBlock<LayeredBlock> registerLayered(String name, Block base) {
        return BLOCKS.registerBlock(name, GravityLayeredBlock::new,
                BlockBehaviour.Properties.ofFullCopy(base).noOcclusion());
    }

    private static DeferredBlock<LeafLitterBlock> registerLeafLitter(String name) {
        return BLOCKS.registerBlock(name,LeafLitterBlock::new,BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_BROWN).strength(0.2F).sound(SoundType.GRASS).noOcclusion().ignitedByLava());
    }

    private static <B extends LayeredSideBlock> DeferredBlock<B> registerSide(String name,
            BiFunction<Supplier<? extends LayeredBlock>, BlockBehaviour.Properties, B> factory,
            Supplier<? extends LayeredBlock> material, BlockBehaviour.Properties properties) {
        return BLOCKS.registerBlock(name, copied -> factory.apply(material, copied), properties.noOcclusion());
    }

    /**
     * MINECRAFT-635: like {@link #registerLayered}, but backed by {@link LayeredSnowBlock} so a
     * cell {@link VanillaSnowConversion} actually migrates from vanilla thin snow can carry
     * vanilla {@code SnowLayerBlock}'s collision-lag/melt-in-light quirks (gated on that class's
     * own {@code MIGRATED} state property -- a hand-placed/crafted stack of this same material is
     * unaffected, see {@link LayeredSnowBlock}'s class doc). {@code randomTicks()} is required
     * for {@code randomTick} to ever fire at all -- it is a {@code Properties} flag read once at
     * block-state construction (see {@code BlockBehaviour.BlockStateBase#isRandomlyTicking}), the
     * same mechanism vanilla's own {@code Blocks.SNOW} registration relies on; every other layered
     * material deliberately omits it.
     */
    private static DeferredBlock<LayeredBlock> registerLayeredSnow(String name, Block base) {
        return BLOCKS.registerBlock(name, LayeredSnowBlock::new,
                BlockBehaviour.Properties.ofFullCopy(base).noOcclusion().randomTicks());
    }

    public LayeredSlopesMod(IEventBus modEventBus, ModContainer modContainer) {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        LayeredSlopesAttachments.register(modEventBus);
        modEventBus.addListener(this::addCreative);
        modEventBus.addListener(this::registerDataMaps);
        modEventBus.addListener(LayeredMaterials::onCommonSetup);
        // MINECRAFT-625: opt-in switch for in-place slanted reshaping of the blocks above.
        // Must be SERVER (not COMMON): NeoForge's ConfigSync only transmits SERVER-type configs
        // to connecting clients, so this is the only registration that keeps a dedicated client's
        // rendering in agreement with the server's authoritative collision shaping -- see
        // SlantedSlopesConfig's class doc and PR #7 review (second round).
        modContainer.registerConfig(ModConfig.Type.SERVER, SlantedSlopesConfig.SPEC);
        // MINECRAFT-626 round 10: these three keep SlantedSlopesConfig#isEnabled's own cached
        // flag current (load, reload/sync, unload) -- see that class's own doc for why reading
        // the live ModConfigSpec value directly at query time was a race.
        modEventBus.addListener(SlantedSlopesConfig::onLoad);
        modEventBus.addListener(SlantedSlopesConfig::onReload);
        modEventBus.addListener(SlantedSlopesConfig::onUnload);
        // MINECRAFT-626 round 11 (John: "targeted client-tick instrumentation that separates
        // movement clipping from packet/tick batching"), round 12 (self-review: the measurement
        // must be attributable to one real server tick, not an ambient cross-thread/cross-tick
        // sum): on the GAME bus (NeoForge.EVENT_BUS), not the mod bus -- ServerTickEvent is fired
        // there. Pre establishes this tick's own window (see SlantedRampShapes#beginServerTick's
        // own doc for why resetting THERE, not at Post, is what makes this a real tick-scoped
        // measurement); Post reads it (and DRAINS -- round 14 -- see that same doc for why a pure
        // peek could let real cold-build time vanish unrecorded between an earlier-dispatched
        // sibling Pre listener's own cold build and this reset). Round 13: HIGHEST priority for
        // Pre specifically, so this reset runs before any OTHER mod's own Pre-triggered logic
        // could query a cold collision shape using last tick's stale markers -- narrows, but (per
        // round 14) does not by itself close, that window; SlantedRampShapes#CURRENT_TICK_GENERATION
        // and the round-14 drain-on-reset together are what make every remaining case provably
        // excluded rather than silently wrong.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, this::beginServerTick);
        NeoForge.EVENT_BUS.addListener(this::logSlowColdBuildTicks);
        NeoForge.EVENT_BUS.addListener(this::flushShapeBoundaryWarnings);
        // MINECRAFT-635: converts pre-existing vanilla thin snow in place as chunks load.
        NeoForge.EVENT_BUS.register(VanillaSnowConversion.class);
        LOGGER.info("Layered Slopes loaded");
    }

    private void beginServerTick(ServerTickEvent.Pre event) {
        SlantedRampShapes.beginServerTick();
    }

    /**
     * See {@link SlantedRampShapes#beginServerTick}/{@link SlantedRampShapes#currentTickColdBuildNanos}'s
     * own doc. Logged only when the total is large enough to plausibly explain a tick running
     * over its ~50ms budget -- a nonzero-but-small total (a couple of cache misses, normal even
     * on unmodified terrain) is not itself noteworthy and would just add log noise every tick
     * near any slanted block.
     */
    private static final long SLOW_TICK_LOG_THRESHOLD_NANOS = 20_000_000L; // 20ms
    private final ShapeBoundaryWarnings boundaryWarnings = new ShapeBoundaryWarnings();

    private void logSlowColdBuildTicks(ServerTickEvent.Post event) {
        long coldBuildNanos = SlantedRampShapes.currentTickColdBuildNanos();
        if (coldBuildNanos >= SLOW_TICK_LOG_THRESHOLD_NANOS) {
            LOGGER.warn("Layered Slopes: {} ms of THIS server tick (main-thread-attributed) went "
                    + "into cold (cache-miss) slanted collision-shape builds -- if this tick also "
                    + "ran over its ~50ms budget, that's a real candidate cause, not "
                    + "packet/network batching",
                    coldBuildNanos / 1_000_000.0);
        }
        // MINECRAFT-626 round 13 (a cold build whose OWN start/finish straddled a tick reset) and
        // round 14 (real, correctly-attributed cold-build time from the PRIOR tick that nothing
        // ever read before this tick's reset would otherwise have erased it) both fold into this
        // SAME visible count -- see SlantedRampShapes#COLD_BUILD_NANOS_THIS_TICK's own doc for
        // both mechanisms. Aggregate every drained count across 200 ticks and flush on stop.
        // A nonzero summary means some per-tick totals were undercounts, not tight bounds.
        logBoundarySummary(boundaryWarnings.tick(SlantedRampShapes.currentTickBoundaryCrossingCount()));
    }

    private void flushShapeBoundaryWarnings(ServerStoppedEvent event) {
        logBoundarySummary(boundaryWarnings.flush());
    }

    private void logBoundarySummary(ShapeBoundaryWarnings.Summary summary) {
        if (summary == null) return;
        LOGGER.warn("Layered Slopes: {}{} cold slanted collision-shape builds could not be cleanly "
                + "attributed across {} of {} server ticks (maximum {} in one tick). These were "
                + "excluded from per-tick cold-build time; affected ticks may undercount.",
                summary.saturated() ? "at least " : "", summary.excluded(),
                summary.affectedTicks(), summary.ticks(), summary.maxPerTick());
    }

    private void registerDataMaps(RegisterDataMapTypesEvent event) {
        event.register(LayeredMaterials.LAYERED_FORM);
        event.register(LeafLitterMaterials.LEAF_LITTER);
    }

    private void addCreative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.NATURAL_BLOCKS) {
            LAYERED_ITEMS.forEach(event::accept);
        }
    }
}
