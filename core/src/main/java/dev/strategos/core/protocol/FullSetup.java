package dev.strategos.core.protocol;

import dev.strategos.core.protocol.SkirmishSetup.Level;
import dev.strategos.core.protocol.SkirmishSetup.StartResources;
import dev.strategos.core.protocol.SkirmishSetup.Visibility;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.MapGeneratorVersion;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

/**
 * The complete skirmish selection. Teams and civilisations follow slot order; computer choices start at slot 1.
 * The selected size applies to procedural generation. For an authored map the server uses the manifest dimensions
 * and ignores the retained generator version.
 */
@CoreApi
public record FullSetup(
        SkirmishSetup base,
        MapKind mapKind,
        int size,
        long seed,
        int generatorVersion,
        int players,
        Victory victory,
        List<Integer> teams,
        List<AiChoice> ai) {
    private static final int VERSION = 1;
    public static final int MAX_PLAYERS = 4;
    private static final int MAX_MAP_BYTES = 128;
    // Resource ids use the same ASCII grammar as lobby maps; each character occupies one wire byte.
    private static final Pattern MAP_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final int HEADER_BYTES = 1 + 1 + 1 + Long.BYTES + 1 + 1 + 1;
    private static final int BASE_BYTES = 2 + MAX_MAP_BYTES + 1 + 1 + 2 + 1 + 1;
    private static final int CIV_BYTES = 1 + MAX_PLAYERS * (1 + CivId.MAX_BYTES);
    private static final int TEAMS_BYTES = 1 + MAX_PLAYERS;
    private static final int AI_BYTES = 1 + (MAX_PLAYERS - 1) * 2;

    public static final FullSetup DEFAULTS = new FullSetup(
            SkirmishSetup.DEFAULTS,
            MapKind.AUTHORED,
            384,
            0L,
            2,
            Victory.CONQUEST,
            List.of(0, 1),
            List.of(new AiChoice(SkirmishSetup.DEFAULTS.level(), Optional.empty())));

    @CoreApi
    public enum MapKind {
        AUTHORED(0, "authored"),
        MAINLAND(1, "mainland"),
        RIVER(2, "river"),
        HIGHLANDS(3, "highlands"),
        FOREST(4, "forest");

        private final int code;
        private final String id;

        MapKind(int code, String id) {
            this.code = code;
            this.id = id;
        }

        public String id() {
            return id;
        }
    }

    @CoreApi
    public enum Victory {
        CONQUEST(0, "conquest"),
        CIVIC_CENTRE(1, "civic_centre"),
        NONE(2, "none");

        private final int code;
        private final String id;

        Victory(int code, String id) {
            this.code = code;
            this.id = id;
        }

        public String id() {
            return id;
        }
    }

    /** Empty selects the match's random computer personality. */
    @CoreApi
    public record AiChoice(Level level, Optional<String> personalityId) {
        public AiChoice {
            Objects.requireNonNull(level);
            personalityId.ifPresent(Personality::byId);
        }
    }

    /** Personality IDs that can be pinned in a full setup, in wire-code order. */
    public static List<String> personalityIds() {
        return Arrays.stream(Personality.values()).map(value -> value.id).toList();
    }

    private enum Personality {
        BALANCED(1, "balanced"),
        AGGRESSIVE(2, "aggressive"),
        DEFENSIVE(3, "defensive"),
        ECONOMIC(4, "economic");

        private final int code;
        private final String id;

        Personality(int code, String id) {
            this.code = code;
            this.id = id;
        }

        static Personality byId(String id) {
            for (Personality value : values()) {
                if (value.id.equals(id)) {
                    return value;
                }
            }
            throw new IllegalArgumentException("unknown computer personality");
        }
    }

    /** A setup that targets the current map generator. */
    public FullSetup(
            SkirmishSetup base,
            MapKind mapKind,
            int size,
            long seed,
            int players,
            Victory victory,
            List<Integer> teams,
            List<AiChoice> ai) {
        this(base, mapKind, size, seed, MapGeneratorVersion.CURRENT, players, victory, teams, ai);
    }

    public FullSetup {
        Objects.requireNonNull(mapKind);
        Objects.requireNonNull(victory);
        Objects.requireNonNull(base.level());
        Objects.requireNonNull(base.resources());
        Objects.requireNonNull(base.visibility());
        sizeCode(size);
        validateGeneratorVersion(mapKind, generatorVersion);
        validatePlayers(players);
        validateCivCount(base.civs().size(), players);
        validateMapId(base.map());
        requireCount(teams.size(), players, "teams");
        requireCount(ai.size(), players - 1, "computer choices");
        teams = List.copyOf(teams);
        ai = List.copyOf(ai);
        for (int team : teams) {
            validateTeam(team, players);
        }
    }

    /**
     * A versioned full setup payload. It gives the common settings fixed field boundaries and preserves explicit
     * civilisation choices, including lists containing only the default. The lobby's existing codec stays independent.
     */
    public static final WireCodec<FullSetup> WIRE = new WireCodec<>() {
        @Override
        public void write(WireWriter out, FullSetup setup) {
            SkirmishSetup base = setup.base();
            out.writeByte(VERSION)
                    .writeByte(setup.mapKind().code)
                    .writeByte(sizeCode(setup.size()))
                    .writeLong(setup.seed())
                    .writeByte(setup.generatorVersion())
                    .writeByte(setup.players())
                    .writeByte(setup.victory().code)
                    .writeString(base.map(), MAX_MAP_BYTES)
                    .writeByte(base.level().code())
                    .writeByte(base.resources().code())
                    .writeVarInt(base.populationCap())
                    .writeByte(base.visibility().code())
                    .writeByte((base.dayNight() ? 1 : 0) | (base.commanderHero() ? 2 : 0))
                    .writeByte(base.civs().size());
            base.civs().forEach(civ -> out.writeString(civ.value(), CivId.MAX_BYTES));
            out.writeByte(setup.teams().size());
            setup.teams().forEach(out::writeByte);
            out.writeByte(setup.ai().size());
            for (AiChoice choice : setup.ai()) {
                out.writeByte(choice.level().code())
                        .writeByte(choice.personalityId()
                                .map(id -> Personality.byId(id).code)
                                .orElse(0));
            }
        }

        @Override
        public FullSetup read(WireReader in) {
            int version = in.readUnsignedByte();
            if (version != VERSION) {
                throw new WireException("unknown full setup version " + version);
            }
            try {
                MapKind mapKind = pick(MapKind.values(), in.readUnsignedByte(), kind -> kind.code, "map kind");
                int size = readSize(in.readUnsignedByte());
                long seed = in.readLong();
                int generatorVersion = in.readUnsignedByte();
                validateGeneratorVersion(mapKind, generatorVersion);
                int players = in.readUnsignedByte();
                validatePlayers(players);
                Victory victory = pick(Victory.values(), in.readUnsignedByte(), rule -> rule.code, "victory");
                SkirmishSetup base = readBase(in, players);
                List<Integer> teams = readTeams(in, players);
                return new FullSetup(
                        base, mapKind, size, seed, generatorVersion, players, victory, teams, readAi(in, players));
            } catch (IllegalArgumentException e) {
                throw new WireException(String.valueOf(e.getMessage()));
            }
        }

        @Override
        public int maxSize() {
            return HEADER_BYTES + BASE_BYTES + CIV_BYTES + TEAMS_BYTES + AI_BYTES;
        }
    };

    private static SkirmishSetup readBase(WireReader in, int players) {
        String map = in.readString(MAX_MAP_BYTES);
        validateMapId(map);
        Level level = pick(Level.values(), in.readUnsignedByte(), Level::code, "level");
        StartResources resources =
                pick(StartResources.values(), in.readUnsignedByte(), StartResources::code, "resources");
        int cap = in.readVarInt(SkirmishSetup.MAX_POPULATION);
        Visibility visibility = pick(Visibility.values(), in.readUnsignedByte(), Visibility::code, "visibility");
        int flags = in.readUnsignedByte();
        if ((flags & ~3) != 0) {
            throw new WireException("unknown setup flags " + flags);
        }
        boolean dayNight = (flags & 1) != 0;
        boolean commanderHero = (flags & 2) != 0;
        int count = in.readUnsignedByte();
        validateCivCount(count, players);
        List<CivId> civs = new ArrayList<>(count);
        for (int slot = 0; slot < count; slot++) {
            civs.add(new CivId(in.readString(CivId.MAX_BYTES)));
        }
        return new SkirmishSetup(map, level, resources, cap, visibility, civs, dayNight, commanderHero);
    }

    private static List<Integer> readTeams(WireReader in, int players) {
        requireCount(in.readUnsignedByte(), players, "teams");
        List<Integer> teams = new ArrayList<>(players);
        for (int slot = 0; slot < players; slot++) {
            int team = in.readUnsignedByte();
            validateTeam(team, players);
            teams.add(team);
        }
        return teams;
    }

    private static List<AiChoice> readAi(WireReader in, int players) {
        int count = players - 1;
        requireCount(in.readUnsignedByte(), count, "computer choices");
        List<AiChoice> ai = new ArrayList<>(count);
        for (int slot = 0; slot < count; slot++) {
            Level level = pick(Level.values(), in.readUnsignedByte(), Level::code, "computer level");
            int code = in.readUnsignedByte();
            Optional<String> id = code == 0
                    ? Optional.empty()
                    : Optional.of(pick(Personality.values(), code, value -> value.code, "computer personality").id);
            ai.add(new AiChoice(level, id));
        }
        return ai;
    }

    private static int sizeCode(int size) {
        return switch (size) {
            case 256 -> 0;
            case 384 -> 1;
            case 512 -> 2;
            default -> throw new IllegalArgumentException("unsupported map size " + size);
        };
    }

    private static int readSize(int code) {
        return switch (code) {
            case 0 -> 256;
            case 1 -> 384;
            case 2 -> 512;
            default -> throw new IllegalArgumentException("unknown map size code " + code);
        };
    }

    private static void validateMapId(String map) {
        if (map.length() > MAX_MAP_BYTES || !MAP_ID.matcher(map).matches()) {
            throw new IllegalArgumentException("expected a namespace:path map id within " + MAX_MAP_BYTES + " bytes");
        }
    }

    private static void validateGeneratorVersion(MapKind mapKind, int version) {
        if (version < 0 || version > 0xFF || (mapKind != MapKind.AUTHORED && version != MapGeneratorVersion.CURRENT)) {
            throw new IllegalArgumentException("unsupported map generator version " + version);
        }
    }

    private static void validatePlayers(int players) {
        if (players != 2 && players != MAX_PLAYERS) {
            throw new IllegalArgumentException("unsupported player count " + players);
        }
    }

    private static void validateCivCount(int count, int players) {
        if (count != 0 && count != 1 && count != players) {
            throw new IllegalArgumentException("expected zero, one or " + players + " civilisations, got " + count);
        }
    }

    private static void validateTeam(int team, int players) {
        if (team < 0 || team >= players) {
            throw new IllegalArgumentException("team " + team + " outside player slot range");
        }
    }

    private static void requireCount(int count, int expected, String what) {
        if (count != expected) {
            throw new IllegalArgumentException("expected " + expected + " " + what + ", got " + count);
        }
    }

    private static <E> E pick(E[] values, int code, ToIntFunction<E> codeOf, String what) {
        for (E value : values) {
            if (codeOf.applyAsInt(value) == code) {
                return value;
            }
        }
        throw new IllegalArgumentException("unknown " + what + " code " + code);
    }
}
