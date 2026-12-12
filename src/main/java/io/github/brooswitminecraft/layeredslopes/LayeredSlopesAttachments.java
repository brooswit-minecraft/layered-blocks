package io.github.brooswitminecraft.layeredslopes;

import com.mojang.serialization.Codec;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * MINECRAFT-635 (self-review, comments 58565/58566): durable, per-chunk migration-eligibility
 * marker, backed by NeoForge's data attachment system so the decision survives a server
 * restart/chunk unload -- following the pattern (and the two hard-won lessons behind it) already
 * established by the sibling Nether Depths mod's own {@code ModAttachments} class:
 * <ol>
 *   <li>(comment 57332) don't track "has this chunk been decided" in a purely in-memory queue
 *       keyed off {@code ChunkEvent.Load#isNewChunk()} -- that one-shot flag is only ever true
 *       the single time a chunk is first generated, so a chunk that unloads (or a server that
 *       stops) before its decision is durably recorded would be reconsidered incorrectly, or
 *       worse, never reconsidered at all, on every later load.</li>
 *   <li>(comment 58151, MINECRAFT-632) pick the attachment's default so a chunk that predates
 *       this attachment ever existing -- and therefore never had it explicitly written -- reads
 *       back a value that's safe for THIS feature's own retrofit semantics.</li>
 * </ol>
 *
 * <p><b>This attachment's default is deliberately the OPPOSITE polarity from every attachment in
 * Nether Depths' own {@code ModAttachments}.</b> Nether Depths' decorations must NOT retrofit
 * onto a chunk that predates the decorating feature, so their defaults are all "nothing pending".
 * MINECRAFT-635's entire point is the opposite: retrofit/convert vanilla thin snow sitting in
 * chunks that predate this migration feature entirely (that is what "existing saved snow" means
 * in the ticket). So a chunk that has never explicitly written this attachment -- including one
 * saved by a version of this mod from before this attachment type existed -- MUST read back
 * "still pending a migration decision", not "nothing to do". Do not change this default to
 * {@code false} to match the Nether Depths convention: that would silently stop this ticket's own
 * retrofit from ever running on any pre-existing save.
 */
public final class LayeredSlopesAttachments {
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENT_TYPES =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, LayeredSlopesMod.MODID);

    /**
     * {@code true} ("pending a migration decision") by default -- see this class's own doc for
     * why that polarity is intentional and inverted from Nether Depths' convention. Set to
     * {@code false} by {@link VanillaSnowConversion} the moment this chunk's one-time decision is
     * made: either it was new under this mod's watch (permanently excluded, nothing converted),
     * or it was genuinely pre-existing and has now actually been scanned/converted. Reading
     * {@code false} means "never touch this chunk's vanilla snow again", regardless of any
     * future vanilla snow that appears there via worldgen or later weather accumulation.
     */
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<Boolean>> VANILLA_SNOW_MIGRATION_PENDING =
            ATTACHMENT_TYPES.register(
                    "vanilla_snow_migration_pending",
                    () -> AttachmentType.builder(() -> Boolean.TRUE).serialize(Codec.BOOL).build());

    private LayeredSlopesAttachments() {}

    public static void register(IEventBus modEventBus) {
        ATTACHMENT_TYPES.register(modEventBus);
    }
}
