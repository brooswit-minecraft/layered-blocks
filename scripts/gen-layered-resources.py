#!/usr/bin/env python3
"""Generate blockstate, block-model, item-model, lang and tag JSON for the
layered blocks. Re-run after changing MATERIALS or the layer count; output is
committed so the build needs no datagen run.

Usage: python3 scripts/gen-layered-resources.py
"""
import json
from pathlib import Path
from gen_leaf_litter_textures import SPECIES as LITTER_SPECIES, write_textures

MOD = "dynamicterrain"
MAX_LAYERS = 16
# block name -> (display name, texture, tool, None where vanilla names none)
MATERIALS = {
    "layered_dirt": ("Layered Dirt", "minecraft:block/dirt", "shovel"),
    "layered_dirt_path": ("Layered Dirt Path", "minecraft:block/dirt_path_top", "shovel"),
    "layered_sand": ("Layered Sand", "minecraft:block/sand", "shovel"),
    "layered_gravel": ("Layered Gravel", "minecraft:block/gravel", "shovel"),
    "layered_stone": ("Layered Stone", "minecraft:block/stone", "pickaxe"),
    "layered_cobblestone": ("Layered Cobblestone", "minecraft:block/cobblestone", "pickaxe"),
    "layered_smooth_stone": ("Layered Smooth Stone", "minecraft:block/smooth_stone", "pickaxe"),
    "layered_deepslate": ("Layered Deepslate", "minecraft:block/deepslate", "pickaxe"),
    "layered_cobbled_deepslate": ("Layered Cobbled Deepslate", "minecraft:block/cobbled_deepslate", "pickaxe"),
    "layered_terracotta": ("Layered Terracotta", "minecraft:block/terracotta", "pickaxe"),
    "layered_red_terracotta": ("Layered Red Terracotta", "minecraft:block/red_terracotta", "pickaxe"),
    "layered_orange_terracotta": ("Layered Orange Terracotta", "minecraft:block/orange_terracotta", "pickaxe"),
    "layered_yellow_terracotta": ("Layered Yellow Terracotta", "minecraft:block/yellow_terracotta", "pickaxe"),
    "layered_brown_terracotta": ("Layered Brown Terracotta", "minecraft:block/brown_terracotta", "pickaxe"),
    "layered_white_terracotta": ("Layered White Terracotta", "minecraft:block/white_terracotta", "pickaxe"),
    "layered_light_gray_terracotta": ("Layered Light Gray Terracotta", "minecraft:block/light_gray_terracotta", "pickaxe"),
    "layered_magenta_terracotta": ("Layered Magenta Terracotta", "minecraft:block/magenta_terracotta", "pickaxe"),
    "layered_light_blue_terracotta": ("Layered Light Blue Terracotta", "minecraft:block/light_blue_terracotta", "pickaxe"),
    "layered_lime_terracotta": ("Layered Lime Terracotta", "minecraft:block/lime_terracotta", "pickaxe"),
    "layered_pink_terracotta": ("Layered Pink Terracotta", "minecraft:block/pink_terracotta", "pickaxe"),
    "layered_gray_terracotta": ("Layered Gray Terracotta", "minecraft:block/gray_terracotta", "pickaxe"),
    "layered_cyan_terracotta": ("Layered Cyan Terracotta", "minecraft:block/cyan_terracotta", "pickaxe"),
    "layered_purple_terracotta": ("Layered Purple Terracotta", "minecraft:block/purple_terracotta", "pickaxe"),
    "layered_blue_terracotta": ("Layered Blue Terracotta", "minecraft:block/blue_terracotta", "pickaxe"),
    "layered_green_terracotta": ("Layered Green Terracotta", "minecraft:block/green_terracotta", "pickaxe"),
    "layered_black_terracotta": ("Layered Black Terracotta", "minecraft:block/black_terracotta", "pickaxe"),
    "layered_red_sand": ("Layered Red Sand", "minecraft:block/red_sand", "shovel"),
    "layered_ice": ("Layered Ice", "minecraft:block/ice", "pickaxe"),
    "layered_packed_ice": ("Layered Packed Ice", "minecraft:block/packed_ice", "pickaxe"),
    "layered_snow_block": ("Layered Snow Block", "minecraft:block/snow", "shovel"),
    "layered_coarse_dirt": ("Layered Coarse Dirt", "minecraft:block/coarse_dirt", "shovel"),
    "layered_podzol": ("Layered Podzol", "minecraft:block/podzol_top", "shovel"),
    "layered_mycelium": ("Layered Mycelium", "minecraft:block/mycelium_top", "shovel"),
    "layered_mud": ("Layered Mud", "minecraft:block/mud", "shovel"),
    "layered_clay": ("Layered Clay", "minecraft:block/clay", "shovel"),
    "layered_sandstone": ("Layered Sandstone", "minecraft:block/sandstone", "pickaxe"),
    "layered_red_sandstone": ("Layered Red Sandstone", "minecraft:block/red_sandstone", "pickaxe"),
    "layered_tuff": ("Layered Tuff", "minecraft:block/tuff", "pickaxe"),
    "layered_andesite": ("Layered Andesite", "minecraft:block/andesite", "pickaxe"),
    "layered_granite": ("Layered Granite", "minecraft:block/granite", "pickaxe"),
    "layered_diorite": ("Layered Diorite", "minecraft:block/diorite", "pickaxe"),
    "layered_netherrack": ("Layered Netherrack", "minecraft:block/netherrack", "pickaxe"),
    "layered_blackstone": ("Layered Blackstone", "minecraft:block/blackstone", "pickaxe"),
    "layered_end_stone": ("Layered End Stone", "minecraft:block/end_stone", "pickaxe"),

    # MINECRAFT-633: natural and weathered full-block materials, including blocks that show
    # up on generated structures. See the ticket's audit note (changelog.d/MINECRAFT-633.md)
    # for what else was considered and deliberately left out.
    "layered_glowstone": ("Layered Glowstone", "minecraft:block/glowstone", "pickaxe"),
    "layered_bedrock": ("Layered Bedrock", "minecraft:block/bedrock", "pickaxe"),
    "layered_sculk": ("Layered Sculk", "minecraft:block/sculk", "hoe"),
    "layered_crimson_nylium": ("Layered Crimson Nylium", "minecraft:block/crimson_nylium", "pickaxe"),
    "layered_warped_nylium": ("Layered Warped Nylium", "minecraft:block/warped_nylium", "pickaxe"),
    "layered_moss_block": ("Layered Moss Block", "minecraft:block/moss_block", "hoe"),
    "layered_calcite": ("Layered Calcite", "minecraft:block/calcite", "pickaxe"),
    "layered_dripstone_block": ("Layered Dripstone Block", "minecraft:block/dripstone_block", "pickaxe"),
    "layered_soul_sand": ("Layered Soul Sand", "minecraft:block/soul_sand", "shovel"),
    "layered_soul_soil": ("Layered Soul Soil", "minecraft:block/soul_soil", "shovel"),
    "layered_obsidian": ("Layered Obsidian", "minecraft:block/obsidian", "pickaxe"),
    "layered_crying_obsidian": ("Layered Crying Obsidian", "minecraft:block/crying_obsidian", "pickaxe"),
    "layered_magma_block": ("Layered Magma Block", "minecraft:block/magma", "pickaxe"),
    "layered_stone_bricks": ("Layered Stone Bricks", "minecraft:block/stone_bricks", "pickaxe"),
    "layered_cracked_stone_bricks": ("Layered Cracked Stone Bricks", "minecraft:block/cracked_stone_bricks", "pickaxe"),
    "layered_mossy_stone_bricks": ("Layered Mossy Stone Bricks", "minecraft:block/mossy_stone_bricks", "pickaxe"),
    "layered_mossy_cobblestone": ("Layered Mossy Cobblestone", "minecraft:block/mossy_cobblestone", "pickaxe"),
    "layered_deepslate_bricks": ("Layered Deepslate Bricks", "minecraft:block/deepslate_bricks", "pickaxe"),
    "layered_cracked_deepslate_bricks": ("Layered Cracked Deepslate Bricks", "minecraft:block/cracked_deepslate_bricks", "pickaxe"),
    "layered_deepslate_tiles": ("Layered Deepslate Tiles", "minecraft:block/deepslate_tiles", "pickaxe"),
    "layered_cracked_deepslate_tiles": ("Layered Cracked Deepslate Tiles", "minecraft:block/cracked_deepslate_tiles", "pickaxe"),
    "layered_nether_bricks": ("Layered Nether Bricks", "minecraft:block/nether_bricks", "pickaxe"),
    "layered_red_nether_bricks": ("Layered Red Nether Bricks", "minecraft:block/red_nether_bricks", "pickaxe"),
    "layered_cracked_nether_bricks": ("Layered Cracked Nether Bricks", "minecraft:block/cracked_nether_bricks", "pickaxe"),
    "layered_polished_blackstone_bricks": ("Layered Polished Blackstone Bricks", "minecraft:block/polished_blackstone_bricks", "pickaxe"),
    "layered_cracked_polished_blackstone_bricks": ("Layered Cracked Polished Blackstone Bricks", "minecraft:block/cracked_polished_blackstone_bricks", "pickaxe"),
    # The outer cube only: vanilla slime's smaller cube inside it has no counterpart in a layer.
    "layered_slime_block": ("Layered Slime Block", "minecraft:block/slime_block", None),
    # Smooth Basalt, unlike rough Basalt, uses one uniform texture on every face in vanilla.
    "layered_smooth_basalt": ("Layered Smooth Basalt", "minecraft:block/smooth_basalt", "pickaxe"),
}
# Materials whose texture has transparency render translucent.
TRANSLUCENT = {"layered_ice", "layered_slime_block"}
# Materials with a grain/axis direction in vanilla: top+bottom use one texture, the four
# sides use another (unlike the single-texture cube every other MATERIALS entry gets).
AXIS_TEXTURED = {
    "layered_basalt": ("Layered Basalt", "minecraft:block/basalt_top", "minecraft:block/basalt_side", "pickaxe"),
}
# Grass-topped materials: floor-anchored layers show a biome-tinted grass top and side overlay over
# dirt; ceiling-anchored layers hang as plain dirt (grass does not grow downward).
GRASS = {
    "layered_grass": ("Layered Grass", "shovel"),
}

