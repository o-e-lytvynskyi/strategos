package dev.strategos.mod.server.net;

import static org.assertj.core.api.Assertions.assertThat;

import dev.strategos.core.protocol.PlayerAuthority;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.replicate.Visibility;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.mod.server.net.payload.GroupRestorePayload;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class NetGatewayGroupRestoreTest {
    private static final UUID PLAYER = new UUID(0, 1);

    @Test
    void aDroppedGroupRestoreIsSentOnceAfterTheFullViewResetsAuthorityMemory() {
        var h = SimHarness.builder().factions(2).build();
        int own = h.spawn(new FactionSlot(0), new Vec2d(8, 8), 1, 0)[0];
        var authority = new PlayerAuthority(1, new PlayerSlot(0), h.tick(), 0, 1, 1);
        var source = h.core().queries().diplomacy();
        var replication = new Replication(null, () -> null, null);
        var sent = new ArrayList<GroupRestorePayload>();

        // The transport has already changed. Only the generation is needed by this L2 recipient check.
        var stale = view(11, 1);
        var fresh = view(12, 2);
        Consumer<NetViews.WireView> publish = view -> replication.rememberAuthority(PLAYER, source, authority, () -> {
            var payload = NetViews.groupRestore(
                    view, origin -> origin.generation() == 2, h.core(), () -> Optional.of(authority), Visibility.ALL);
            if (payload != null) sent.add(payload);
        });

        replication.replaceRecipient(PLAYER, stale.origin());
        publish.accept(stale);
        assertThat(sent).isEmpty();
        publish.accept(fresh);
        assertThat(sent)
                .as("unchanged authority is not retried within one view")
                .isEmpty();

        // refreshRecipient forgets the old authority even if the slot and diplomacy did not change.
        replication.replaceRecipient(PLAYER, fresh.origin());
        publish.accept(fresh);
        publish.accept(fresh);
        assertThat(sent).singleElement().satisfies(payload -> {
            assertThat(payload.frame().epoch()).isEqualTo(12);
            assertThat(payload.frame().handles()).containsExactly(own);
        });
    }

    private static NetViews.WireView view(long epoch, long generation) {
        return new NetViews.WireView(
                epoch, new RecipientContext(null, null, null, generation, 0), new NetViews.SummaryLane(0));
    }
}
