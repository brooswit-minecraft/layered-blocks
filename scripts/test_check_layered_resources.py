import unittest

from check_layered_resources import FACE_TEXTURES, check_face_textures, face_texture_errors, full_blocks, layered_form_errors, registered_material_names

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


if __name__ == "__main__":
    unittest.main()