# Materials that also have a wall form, the block "{name}_side" (LayeredSideBlock).
SIDES = ("layered_dirt", "layered_glowstone", "layered_slime_block")

# The ordinary block each material is the layered form of, where the name without "layered_" isn't it.
FULL_BLOCKS = {
    "layered_grass": "minecraft:grass_block",
}
# Ordinary blocks worth fewer than 16 layers: vanilla dirt path is one sixteenth lower than a full block.
# Layer-only piles: explicitly excluded from the ordinary full-block conversion map.
LEAF_LITTER = {f"layered_{species}_leaf_litter": (f"{species.replace('_',' ').title()} Leaf Litter",
    f"{MOD}:block/leaf_litter/{species}_top", f"{MOD}:block/leaf_litter/{species}_side", "shovel")
    for species in LITTER_SPECIES}

FULL_LAYERS = {
    "layered_dirt_path": 15,
}

root = Path(__file__).resolve().parent.parent / "src/main/resources/assets" / MOD
data = Path(__file__).resolve().parent.parent / "src/main/resources/data"


def write(path, obj):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(obj, indent=2) + "\n")


def block_model(texture, ceiling, n, translucent=False):
    lo, hi = (MAX_LAYERS - n, MAX_LAYERS) if ceiling else (0, n)
    side_uv = [0, 0, 16, n] if ceiling else [0, MAX_LAYERS - n, 16, 16]
    face = lambda uv, cull=None: {"uv": uv, "texture": "#all", **({"cullface": cull} if cull else {})}
    return {
        "parent": "minecraft:block/block",
        **({"render_type": "minecraft:translucent"} if translucent else {}),
        "textures": {"all": texture, "particle": texture},
        "elements": [{
            "from": [0, lo, 0], "to": [16, hi, 16],
            "faces": {
                "down": face([0, 0, 16, 16], "down" if not ceiling or n == MAX_LAYERS else None),
                "up": face([0, 0, 16, 16], "up" if ceiling or n == MAX_LAYERS else None),
                "north": face(side_uv), "south": face(side_uv),
                "west": face(side_uv), "east": face(side_uv),
            },
        }],
    }


