#!/usr/bin/env python3
"""Fast, no-boot check that every registered layered material has its full
set of generated resources and a mineable tool tag.

MINECRAFT-633: this mod's materials are added in two places that must stay
in sync -- the Java registry (`LayeredSlopesMod.java`) and the generated
JSON under `src/main/resources` (`scripts/gen-layered-resources.py`). A
material registered in Java but never (re-)generated boots fine in-game but
renders as the missing-texture purple/black checkerboard; this catches that
class of mistake in well under a second, with no Minecraft/NeoForge boot at
all -- unlike the real behavioral evidence (`runGameTestServer` and the
client-smoke acceptance job), which this does not replace.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MOD_JAVA = ROOT / "src/main/java/io/github/brooswitminecraft/layeredslopes/LayeredSlopesMod.java"
ASSETS = ROOT / "src/main/resources/assets/dynamicterrain"
DATA = ROOT / "src/main/resources/data/minecraft/tags/block/mineable"
LAYERED_FORM = ROOT / "src/main/resources/data/layeredslopes/data_maps/block/layered_form.json"
LEAF_LITTER_FORM = ROOT / "src/main/resources/data/layeredslopes/data_maps/block/leaf_litter.json"
MAX_LAYERS = 16
# Vanilla slime has no preferred tool and breaks at once by hand.
NO_TOOL = {"layered_slime_block"}
# Soil whose vanilla block looks different on top, at the sides and below. Painting its top texture on
# every face still loads fine, so only this check notices it. {material: (up, sides, down)}
FACE_TEXTURES = {
    "layered_podzol": ("minecraft:block/podzol_top", "minecraft:block/podzol_side", "minecraft:block/dirt"),
}


def registered_material_names(java_text):
    names = set(re.findall(r'registerLayered\("([a-z0-9_]+)"', java_text))
    # LAYERED_GRASS is registered directly (not through registerLayered) since it needs its
    # own block class; still a real material with the same resource-generation contract.
    if re.search(r'BLOCKS\.registerBlock\("layered_grass"', java_text):
        names.add("layered_grass")
    for name in ("layered_sculk", "layered_warped_nylium", "layered_crimson_nylium", "layered_glowstone", "layered_bedrock",
                 "layered_slime_block"):
        if re.search(r'BLOCKS\.registerBlock\("' + name + r'"', java_text):
            names.add(name)
    names.update(registered_litter_names(java_text))
    if not names:
        raise SystemExit("found no registerLayered(...) calls -- regex is stale, or the file moved")
    return names


def registered_litter_names(java_text):
    return set(re.findall(r'registerLeafLitter\("([a-z0-9_]+)"', java_text))


def leaf_litter_errors(java_text, values, ordinary_values, assets=ASSETS):
    """Species-specific layer-only piles use their own map, never living canopy conversion."""
    names=registered_litter_names(java_text)
    expected={f"minecraft:{name.removeprefix('layered_').removesuffix('_leaf_litter')}_leaves":
              f"dynamicterrain:{name}" for name in names}
    errors=[]
    if values!=expected:
        errors.append("leaf_litter.json does not map each registered species exactly once")
    for source, target in expected.items():
        if source in ordinary_values or target in {v if isinstance(v,str) else v["block"] for v in ordinary_values.values()}:
            errors.append(f"{source}: litter must not be an ordinary canopy/full block form")
        species=source.removeprefix("minecraft:").removesuffix("_leaves")
        for face in ("top","side"):
            texture=assets/"textures/block/leaf_litter"/f"{species}_{face}.png"
            if not texture.is_file() or texture.read_bytes()[:8]!=b"\x89PNG\r\n\x1a\n":
                errors.append(f"{species}: missing original {face} PNG")
        name=target.removeprefix("dynamicterrain:")
        for anchor in ("floor","ceiling"):
            for n in range(1,MAX_LAYERS+1):
                path=assets/"models/block"/f"{name}_{anchor}_{n}.json"
                if not path.is_file():continue
                model=json.loads(path.read_text())
                want_top=f"dynamicterrain:block/leaf_litter/{species}_top"
                want_side=f"dynamicterrain:block/leaf_litter/{species}_side"
                if model.get("textures",{}).get("top")!=want_top or model.get("textures",{}).get("side")!=want_side:
                    errors.append(f"{name}: wrong species texture on {anchor} {n}")
                elem=model["elements"][0]
                lo,hi=(0,n) if anchor=="floor" else (16-n,16)
                if elem["from"]!=[0,lo,0] or elem["to"]!=[16,hi,16]:
                    errors.append(f"{name}: wrong {anchor} geometry for {n}")
    return errors


def full_blocks(java_text):
    """{material: the vanilla block its Java registration copies}"""
    pairs = re.findall(r'(?:registerLayered(?:Snow)?|BLOCKS\.registerBlock)\("([a-z0-9_]+)",[^;]*?\(?Blocks\.([A-Z_]+)\)', java_text)
    return {name: "minecraft:" + block.lower() for name, block in pairs}


def registered_sides(java_text):
    """{wall block: the material it is made of}, from the registerSide(...) calls"""
    return {name: material.lower() for name, material in
            re.findall(r'registerSide\("([a-z0-9_]+)",\s*\w+::new, (LAYERED_[A-Z_]+),', java_text)}


def check_sides(sides, errors, assets=ASSETS):
    """A wall block needs a model for every layer count on every wall, and no item, name or ordinary block."""
    turns = {"north": 0, "east": 90, "south": 180, "west": 270}
    lang = json.loads((assets / "lang/en_us.json").read_text())
    for name, material in sorted(sides.items()):
        if name != f"{material}_side":
            errors.append(f"{name}: wall block of {material} isn't called {material}_side")
        path = assets / "blockstates" / f"{name}.json"
        variants = json.loads(path.read_text())["variants"] if path.is_file() else {}
        expected = {f"layers={n},support={support}": (f"dynamicterrain:block/{name}_{n}", turn)
                    for support, turn in turns.items() for n in range(1, MAX_LAYERS + 1)}
        if {key: (v["model"], v.get("y", 0)) for key, v in variants.items()} != expected:
            errors.append(f"{name}: blockstate doesn't map each layer count to its model on each of the four walls")
        for n in range(1, MAX_LAYERS + 1):
            model_path = assets / "models/block" / f"{name}_{n}.json"
            if not model_path.is_file():
                errors.append(f"{name}: missing block model {model_path.name}")
                continue
            model = json.loads(model_path.read_text())
            floor = json.loads((assets / "models/block" / f"{material}_floor_{n}.json").read_text())
            if (model["textures"], model.get("render_type")) != (floor["textures"], floor.get("render_type")):
                errors.append(f"{name}: {model_path.name} doesn't look like {material} on the floor")
            element = model["elements"][0]
            if (element["from"], element["to"]) != ([0, 0, 0], [16, 16, n]):
                errors.append(f"{name}: {model_path.name} isn't {n} layers on a wall to the north")
        if (assets / "models/item" / f"{name}.json").exists() or f"block.dynamicterrain.{name}" in lang:
            errors.append(f"{name}: has an item model or name of its own; it uses those of {material}")


def layered_form_errors(java_text, values):
    """Every material must be the layered form of exactly the block it was registered from."""
    listed = {}
    for full, form in values.items():
        listed.setdefault(form if isinstance(form, str) else form["block"], []).append(full)
    errors = []
    for name, full in sorted(full_blocks(java_text).items()):
        found = listed.pop(f"dynamicterrain:{name}", [])
        if found != [full]:
            errors.append(f"{name}: layered_form.json lists it for {found}, expected [{full!r}]")
    return errors + [f"{name}: in layered_form.json but not registered" for name in sorted(listed)]


def check_resources(name, errors):
    for anchor in ("floor", "ceiling"):
        for n in range(1, MAX_LAYERS + 1):
            model = ASSETS / "models/block" / f"{name}_{anchor}_{n}.json"
            if not model.is_file():
                errors.append(f"{name}: missing block model {model.relative_to(ROOT)}")
    blockstate = ASSETS / "blockstates" / f"{name}.json"
    if not blockstate.is_file():
        errors.append(f"{name}: missing blockstate {blockstate.relative_to(ROOT)}")
    item_model = ASSETS / "models/item" / f"{name}.json"
    if not item_model.is_file():
        errors.append(f"{name}: missing item model {item_model.relative_to(ROOT)}")


def face_texture_errors(name, model, layers, expected):
    """Mismatches between one generated layer model and the vanilla block's own faces."""
    up, side, down = expected
    errors = []
    faces = model["elements"][0]["faces"]
    for direction in ("up", "down", "north", "south", "west", "east"):
        want = up if direction == "up" else down if direction == "down" else side
        face = faces[direction]
        texture = face["texture"]
        while texture.startswith("#"):
            texture = model["textures"][texture[1:]]
        if texture != want:
            errors.append(f"{name}: {direction} face shows {texture}, expected {want}")
        elif want == side and face["uv"] != [0, 0, 16, layers]:
            errors.append(f"{name}: {direction} face shows rows {face['uv']}, expected the top {layers} rows")
    return errors


