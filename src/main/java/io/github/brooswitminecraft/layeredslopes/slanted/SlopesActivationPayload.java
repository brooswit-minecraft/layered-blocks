package io.github.brooswitminecraft.layeredslopes.slanted;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import io.github.brooswitminecraft.layeredslopes.LayeredSlopesMod;

/**
 * Server to client, once per login: whether the server has a Layered Block Slopes activation
 * registered (see {@link SlopesActivationState}). Carries only the add-on half of the effective
 * state; the legacy {@code enableSlantedSlopes} half already reaches clients through NeoForge's
 * own SERVER-config sync, including on a config reload, so it is not duplicated here. An
 * activation never changes while a server runs, so one message per login is enough.
 */
record SlopesActivationPayload(boolean serverActivated) implements CustomPacketPayload {
    static final Type<SlopesActivationPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(LayeredSlopesMod.MODID, "slopes_activation"));

    static final StreamCodec<ByteBuf, SlopesActivationPayload> STREAM_CODEC =
            ByteBufCodecs.BOOL.map(SlopesActivationPayload::new, SlopesActivationPayload::serverActivated);

    @Override
    public Type<SlopesActivationPayload> type() {
        return TYPE;
    }
}