def side_model(texture, n, translucent=False):
    """Layers on a wall to the north; the blockstate turns it for the other walls."""
    model = block_model(texture, False, n, translucent)
    element = model["elements"][0]
    element["to"] = [16, 16, n]
    # No uv: the game's own default shows each face the part of the texture that is there in the world.
    # Edges have a cullface, so the game leaves them out inside a coat that covers several cells.
    element["faces"] = {d: {"texture": "#all", **({} if d == "south" and n < MAX_LAYERS else {"cullface": d})}
                        for d in ("down", "up", "north", "south", "west", "east")}
    return model


def dirt_path_model(ceiling, n):
    model = block_model("minecraft:block/dirt_path_top", ceiling, n)
    model["textures"].update(top="minecraft:block/dirt_path_top",
                             side="minecraft:block/dirt_path_side", bottom="minecraft:block/dirt")
    faces = model["elements"][0]["faces"]
    for direction, face in faces.items():
        face["texture"] = "#top" if direction == "up" else "#bottom" if direction == "down" else "#side"
        if direction not in ("up", "down"):
            # Match the vanilla side's 15 usable rows, since its top row is transparent.
            face["uv"] = [0, max(1, MAX_LAYERS - n), 16, 16]
    del model["textures"]["all"]
    return model


def axis_model(top_texture, side_texture, ceiling, n):
    model = block_model(side_texture, ceiling, n)
    model["textures"] = {"top": top_texture, "side": side_texture, "particle": top_texture}
    faces = model["elements"][0]["faces"]
    for direction, face in faces.items():
        face["texture"] = "#top" if direction in ("up", "down") else "#side"
    return model


