package dev.strategos.mod.server.net.payload;

import dev.strategos.core.protocol.FullSetup;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.net.ByteBufWire;
import dev.strategos.mod.server.net.PayloadSpec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.jspecify.annotations.Nullable;

/** The complete selection from the solo setup screen, carried separately from the legacy skirmish and lobby. */
public record FullSetupPayload(@Nullable FullSetup setup) implements CustomPacketPayload {
    public static final Type<FullSetupPayload> TYPE = new Type<>(Ids.id("full_setup"));
    public static final PayloadSpec SPEC = PayloadSpec.toServer(TYPE.id(), FullSetup.WIRE.maxSize());
    public static final StreamCodec<RegistryFriendlyByteBuf, FullSetupPayload> STREAM_CODEC = ByteBufWire.serverCodec(
            FullSetup.WIRE, FullSetupPayload::new, FullSetupPayload::setup, () -> new FullSetupPayload(null));

    @Override
    public Type<FullSetupPayload> type() {
        return TYPE;
    }
}
