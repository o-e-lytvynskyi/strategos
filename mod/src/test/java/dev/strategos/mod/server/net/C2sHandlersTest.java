package dev.strategos.mod.server.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import dev.strategos.core.protocol.ModeSwitch;
import dev.strategos.mod.server.net.payload.ModeSwitchPayload;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

class C2sHandlersTest {
    @Test
    void aThrowingHandlerCannotEscapeToTheNetworkOrPreventTheNextDispatch() {
        var seen = new ArrayList<Long>();
        var handler = C2sHandlers.<ModeSwitchPayload>timed((payload, context) -> {
            seen.add(payload.epoch());
            if (payload.epoch() == 7) throw new IllegalStateException("injected handler fault");
        });

        // No server is installed at L2. The wrapped handler needs no transport to throw.
        assertThatCode(() -> handler.handle(new ModeSwitchPayload(7, ModeSwitch.BACK), null))
                .doesNotThrowAnyException();
        handler.handle(new ModeSwitchPayload(8, ModeSwitch.BACK), null);
        assertThat(seen).containsExactly(7L, 8L);
    }
}
