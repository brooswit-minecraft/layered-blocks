import json
import shutil
import tempfile
import unittest
from pathlib import Path

from check_layered_resources import (ASSETS, FACE_TEXTURES, MOD_JAVA, check_face_textures, check_sides, face_texture_errors,
                                     full_blocks, layered_form_errors, registered_material_names, registered_sides,
                                     registered_litter_names, leaf_litter_errors, LEAF_LITTER_FORM, LAYERED_FORM)

SAMPLE_JAVA = """
public static final DeferredBlock<LayeredBlock> LAYERED_STONE = registerLayered("layered_stone", Blocks.STONE);
public static final DeferredBlock<LayeredBlock> LAYERED_OBSIDIAN = registerLayered("layered_obsidian", Blocks.OBSIDIAN);
public static final DeferredBlock<LayeredBlock> LAYERED_GRASS = BLOCKS.registerBlock("layered_grass",
        LayeredGrassBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.GRASS_BLOCK).noOcclusion());
"""


class RegisteredMaterialNamesTest(unittest.TestCase):
    def test_finds_every_registerLayered_call(self):
        self.assertEqual(registered_material_names(SAMPLE_JAVA),
                          {"layered_stone", "layered_obsidian", "layered_grass"})

    def test_empty_source_fails_closed_instead_of_silently_passing(self):
        with self.assertRaises(SystemExit):
            registered_material_names("no registry calls in here")


def model(up, side, down, side_uv):
    faces = {d: {"uv": side_uv, "texture": side} for d in ("north", "south", "west", "east")}
    faces["up"] = {"uv": [0, 0, 16, 16], "texture": up}
    faces["down"] = {"uv": [0, 0, 16, 16], "texture": down}
    return {"textures": {"all": "minecraft:block/podzol_top", "top": "minecraft:block/podzol_top",
                         "side": "minecraft:block/podzol_side", "bottom": "minecraft:block/dirt"},
            "elements": [{"faces": faces}]}


class FaceTexturesTest(unittest.TestCase):
    PODZOL = FACE_TEXTURES["layered_podzol"]

    def test_podzol_top_on_every_face_is_reported(self):
        # Exactly what 0.9.1 shipped: needles down the sides and underneath.
        errors = face_texture_errors("p", model("#all", "#all", "#all", [0, 8, 16, 16]), 8, self.PODZOL)
        self.assertEqual(len(errors), 5)

    def test_vanilla_faces_pass(self):
        self.assertEqual(face_texture_errors("p", model("#top", "#side", "#bottom", [0, 0, 16, 8]), 8, self.PODZOL), [])

    def test_side_rows_must_start_at_the_needles(self):
        errors = face_texture_errors("p", model("#top", "#side", "#bottom", [0, 8, 16, 16]), 8, self.PODZOL)
        self.assertEqual(len(errors), 4)

    def test_generated_files_match(self):
        errors = []
        check_face_textures(errors)
        self.assertEqual(errors, [])


class LayeredFormTest(unittest.TestCase):
    VALUES = {"minecraft:stone": "dynamicterrain:layered_stone",
              "minecraft:obsidian": {"block": "dynamicterrain:layered_obsidian", "layers": 15},
              "minecraft:grass_block": "dynamicterrain:layered_grass"}

    def test_reads_the_vanilla_block_of_every_registration(self):
        self.assertEqual(full_blocks(SAMPLE_JAVA), {"layered_stone": "minecraft:stone", "layered_obsidian": "minecraft:obsidian",
                                                    "layered_grass": "minecraft:grass_block"})

    def test_matching_map_passes(self):
        self.assertEqual(layered_form_errors(SAMPLE_JAVA, self.VALUES), [])

    def test_missing_wrong_and_unknown_entries_are_reported(self):
        values = {"minecraft:dirt": "dynamicterrain:layered_stone", "minecraft:clay": "dynamicterrain:layered_clay",
                  "minecraft:grass_block": "dynamicterrain:layered_grass"}
        self.assertEqual(len(layered_form_errors(SAMPLE_JAVA, values)), 3)


class SidesTest(unittest.TestCase):
    SIDES = {"layered_dirt_side": "layered_dirt", "layered_glowstone_side": "layered_glowstone",
             "layered_slime_block_side": "layered_slime_block"}

    def test_reads_every_wall_block_and_leaves_the_materials_alone(self):
        java_text = MOD_JAVA.read_text()
        self.assertEqual(registered_sides(java_text), self.SIDES)
        self.assertFalse(set(self.SIDES) & registered_material_names(java_text))
        self.assertFalse(set(self.SIDES) & set(full_blocks(java_text)))

    def test_generated_files_match(self):
        errors = []
        check_sides(self.SIDES, errors)
        self.assertEqual(errors, [])

    def test_wrong_wall_wrong_look_missing_model_and_own_item_are_reported(self):
        with tempfile.TemporaryDirectory() as folder:
            assets = Path(folder) / "assets"
            shutil.copytree(ASSETS, assets)

            def change(name, edit):
                path = assets / name
                content = json.loads(path.read_text())
                edit(content)
                path.write_text(json.dumps(content))

            change("blockstates/layered_dirt_side.json",
                   lambda c: c["variants"]["layers=3,support=east"].update(y=270))
            change("models/block/layered_glowstone_side_2.json", lambda c: c["textures"].update(all="minecraft:block/dirt"))
            change("models/block/layered_glowstone_side_4.json", lambda c: c["elements"][0].update(to=[16, 4, 16]))
            change("models/block/layered_slime_block_side_5.json", lambda c: c.pop("render_type"))
            (assets / "models/block/layered_slime_block_side_16.json").unlink()
            (assets / "models/item/layered_dirt_side.json").write_text("{}")
            errors = []
            check_sides(self.SIDES, errors, assets)
        self.assertEqual(len(errors), 6, errors)


class LeafLitterTest(unittest.TestCase):
    def test_ten_species_are_explicit_layer_only_materials(self):
        java=MOD_JAVA.read_text()
        names=registered_litter_names(java)
        self.assertEqual(len(names),10)
        self.assertTrue(names <= registered_material_names(java))
        self.assertFalse(names & set(full_blocks(java)))
        values=json.loads(LEAF_LITTER_FORM.read_text())["values"]
        ordinary=json.loads(LAYERED_FORM.read_text())["values"]
        self.assertEqual(leaf_litter_errors(java,values,ordinary),[])
        self.assertEqual(len(set(values.values())),10)

    def test_missing_species_or_canopy_conversion_is_rejected(self):
        java=MOD_JAVA.read_text()
        values=json.loads(LEAF_LITTER_FORM.read_text())["values"]
        ordinary=json.loads(LAYERED_FORM.read_text())["values"]
        target=values.pop("minecraft:oak_leaves")
        ordinary["minecraft:oak_leaves"]=target
        errors=leaf_litter_errors(java,values,ordinary)
        self.assertEqual(len(errors),2, errors)

    def test_original_top_and_side_textures_are_unique_and_reproducible(self):
        from gen_leaf_litter_textures import SPECIES, texture
        files=[]
        for name in SPECIES:
            for side in (False,True):
                face="side" if side else "top"
                actual=(ASSETS/"textures/block/leaf_litter"/f"{name}_{face}.png").read_bytes()
                self.assertEqual(actual,texture(name,side))
                self.assertEqual(actual[:8],b"\x89PNG\r\n\x1a\n")
                self.assertEqual(actual[16:24],b"\0\0\0\x10\0\0\0\x10")
                files.append(actual)
        self.assertEqual(len(set(files)),20)


if __name__ == "__main__":
    unittest.main()
