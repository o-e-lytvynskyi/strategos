package dev.strategos.mod.server.net.payload;

import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.MatchId;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.net.Audience;
import dev.strategos.mod.server.net.ByteBufWire;
import dev.strategos.mod.server.net.PayloadSpec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Arms the commander's HUD for the tutorial match just announced by match_join. */
public record TutorialStartPayload(MatchId match) implements CustomPacketPayload {
    private static final WireCodec<MatchId> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, MatchId id) {
            out.writeInt(id.value());
        }

        @Override
        public MatchId read(WireReader in) {
            return new MatchId(in.readInt());
        }

        @Override
        public int maxSize() {
            return Integer.BYTES;
        }
    };

    public static final Type<TutorialStartPayload> TYPE = new Type<>(Ids.id("tutorial_start"));
    public static final PayloadSpec SPEC = PayloadSpec.toClient(TYPE.id(), WIRE.maxSize(), Audience.Kind.PLAYER);
    public static final StreamCodec<RegistryFriendlyByteBuf, TutorialStartPayload> STREAM_CODEC =
            ByteBufWire.codec(WIRE, TutorialStartPayload::new, TutorialStartPayload::match);

    @Override
    public Type<TutorialStartPayload> type() {
        return TYPE;
    }
}
