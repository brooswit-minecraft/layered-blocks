package io.github.brooswitminecraft.layeredslopes;

import java.util.List;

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

    /**
     * MINECRAFT-635 (John, comment 58683; Wroosbit, comments 58686/58687): {@link
     * #VANILLA_SNOW_MIGRATION_PENDING} alone is not enough to make a mid-scan {@code
     * VanillaSnowConversion.ChunkScanJob} durable -- it only records WHETHER a chunk's migration
     * decision is final, never WHAT a job in progress had already captured as "pre-existing" when
     * it was interrupted by a chunk unload or server restart. Without this, resuming after such an
     * unload/restart would have no choice but to re-derive the capture from the live chunk at
     * resume time -- which, by then, could include fresh snow a player or weather placed into a
     * not-yet-visited section during the gap, reintroducing the exact "future snowfall must stay
     * out of scope" violation the rest of this feature already closes for ordinary tick-scheduling
     * delay.
     *
     * <p>This attachment durably persists the actual frozen section content itself: each entry is
     * one {@code VanillaSnowConversion.FrozenSection} (a section index paired with a real, cheap
     * {@link net.minecraft.world.level.chunk.PalettedContainer#copy()} of that section's block
     * storage, serialized via vanilla's own ready-made {@code PalettedContainer#codecRW} -- see
     * {@code VanillaSnowConversion.FrozenSection#CODEC}'s own doc). A {@code ChunkScanJob} checks
     * this attachment FIRST, before ever calling {@code frozenCandidateSections} against the live
     * chunk: a non-empty value means this chunk's job is resuming, and the durably-persisted
     * capture (taken at the ORIGINAL construction time) is used verbatim; only when this
     * attachment is still empty does the job take a fresh live capture, immediately persisting it
     * here before it is ever queued, so there is no window in which an in-memory-only capture
     * could exist and then be lost to an unload.
     *
     * <p>Default is the empty list, {@code List.of()} -- deliberately the SAME retrofit-safe
     * polarity reasoning as {@link #VANILLA_SNOW_MIGRATION_PENDING}'s own default, not its
     * opposite: that attachment defaults to "still pending" ({@code true}) because the thing it
     * guards (whether this chunk's vanilla snow has ever been considered at all) must retrofit
     * onto every pre-existing save. This attachment guards something narrower and point-in-time --
     * "is there an in-flight job's capture to resume" -- and a chunk that predates this attachment
     * entirely, or one whose job already finished and sealed, both genuinely have nothing to
     * resume; an empty list is the correct, unambiguous reading for both, and {@code
     * ChunkScanJob#seal} explicitly resets it back to empty once a chunk's migration is finally
     * decided, so a sealed chunk's save file never carries stale captured section data forever for
     * no reason.
     */
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<List<VanillaSnowConversion.FrozenSection>>>
            VANILLA_SNOW_FROZEN_CAPTURE = ATTACHMENT_TYPES.register(
                    "vanilla_snow_frozen_capture",
                    () -> AttachmentType.builder(() -> (List<VanillaSnowConversion.FrozenSection>) List.<VanillaSnowConversion.FrozenSection>of())
                            .serialize(VanillaSnowConversion.FrozenSection.CODEC.listOf())
                            .build());

    /**
     * MINECRAFT-635 (Wroosbit, PR review on d4b8e93: "empty durable capture is indistinguishable
     * from 'never captured'"). {@link #VANILLA_SNOW_FROZEN_CAPTURE}'s own default -- the empty
     * list -- is also the real, legitimate capture result for an ORDINARY pre-existing chunk that
     * genuinely has no vanilla snow at all. Checking that attachment's emptiness alone to decide
     * "has a capture already been taken for this chunk's current job" therefore cannot tell those
     * two cases apart: a snow-free chunk whose job is queued, then dropped as stale (chunk unloads
     * before it is ever serviced) BEFORE {@code ChunkScanJob#seal} runs, leaves both attachments
     * exactly as they would read for a chunk that has never been looked at: {@code
     * VANILLA_SNOW_MIGRATION_PENDING} still {@code true} (never sealed), and {@code
     * VANILLA_SNOW_FROZEN_CAPTURE} still empty (nothing to write for a snow-free capture). The next
     * load reconstructs a fresh {@code ChunkScanJob}, reads this same "empty == never captured"
     * signal, and takes a brand-new LIVE capture -- which can by then legitimately include snow a
     * player or weather placed into that same chunk during the gap between the stale drop and this
     * reload, reopening the exact "future snowfall must stay out of scope" violation the rest of
     * this class closes everywhere else.
     *
     * <p>This attachment breaks that ambiguity: it durably records, independently of what the
     * capture list itself contains, whether THIS chunk's current pending job has ever actually run
     * its one-time capture step at all. {@code ChunkScanJob}'s constructor checks THIS attachment
     * first, never the capture list's emptiness, to decide whether to resume (verbatim, even if
     * the resumed list is legitimately empty) or to take a fresh capture. The fresh-capture branch
     * sets this {@code true} in the same synchronous step that persists {@link
     * #VANILLA_SNOW_FROZEN_CAPTURE}, including when that capture turns out to be empty -- so a
     * snow-free chunk's "there is genuinely nothing to capture" decision is itself made durable,
     * exactly once, and never re-derived from live state on a later resume. {@code
     * ChunkScanJob#seal} resets this back to {@code false} alongside the capture list, for the same
     * "nothing left to ever resume" reasoning that attachment's own doc already gives.
     */
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<Boolean>> VANILLA_SNOW_CAPTURE_TAKEN =
            ATTACHMENT_TYPES.register(
                    "vanilla_snow_capture_taken",
                    () -> AttachmentType.builder(() -> Boolean.FALSE).serialize(Codec.BOOL).build());

    private LayeredSlopesAttachments() {}

    public static void register(IEventBus modEventBus) {
        ATTACHMENT_TYPES.register(modEventBus);
    }
}