def check_face_textures(errors):
    for name, expected in FACE_TEXTURES.items():
        for anchor in ("floor", "ceiling"):
            for n in range(1, MAX_LAYERS + 1):
                path = ASSETS / "models/block" / f"{name}_{anchor}_{n}.json"
                if path.is_file():
                    errors += face_texture_errors(path.stem, json.loads(path.read_text()), n, expected)


def check_lang(names, errors):
    lang = json.loads((ASSETS / "lang/en_us.json").read_text())
    for name in sorted(names):
        key = f"block.dynamicterrain.{name}"
        if key not in lang:
            errors.append(f"{name}: missing lang key {key}")


def check_mineable_tags(names, errors, no_tool=NO_TOOL):
    tagged = set()
    for tag_file in DATA.glob("*.json"):
        values = json.loads(tag_file.read_text())["values"]
        tagged.update(v.removeprefix("dynamicterrain:") for v in values if v.startswith("dynamicterrain:"))
    for name in sorted(names & no_tool & tagged):
        errors.append(f"{name}: has a mineable tag, but its vanilla block has none")
    for name in sorted(names - no_tool):
        if name not in tagged:
            errors.append(f"{name}: not present in any src/main/resources/data/minecraft/tags/block/mineable/*.json tag "
                          "(it will still mine by hand, just without a declared preferred tool)")


def main():
    java_text = MOD_JAVA.read_text()
    names = registered_material_names(java_text)
    errors = []
    for name in sorted(names):
        check_resources(name, errors)
    check_face_textures(errors)
    check_lang(names, errors)
    sides = registered_sides(java_text)
    check_sides(sides, errors)
    check_mineable_tags(names | set(sides), errors, NO_TOOL | {side for side, material in sides.items() if material in NO_TOOL})
    ordinary=json.loads(LAYERED_FORM.read_text())["values"]
    errors += layered_form_errors(java_text, ordinary)
    errors += leaf_litter_errors(java_text,json.loads(LEAF_LITTER_FORM.read_text())["values"],ordinary)
    if errors:
        print(f"FAIL: {len(errors)} resource/registry mismatch(es) across {len(names)} registered materials:")
        for error in errors:
            print(f"  - {error}")
        raise SystemExit(1)
    print(f"OK: all {len(names)} registered layered materials have matching resources, tool tags and their ordinary-block or decay-only map, "
          f"and so do the wall forms of {len(sides)}.")


if __name__ == "__main__":
    main()
