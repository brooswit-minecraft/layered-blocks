package io.github.brooswitminecraft.layeredslopes.slanted;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** Texture positions run from 0 (top row) to 1 (bottom row); heights from 0 to 1 within the block. */
class SideTextureTest {
    /** Flat models as scripts/gen-layered-resources.py writes them, for each layer count that says something. */
    private static SideTexture stoneFloor(int layers) { return SideTexture.of(1f, 1 - layers / 16f, false); }
    private static SideTexture podzolFloor(int layers) { return SideTexture.of(layers / 16f, 0f, false); }
    private static SideTexture ceiling(int layers) { return SideTexture.of(0f, layers / 16f, true); }
    private static SideTexture dirtPathCeiling(int layers) { return SideTexture.of(1 - layers / 16f, 1f, true); }
    /** Turned by 180 degrees in the model: the texture's top row, the nylium, is at the lower edge. */
    private static SideTexture nyliumCeiling(int layers) { return SideTexture.of(layers / 16f, 0f, true); }

    @Test void unslopedSidesMatchTheFlatModels() {
        for (int layers = 1; layers <= 15; layers++) {
            float h = layers / 16f;
            assertEquals(1f, stoneFloor(layers).v(0f, h), 1e-6);
            assertEquals(1 - h, stoneFloor(layers).v(h, h), 1e-6);
            assertEquals(h, podzolFloor(layers).v(0f, h), 1e-6);
            assertEquals(0f, podzolFloor(layers).v(h, h), 1e-6);
            assertEquals(0f, ceiling(layers).v(1f, 1 - h), 1e-6);
            assertEquals(h, ceiling(layers).v(1 - h, 1 - h), 1e-6);
            assertEquals(1 - h, dirtPathCeiling(layers).v(1f, 1 - h), 1e-6);
            assertEquals(1f, dirtPathCeiling(layers).v(1 - h, 1 - h), 1e-6);
        }
    }

    @Test void oneBlockOfHeightIsAlwaysTheWholeTexture() {
        for (SideTexture texture : new SideTexture[] {stoneFloor(4), podzolFloor(4), ceiling(4), dirtPathCeiling(4)}) {
            for (float edge : new float[] {0f, .25f, .578125f, 1f}) {
                assertEquals(.25f, texture.v(.25f, edge) - texture.v(.5f, edge), 1e-6);
            }
        }
    }

    @Test void podzolStripStaysOnTheSlopedEdgeInBothDirections() {
        for (float edge : new float[] {0f, .3f, .75f, 1f}) {
            assertEquals(0f, podzolFloor(8).v(edge, edge), 1e-6);
        }
    }

    @Test void stoneLinesUpWithTheFullBlockBesideItWhateverTheSlope() {
        for (float edge : new float[] {0f, .3f, .75f, 1f}) {
            assertEquals(1 - edge, stoneFloor(8).v(edge, edge), 1e-6);
            assertEquals(1 - edge, ceiling(8).v(edge, edge), 1e-6);
        }
    }

    @Test void ceilingSidesAreNotUpsideDown() {
        assertEquals(0f, ceiling(8).v(1f, .5f), 1e-6);
        assertEquals(.5f, ceiling(8).v(.5f, .5f), 1e-6);
    }

    @Test void slightlyShrunkBakedPositionsReadAsWholeRows() {
        float inset = 4f / 512f;
        assertEquals(SideTexture.BLOCK, SideTexture.of(1f - inset, .75f, false));
        assertEquals(SideTexture.BLOCK, SideTexture.of(inset, .25f, true));
        assertEquals(new SideTexture(true, 0f, false), SideTexture.of(15 / 16f - inset, inset, false));
        assertEquals(new SideTexture(true, 0f, true), SideTexture.of(15 / 16f - inset, inset, true));
    }

    @Test void nyliumCeilingsKeepTheirNyliumOnTheLowerEdge() {
        for (int layers = 1; layers <= 15; layers++) {
            float h = layers / 16f;
            assertEquals(h, nyliumCeiling(layers).v(1f, 1 - h), 1e-6);
            assertEquals(0f, nyliumCeiling(layers).v(1 - h, 1 - h), 1e-6);
            for (float edge : new float[] {0f, .3f, .75f, 1f}) {
                assertEquals(0f, nyliumCeiling(layers).v(edge, edge), 1e-6);
                assertEquals(1 - edge, nyliumCeiling(layers).v(1f, edge), 1e-6);
            }
        }
    }

    /**
     * Every side of every layer model this mod ships, on slopes of every height: the texture never runs
     * off its sprite, the unsloped side matches the flat model, and one block is always 16 rows. A
     * 16-layer side is read from the 15-layer model, as SlantedLayeredBakedModel does.
     */
    @Test void everyShippedLayerModelStaysOnItsTexture() throws IOException {
        Pattern name = Pattern.compile("(.+)_(floor|ceiling)_(\\d+)(?:_snowy)?\\.json");
        List<Path> files;
        try (var listing = Files.list(Path.of("src/main/resources/assets/dynamicterrain/models/block"))) {
            files = listing.sorted().toList();
        }
        Set<String> flippedCeilings = new TreeSet<>();
        int sides = 0;
        for (Path file : files) {
            Matcher match = name.matcher(file.getFileName().toString());
            if (!match.matches() || Integer.parseInt(match.group(3)) == 16) continue;
            boolean ceiling = match.group(2).equals("ceiling");
            int layers = Integer.parseInt(match.group(3));
            float flatY = ceiling ? 1f : 0f;
            float flatEdge = ceiling ? 1 - layers / 16f : layers / 16f;
            for (var element : JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("elements")) {
                JsonObject faces = element.getAsJsonObject().getAsJsonObject("faces");
                for (String direction : List.of("north", "south", "west", "east")) {
                    JsonObject face = faces.getAsJsonObject(direction);
                    if (face == null) continue;
                    int rotation = face.has("rotation") ? face.get("rotation").getAsInt() : 0;
                    assertTrue(rotation == 0 || rotation == 180, file + " " + direction + " rotation " + rotation);
                    JsonArray uv = face.getAsJsonArray("uv");
                    float upper = uv.get(rotation == 0 ? 1 : 3).getAsFloat() / 16f;
                    float lower = uv.get(rotation == 0 ? 3 : 1).getAsFloat() / 16f;
                    float flatV = ceiling ? upper : lower;
                    float edgeV = ceiling ? lower : upper;
                    SideTexture texture = SideTexture.of(flatV, edgeV, ceiling);
                    String side = file.getFileName() + " " + direction + " " + texture;
                    if (texture.flipped()) flippedCeilings.add(match.group(1) + "_" + match.group(2));
                    assertEquals(flatV, texture.v(flatY, flatEdge), 1e-6, side);
                    assertEquals(edgeV, texture.v(flatEdge, flatEdge), 1e-6, side);
                    for (int edge = 0; edge <= 16; edge++) {
                        float atFlat = texture.v(flatY, edge / 16f);
                        float atEdge = texture.v(edge / 16f, edge / 16f);
                        assertTrue(atFlat >= 0f && atFlat <= 1f && atEdge >= 0f && atEdge <= 1f,
                                side + " leaves its texture with the edge at " + edge);
                        assertEquals(Math.abs(flatY - edge / 16f), Math.abs(atFlat - atEdge), 1e-6, side);
                    }
                    sides++;
                }
            }
        }
        assertTrue(sides > 1000, "only " + sides + " sides found");
        assertEquals(Set.of("layered_crimson_nylium_ceiling", "layered_warped_nylium_ceiling"), flippedCeilings);
    }
}
