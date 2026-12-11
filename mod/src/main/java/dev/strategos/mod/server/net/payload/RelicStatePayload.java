package dev.strategos.mod.server.net.payload;

import dev.strategos.core.protocol.RelicState;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.net.Audience;
import dev.strategos.mod.server.net.ByteBufWire;
import dev.strategos.mod.server.net.PayloadSpec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * {@code strategos:relic_state}, server to client (MATCH-10): the match's relics and where each is, the same list for
 * every player whatever the fog; to each player, when it changes.
 */
public record RelicStatePayload(RelicState state) implements CustomPacketPayload {
    public static final Type<RelicStatePayload> TYPE = new Type<>(Ids.id("relic_state"));
    public static final PayloadSpec SPEC =
            PayloadSpec.toClient(TYPE.id(), RelicState.WIRE.maxSize(), Audience.Kind.PLAYER);
    public static final StreamCodec<RegistryFriendlyByteBuf, RelicStatePayload> STREAM_CODEC =
            ByteBufWire.codec(RelicState.WIRE, RelicStatePayload::new, RelicStatePayload::state);

    @Override
    public Type<RelicStatePayload> type() {
        return TYPE;
    }
}
