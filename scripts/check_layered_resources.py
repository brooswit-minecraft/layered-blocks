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
MAX_LAYERS = 16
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
    for name in ("layered_sculk", "layered_warped_nylium", "layered_crimson_nylium", "layered_glowstone", "layered_bedrock"):
        if re.search(r'BLOCKS\.registerBlock\("' + name + r'"', java_text):
            names.add(name)
    if not names:
        raise SystemExit("found no registerLayered(...) calls -- regex is stale, or the file moved")
    return names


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


def check_mineable_tags(names, errors):
    tagged = set()
    for tag_file in DATA.glob("*.json"):
        values = json.loads(tag_file.read_text())["values"]
        tagged.update(v.removeprefix("dynamicterrain:") for v in values if v.startswith("dynamicterrain:"))
    for name in sorted(names):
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
    check_mineable_tags(names, errors)
    if errors:
        print(f"FAIL: {len(errors)} resource/registry mismatch(es) across {len(names)} registered materials:")
        for error in errors:
            print(f"  - {error}")
        raise SystemExit(1)
    print(f"OK: all {len(names)} registered layered materials have matching resources and a mineable tag.")


if __name__ == "__main__":
    main()
