package dev.strategos.mod.server.net.payload;

import dev.strategos.core.protocol.BuildingMemoryState;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.net.Audience;
import dev.strategos.mod.server.net.ByteBufWire;
import dev.strategos.mod.server.net.PayloadSpec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Immutable last-observed building markers for one authenticated player view. */
public record BuildingMemoryStatePayload(BuildingMemoryState state) implements CustomPacketPayload {
    public static final Type<BuildingMemoryStatePayload> TYPE = new Type<>(Ids.id("building_memory"));
    public static final PayloadSpec SPEC =
            PayloadSpec.toClient(TYPE.id(), BuildingMemoryState.WIRE.maxSize(), Audience.Kind.PLAYER);
    public static final StreamCodec<RegistryFriendlyByteBuf, BuildingMemoryStatePayload> STREAM_CODEC =
            ByteBufWire.codec(
                    BuildingMemoryState.WIRE, BuildingMemoryStatePayload::new, BuildingMemoryStatePayload::state);

    @Override
    public Type<BuildingMemoryStatePayload> type() {
        return TYPE;
    }
}