def nylium_model(texture, ceiling, n):
    model = block_model(texture, ceiling, n)
    model["textures"] = {"top": texture, "base": "minecraft:block/netherrack", "side": texture + "_side", "particle": texture}
    for direction, face in model["elements"][0]["faces"].items():
        if direction in ("up", "down"):
            face["texture"] = "#top" if (direction == "down") == ceiling else "#base"
        else:
            face["texture"] = "#side"
            face["uv"] = [0, 0, 16, n]
            if ceiling: face["rotation"] = 180
    return model


def podzol_model(ceiling, n):
    # Vanilla podzol cut to n layers: podzol only on the upper face, its own side texture, dirt below.
    # The strip of needles is the top of the side texture, so a layer shows the top n rows.
    model = block_model("minecraft:block/podzol_top", ceiling, n)
    model["textures"] = {"top": "minecraft:block/podzol_top", "side": "minecraft:block/podzol_side",
                         "bottom": "minecraft:block/dirt", "particle": "minecraft:block/podzol_side"}
    for direction, face in model["elements"][0]["faces"].items():
        face["texture"] = "#top" if direction == "up" else "#bottom" if direction == "down" else "#side"
        if direction not in ("up", "down"):
            face["uv"] = [0, 0, 16, n]
    return model


def grass_model(ceiling, n, snowy=False):
    if ceiling:
        # Grass does not grow downward, and nothing meaningfully sits "above" a ceiling
        # layer, so snowy is always false there; still generated for both snowy
        # variants because the blockstate must map every anchor/layers/snowy combo.
        return block_model("minecraft:block/dirt", ceiling, n)
    # The grass strip is the top of the side texture, so a layer shows the top n rows: grass over dirt.
    side_uv = [0, 0, 16, n]
    top_cull = "up" if n == MAX_LAYERS else None
    base = {
        "from": [0, 0, 0], "to": [16, n, 16],
        "faces": {
            "down": {"uv": [0, 0, 16, 16], "texture": "#bottom", "cullface": "down"},
            "up": {"uv": [0, 0, 16, 16], "texture": "#top",
                   **({} if snowy else {"tintindex": 0}), **({"cullface": top_cull} if top_cull else {})},
            "north": {"uv": side_uv, "texture": "#side"}, "south": {"uv": side_uv, "texture": "#side"},
            "west": {"uv": side_uv, "texture": "#side"}, "east": {"uv": side_uv, "texture": "#side"},
        },
    }
    if snowy:
        # Matches vanilla grass_block_snow: a plain frosted side texture, no overlay,
        # and the top loses its biome tint (same as vanilla's snowy grass_block model).
        return {
            "parent": "minecraft:block/block",
            "textures": {"particle": "minecraft:block/dirt", "bottom": "minecraft:block/dirt",
                         "top": "minecraft:block/grass_block_top", "side": "minecraft:block/grass_block_snow"},
            "elements": [base],
        }
    overlay = {
        "from": [0, 0, 0], "to": [16, n, 16],
        "faces": {d: {"uv": side_uv, "texture": "#overlay", "tintindex": 0} for d in ("north", "south", "west", "east")},
    }
    return {
        "parent": "minecraft:block/block",
        # The overlay texture has transparent pixels; in the solid layer they render black.
        "render_type": "minecraft:cutout_mipped",
        "textures": {"particle": "minecraft:block/dirt", "bottom": "minecraft:block/dirt",
                     "top": "minecraft:block/grass_block_top", "side": "minecraft:block/grass_block_side",
                     "overlay": "minecraft:block/grass_block_side_overlay"},
        "elements": [base, overlay],
    }


