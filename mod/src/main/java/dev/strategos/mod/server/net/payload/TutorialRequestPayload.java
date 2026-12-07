package dev.strategos.mod.server.net.payload;

import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.net.ByteBufWire;
import dev.strategos.mod.server.net.PayloadSpec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** A parameterless client request to start the server-authored tutorial. */
public record TutorialRequestPayload(boolean decoded) implements CustomPacketPayload {
    public static final TutorialRequestPayload START = new TutorialRequestPayload(true);
    private static final int START_OPCODE = 1;
    private static final TutorialRequestPayload MALFORMED = new TutorialRequestPayload(false);

    private static final WireCodec<TutorialRequestPayload> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, TutorialRequestPayload payload) {
            out.writeByte(START_OPCODE);
        }

        @Override
        public TutorialRequestPayload read(WireReader in) {
            if (in.readUnsignedByte() != START_OPCODE) throw new WireException("unknown tutorial request");
            return START;
        }

        @Override
        public int maxSize() {
            return 1;
        }
    };

    public static final Type<TutorialRequestPayload> TYPE = new Type<>(Ids.id("tutorial_request"));
    public static final PayloadSpec SPEC = PayloadSpec.toServer(TYPE.id(), WIRE.maxSize());
    public static final StreamCodec<RegistryFriendlyByteBuf, TutorialRequestPayload> STREAM_CODEC =
            ByteBufWire.serverCodec(WIRE, p -> p, p -> p.decoded() ? p : null, () -> MALFORMED);

    @Override
    public Type<TutorialRequestPayload> type() {
        return TYPE;
    }
}
