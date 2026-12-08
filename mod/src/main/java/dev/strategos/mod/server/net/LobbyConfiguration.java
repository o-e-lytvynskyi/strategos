package dev.strategos.mod.server.net;

import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.WireCodec;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.ObserverScope;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.mod.server.match.MatchLobby;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Configuration carried by client intents; occupants and ready acknowledgements are never part of it. */
public record LobbyConfiguration(int factionCapacity, List<Seat> seats, SkirmishSetup setup) {
    public enum Kind {
        HUMAN(0),
        AI(1),
        CLOSED(2),
        OBSERVER(3);
        private final int code;

        Kind(int code) {
            this.code = code;
        }

        public boolean plays() {
            return matchKind(this).plays();
        }
    }

    public record Seat(int player, Kind kind, int faction, int team, String civilisation, int colour) {
        public Seat {
            Objects.requireNonNull(kind);
            // Share the aggregate's configuration rules; this detached seat assigns no UUID.
            matchSeat(player, kind, faction, team, civilisation, colour, null);
        }

        public MatchLobby.Seat matchSeat(@Nullable UUID occupant) {
            return matchSeat(player, kind, faction, team, civilisation, colour, occupant);
        }

        private static MatchLobby.Seat matchSeat(
                int player,
                Kind kind,
                int faction,
                int team,
                String civilisation,
                int colour,
                @Nullable UUID occupant) {
            boolean observer = kind == Kind.OBSERVER;
            return new MatchLobby.Seat(
                    new PlayerSlot(player),
                    matchKind(kind),
                    occupant,
                    new FactionSlot(observer ? 0 : faction),
                    team,
                    civilisation,
                    colour,
                    observer ? new ObserverScope(faction) : ObserverScope.ALL);
        }
    }

    public LobbyConfiguration {
        seats = List.copyOf(seats);
        Objects.requireNonNull(setup);
        Objects.requireNonNull(setup.level());
        Objects.requireNonNull(setup.resources());
        Objects.requireNonNull(setup.visibility());
        if (!setup.map().matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("lobby map must be a resource id");
        }
        MatchLobby.create(
                factionCapacity, seats.stream().map(s -> s.matchSeat(null)).toList());
    }

    public static MatchLobby.Kind matchKind(Kind kind) {
        return switch (kind) {
            case HUMAN -> MatchLobby.Kind.HUMAN;
            case AI -> MatchLobby.Kind.AI;
            case CLOSED -> MatchLobby.Kind.CLOSED;
            case OBSERVER -> MatchLobby.Kind.OBSERVER;
        };
    }

    public static final WireCodec<LobbyConfiguration> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, LobbyConfiguration value) {
            out.writeByte(value.factionCapacity()).writeVarInt(value.seats().size());
            for (Seat s : value.seats()) {
                out.writeByte(s.player())
                        .writeByte(s.kind().code)
                        .writeByte(s.faction())
                        .writeByte(s.team())
                        .writeString(s.civilisation(), 128)
                        .writeByte(s.colour());
            }
            // length-prefixed: the setup's civilisations and day-and-night are appended to its own end (CIV-01,
            // MATCH-16)
            out.writeBytes(WireCodec.encode(SkirmishSetup.WIRE, value.setup()));
        }

        @Override
        public LobbyConfiguration read(WireReader in) {
            try {
                int capacity = in.readUnsignedByte();
                int count = in.readVarInt(MatchLobby.MAX_SEATS);
                List<Seat> seats = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    int player = in.readUnsignedByte();
                    Kind kind = switch (in.readUnsignedByte()) {
                        case 0 -> Kind.HUMAN;
                        case 1 -> Kind.AI;
                        case 2 -> Kind.CLOSED;
                        case 3 -> Kind.OBSERVER;
                        default -> throw new WireException("unknown lobby seat kind");
                    };
                    int faction = in.readUnsignedByte();
                    seats.add(new Seat(
                            player,
                            kind,
                            kind == Kind.OBSERVER && faction == 255 ? -1 : faction,
                            in.readUnsignedByte(),
                            in.readString(128),
                            in.readUnsignedByte()));
                }
                return new LobbyConfiguration(
                        capacity,
                        seats,
                        WireCodec.decode(SkirmishSetup.WIRE, in.readBytes(SkirmishSetup.WIRE.maxSize())));
            } catch (IllegalArgumentException invalid) {
                throw new WireException("invalid lobby configuration");
            }
        }

        @Override
        public int maxSize() {
            return 1 + 1 + MatchLobby.MAX_SEATS * (1 + 1 + 1 + 1 + 3 + 128 + 1) + 3 + SkirmishSetup.WIRE.maxSize();
        }
    };
}