lang = {}
for name, (display, tool) in GRASS.items():
    variants = {}
    for ceiling in (False, True):
        anchor = "ceiling" if ceiling else "floor"
        for n in range(1, MAX_LAYERS + 1):
            model = f"{name}_{anchor}_{n}"
            write(root / "models/block" / f"{model}.json", grass_model(ceiling, n, snowy=False))
            variants[f"anchor={anchor},layers={n},snowy=false"] = {"model": f"{MOD}:block/{model}"}
            if ceiling:
                # Snowy never applies to a ceiling layer; reuse the plain-dirt model so the
                # blockstate still maps every anchor/layers/snowy combination the block declares.
                variants[f"anchor={anchor},layers={n},snowy=true"] = {"model": f"{MOD}:block/{model}"}
            else:
                snowy_model = f"{model}_snowy"
                write(root / "models/block" / f"{snowy_model}.json", grass_model(ceiling, n, snowy=True))
                variants[f"anchor={anchor},layers={n},snowy=true"] = {"model": f"{MOD}:block/{snowy_model}"}
    write(root / "blockstates" / f"{name}.json", {"variants": variants})
    write(root / "models/item" / f"{name}.json", {"parent": f"{MOD}:block/{name}_floor_8"})
    lang[f"block.{MOD}.{name}"] = display

for name, (display, texture, tool) in MATERIALS.items():
    variants = {}
    for ceiling in (False, True):
        anchor = "ceiling" if ceiling else "floor"
        for n in range(1, MAX_LAYERS + 1):
            model = f"{name}_{anchor}_{n}"
            write(root / "models/block" / f"{model}.json", dirt_path_model(ceiling, n) if name == "layered_dirt_path"
                  else podzol_model(ceiling, n) if name == "layered_podzol"
                  else nylium_model(texture, ceiling, n) if name in ("layered_warped_nylium", "layered_crimson_nylium")
                  else block_model(texture, ceiling, n, name in TRANSLUCENT))
            variants[f"anchor={anchor},layers={n}"] = {"model": f"{MOD}:block/{model}"}
    write(root / "blockstates" / f"{name}.json", {"variants": variants})
    write(root / "models/item" / f"{name}.json", {"parent": f"{MOD}:block/{name}_floor_8"})
    lang[f"block.{MOD}.{name}"] = display

for name in SIDES:
    _, texture, _ = MATERIALS[name]
    variants = {}
    for turn, support in enumerate(("north", "east", "south", "west")):
        for n in range(1, MAX_LAYERS + 1):
            model = f"{name}_side_{n}"
            if turn == 0:
                write(root / "models/block" / f"{model}.json", side_model(texture, n, name in TRANSLUCENT))
            variants[f"layers={n},support={support}"] = {"model": f"{MOD}:block/{model}", **({"y": 90 * turn} if turn else {})}
    write(root / "blockstates" / f"{name}_side.json", {"variants": variants})

for name, (display, top_texture, side_texture, tool) in {**AXIS_TEXTURED, **LEAF_LITTER}.items():
    variants = {}
    for ceiling in (False, True):
        anchor = "ceiling" if ceiling else "floor"
        for n in range(1, MAX_LAYERS + 1):
            model = f"{name}_{anchor}_{n}"
            write(root / "models/block" / f"{model}.json", axis_model(top_texture, side_texture, ceiling, n))
            variants[f"anchor={anchor},layers={n}"] = {"model": f"{MOD}:block/{model}"}
    write(root / "blockstates" / f"{name}.json", {"variants": variants})
    write(root / "models/item" / f"{name}.json", {"parent": f"{MOD}:block/{name}_floor_8"})
    lang[f"block.{MOD}.{name}"] = display

write(root / "lang/en_us.json", dict(sorted(lang.items())))
for tool in ("shovel", "pickaxe", "hoe"):
    names = ([n for n, spec in MATERIALS.items() if spec[2] == tool]
             + [f"{n}_side" for n in SIDES if MATERIALS[n][2] == tool]
             + [n for n, spec in GRASS.items() if spec[1] == tool]
             + [n for n, spec in {**AXIS_TEXTURED, **LEAF_LITTER}.items() if spec[3] == tool])
    if names:
        write(data / f"minecraft/tags/block/mineable/{tool}.json", {"values": [f"{MOD}:{n}" for n in sorted(names)]})

forms = {}
for name in (*MATERIALS, *GRASS, *AXIS_TEXTURED):
    full = FULL_BLOCKS.get(name, "minecraft:" + name.removeprefix("layered_"))
    forms[full] = {"block": f"{MOD}:{name}", "layers": FULL_LAYERS[name]} if name in FULL_LAYERS else f"{MOD}:{name}"
write(data / "layeredslopes/data_maps/block/layered_form.json", {"values": dict(sorted(forms.items()))})

# Separate decay product data map; never map living leaves into layered_form.json.
write(data / "layeredslopes/data_maps/block/leaf_litter.json", {"values": {
    f"minecraft:{species}_leaves": f"{MOD}:layered_{species}_leaf_litter" for species in LITTER_SPECIES
}})
write_textures(root)
