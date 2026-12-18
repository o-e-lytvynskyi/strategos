package dev.strategos.mod.server.net.payload;

import dev.strategos.core.protocol.ScenarioObjectivesView;
import dev.strategos.mod.platform.Ids;
import dev.strategos.mod.server.net.Audience;
import dev.strategos.mod.server.net.ByteBufWire;
import dev.strategos.mod.server.net.PayloadSpec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Ordered objectives already filtered for the recipient's current perspective. */
public record ScenarioObjectivesPayload(ScenarioObjectivesView view) implements CustomPacketPayload {
    public static final Type<ScenarioObjectivesPayload> TYPE = new Type<>(Ids.id("scenario_objectives"));
    public static final PayloadSpec SPEC =
            PayloadSpec.toClient(TYPE.id(), ScenarioObjectivesView.WIRE.maxSize(), Audience.Kind.PLAYER);
    public static final StreamCodec<RegistryFriendlyByteBuf, ScenarioObjectivesPayload> STREAM_CODEC =
            ByteBufWire.codec(
                    ScenarioObjectivesView.WIRE, ScenarioObjectivesPayload::new, ScenarioObjectivesPayload::view);

    @Override
    public Type<ScenarioObjectivesPayload> type() {
        return TYPE;
    }
}
