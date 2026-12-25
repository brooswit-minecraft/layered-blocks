package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;

/**
 * A layered material and how many of its layers something holds. In the {@code layered_form} data map
 * (see {@link LayeredMaterials#LAYERED_FORM}) this is what an ordinary block turns into when it is
 * handled layer by layer: its layered block, and the 16 layers a full block is worth (15 for dirt path).
 *
 * <p>In JSON either the block's id alone, or {@code {"block": id, "layers": 15}}.
 */
public record LayeredForm(LayeredBlock block, int layers) {
    private static final Codec<LayeredBlock> BLOCK_CODEC = BuiltInRegistries.BLOCK.byNameCodec()
            .comapFlatMap(LayeredForm::requireLayered, block -> block);

    private static final Codec<LayeredForm> FULL_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BLOCK_CODEC.fieldOf("block").forGetter(LayeredForm::block),
            Codec.intRange(LayerMath.MIN_LAYERS, LayerMath.MAX_LAYERS)
                    .optionalFieldOf("layers", LayerMath.MAX_LAYERS).forGetter(LayeredForm::layers)
    ).apply(instance, LayeredForm::new));

    public static final Codec<LayeredForm> CODEC = Codec.withAlternative(FULL_CODEC, BLOCK_CODEC,
            block -> new LayeredForm(block, LayerMath.MAX_LAYERS));

    private static DataResult<LayeredBlock> requireLayered(Block block) {
        if (block instanceof LayeredBlock layered) {
            return DataResult.success(layered);
        }
        return DataResult.error(() -> block + " is not a layered block");
    }
}
