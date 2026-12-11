package dev.strategos.core.protocol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import dev.strategos.core.shared.Hasher;

/** Admin setup input carrying the scenario definition so playback needs no data pack. */
public record InstallScenario(String script) implements Command {
    public static final int SCRIPT_BYTES = 256 * 1024;

    static final MapCodec<InstallScenario> CODEC =
            Codec.STRING.fieldOf("script").xmap(InstallScenario::new, InstallScenario::script);

    static final WireCodec<InstallScenario> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, InstallScenario value) {
            out.writeString(value.script(), SCRIPT_BYTES);
        }

        @Override
        public InstallScenario read(WireReader in) {
            return new InstallScenario(in.readString(SCRIPT_BYTES));
        }

        @Override
        public int maxSize() {
            return 5 + SCRIPT_BYTES;
        }
    };

    @Override
    public void hashInto(Hasher h) {
        h.putByte((byte) 53).putString(script);
    }
}
