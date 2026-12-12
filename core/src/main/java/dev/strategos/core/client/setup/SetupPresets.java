package dev.strategos.core.client.setup;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.FullSetup.AiChoice;
import dev.strategos.core.protocol.FullSetup.MapKind;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.protocol.SkirmishSetup.Level;
import dev.strategos.core.protocol.SkirmishSetup.StartResources;
import dev.strategos.core.protocol.SkirmishSetup.Visibility;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.CoreApi;
import dev.strategos.core.shared.Victory;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

/** Named user presets in a versioned JSON file for each profile. The caller supplies the trusted config directory. */
@CoreApi
public final class SetupPresets {
    private static final int VERSION = 1;
    private static final int MAX_PRESETS = 32;
    private static final int MAX_NAME_BYTES = 64;
    private static final int MAX_FILE_BYTES = 1 << 20;
    private static final int MAX_ARRAY_ENTRIES = 4;
    private static final int MAX_JSON_DEPTH = 5;
    private static final Gson JSON =
            new GsonBuilder().serializeNulls().setPrettyPrinting().create();

    private SetupPresets() {}

    /** The immutable snapshot of usable presets and the names of entries that could not be loaded. */
    @CoreApi
    public record Loaded(Map<String, FullSetup> presets, List<String> skipped) {
        public Loaded {
            presets = Collections.unmodifiableMap(new TreeMap<>(presets));
            skipped = List.copyOf(skipped);
        }
    }

    /** Returns an immutable snapshot. A profile with no file has no presets. */
    public static Map<String, FullSetup> load(Path configRoot, UUID profile) throws IOException {
        return loadWithReport(configRoot, profile).presets();
    }

    /** Reads valid presets and reports skipped entries. Invalid file structure is reported as an I/O error. */
    public static Loaded loadWithReport(Path configRoot, UUID profile) throws IOException {
        Path file = profileFile(configRoot, profile);
        byte[] bytes;
        try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            bytes = in.readNBytes(MAX_FILE_BYTES + 1);
        } catch (NoSuchFileException e) {
            return new Loaded(Map.of(), List.of());
        }
        if (bytes.length > MAX_FILE_BYTES) {
            throw new IOException("setup presets exceed " + MAX_FILE_BYTES + " bytes: " + file);
        }
        try {
            String text = StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            validateJsonLexemes(text);
            try (JsonReader in = new JsonReader(new StringReader(text))) {
                JsonObject root = readValue(in, 0).getAsJsonObject();
                if (in.peek() != JsonToken.END_DOCUMENT) {
                    throw new IllegalArgumentException("trailing content");
                }
                requireKeys(root, "version", "presets");
                if (integer(field(root, "version")) != VERSION) {
                    throw new IllegalArgumentException("unknown preset file version");
                }
                Map<String, FullSetup> presets = new TreeMap<>();
                List<String> skipped = new ArrayList<>();
                JsonObject values = field(root, "presets").getAsJsonObject();
                for (var entry : values.entrySet()) {
                    String name = entry.getKey();
                    try {
                        validateName(name);
                        presets.put(name, readSetup(entry.getValue().getAsJsonObject()));
                    } catch (IllegalArgumentException
                            | JsonParseException
                            | IllegalStateException
                            | ClassCastException e) {
                        skipped.add(name);
                    }
                }
                return new Loaded(presets, skipped);
            }
        } catch (IOException | IllegalArgumentException | JsonParseException | IllegalStateException e) {
            throw new IOException("invalid setup presets in " + file, e);
        }
    }

    /**
     * Inserts or replaces one named preset, preserving other valid entries and dropping skipped entries.
     * Invalid file structure is reported without touching the profile file.
     * Concurrent saves in this JVM serialize the read/modify/replace operation.
     */
    public static void save(Path configRoot, UUID profile, String name, FullSetup setup) throws IOException {
        save(
                configRoot,
                profile,
                name,
                setup,
                (source, target) -> Files.move(
                        source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
    }

    @FunctionalInterface
    interface AtomicReplace {
        void move(Path source, Path target) throws IOException;
    }

    static synchronized void save(Path configRoot, UUID profile, String name, FullSetup setup, AtomicReplace replace)
            throws IOException {
        validateName(name);
        Objects.requireNonNull(setup);
        Map<String, FullSetup> presets = new TreeMap<>(load(configRoot, profile));
        presets.put(name, setup);
        if (presets.size() > MAX_PRESETS) {
            throw new IllegalArgumentException("at most " + MAX_PRESETS + " setup presets per profile");
        }
        JsonObject entries = new JsonObject();
        presets.forEach((key, value) -> entries.add(key, writeSetup(value)));
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.add("presets", entries);
        byte[] bytes = (JSON.toJson(root) + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_FILE_BYTES) {
            throw new IOException("setup presets exceed " + MAX_FILE_BYTES + " bytes");
        }

        Files.createDirectories(configRoot);
        Path temporary = Files.createTempFile(configRoot, profile + "-", ".tmp");
        try {
            Files.write(temporary, bytes);
            replace.move(temporary, profileFile(configRoot, profile));
        } catch (IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private static Path profileFile(Path root, UUID profile) {
        return root.resolve(Objects.requireNonNull(profile) + ".json");
    }

    private static void validateName(String name) {
        if (name.isEmpty()
                || name.length() > MAX_NAME_BYTES
                || !StandardCharsets.UTF_8.newEncoder().canEncode(name)
                || name.getBytes(StandardCharsets.UTF_8).length > MAX_NAME_BYTES) {
            throw new IllegalArgumentException("preset name must have 1 to " + MAX_NAME_BYTES + " UTF-8 bytes");
        }
    }

    private static FullSetup readSetup(JsonObject object) {
        JsonObject check = object.deepCopy();
        check.remove("commanderHero");
        check.remove("diplomacy");
        check.remove("sharedVision");
        requireKeys(
                check,
                "map",
                "level",
                "resources",
                "populationCap",
                "visibility",
                "civs",
                "dayNight",
                "mapKind",
                "size",
                "seed",
                "generatorVersion",
                "players",
                "victory",
                "teams",
                "ai");
        List<CivId> civs = new ArrayList<>();
        for (JsonElement civ : field(object, "civs").getAsJsonArray()) {
            civs.add(new CivId(string(civ)));
        }
        JsonElement dayNight = field(object, "dayNight");
        if (!(dayNight instanceof JsonPrimitive primitive) || !primitive.isBoolean()) {
            throw new IllegalArgumentException("expected a dayNight boolean");
        }
        boolean commanderHero = false;
        if (object.has("commanderHero")) {
            JsonElement heroEl = object.get("commanderHero");
            if (!(heroEl instanceof JsonPrimitive heroPrim) || !heroPrim.isBoolean()) {
                throw new IllegalArgumentException("expected a commanderHero boolean");
            }
            commanderHero = heroPrim.getAsBoolean();
        }
        boolean openDiplomacy = false; // absent in a preset saved before MATCH-11: teams locked
        if (object.has("diplomacy")) {
            String mode = string(object.get("diplomacy"));
            if (!mode.equals("open") && !mode.equals("locked")) {
                throw new IllegalArgumentException("expected diplomacy locked or open");
            }
            openDiplomacy = mode.equals("open");
        }
        boolean techVision = false; // absent in a preset saved before the option: allies share sight from the start
        if (object.has("sharedVision")) {
            String mode = string(object.get("sharedVision"));
            if (!mode.equals("technology") && !mode.equals("start")) {
                throw new IllegalArgumentException("expected sharedVision start or technology");
            }
            techVision = mode.equals("technology");
        }
        SkirmishSetup base = new SkirmishSetup(
                string(field(object, "map")),
                byId(Level.values(), SetupPresets::enumId, field(object, "level")),
                byId(StartResources.values(), SetupPresets::enumId, field(object, "resources")),
                integer(field(object, "populationCap")),
                byId(Visibility.values(), SetupPresets::enumId, field(object, "visibility")),
                civs,
                primitive.getAsBoolean(),
                commanderHero,
                openDiplomacy,
                techVision);
        List<Integer> teams = new ArrayList<>();
        for (JsonElement team : field(object, "teams").getAsJsonArray()) {
            teams.add(integer(team));
        }
        List<AiChoice> choices = new ArrayList<>();
        for (JsonElement entry : field(object, "ai").getAsJsonArray()) {
            JsonObject ai = entry.getAsJsonObject();
            requireKeys(ai, "level", "personality");
            JsonElement personality = field(ai, "personality");
            choices.add(new AiChoice(
                    byId(Level.values(), SetupPresets::enumId, field(ai, "level")),
                    personality.isJsonNull() ? Optional.empty() : Optional.of(string(personality))));
        }
        return new FullSetup(
                base,
                byId(MapKind.values(), MapKind::id, field(object, "mapKind")),
                integer(field(object, "size")),
                Long.parseLong(string(field(object, "seed"))),
                integer(field(object, "generatorVersion")),
                integer(field(object, "players")),
                victory(field(object, "victory")),
                teams,
                choices);
    }

    private static JsonObject writeSetup(FullSetup setup) {
        JsonObject object = new JsonObject();
        SkirmishSetup base = setup.base();
        object.addProperty("map", base.map());
        object.addProperty("level", enumId(base.level()));
        object.addProperty("resources", enumId(base.resources()));
        object.addProperty("populationCap", base.populationCap());
        object.addProperty("visibility", enumId(base.visibility()));
        JsonArray civs = new JsonArray();
        base.civs().forEach(civ -> civs.add(civ.value()));
        object.add("civs", civs);
        object.addProperty("dayNight", base.dayNight());
        object.addProperty("commanderHero", base.commanderHero());
        if (base.openDiplomacy()) { // written only when not the default, so a locked preset stays as it was
            object.addProperty("diplomacy", "open");
        }
        if (base.techVision()) { // likewise: a start preset stays as it was
            object.addProperty("sharedVision", "technology");
        }
        object.addProperty("mapKind", setup.mapKind().id());
        object.addProperty("size", setup.size());
        // A decimal string preserves every seed in editors whose JSON numbers are floating-point.
        object.addProperty("seed", Long.toString(setup.seed()));
        object.addProperty("generatorVersion", setup.generatorVersion());
        object.addProperty("players", setup.players());
        object.addProperty("victory", setup.victory().id());
        JsonArray teams = new JsonArray();
        setup.teams().forEach(teams::add);
        object.add("teams", teams);
        JsonArray choices = new JsonArray();
        for (AiChoice choice : setup.ai()) {
            JsonObject ai = new JsonObject();
            ai.addProperty("level", enumId(choice.level()));
            ai.add(
                    "personality",
                    choice.personalityId().<JsonElement>map(JsonPrimitive::new).orElse(JsonNull.INSTANCE));
            choices.add(ai);
        }
        object.add("ai", choices);
        return object;
    }

    private static String enumId(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static Victory victory(JsonElement element) {
        try {
            return Victory.of(string(element));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown setup option", e);
        }
    }

    private static <E> E byId(E[] values, Function<E, String> idOf, JsonElement element) {
        String id = string(element);
        for (E value : values) {
            if (idOf.apply(value).equals(id)) {
                return value;
            }
        }
        throw new IllegalArgumentException("unknown setup option");
    }

    private static void requireKeys(JsonObject object, String... names) {
        if (!object.keySet().equals(new LinkedHashSet<>(Arrays.asList(names)))) {
            throw new IllegalArgumentException("incorrect preset fields: expected " + String.join(", ", names));
        }
    }

    private static JsonElement field(JsonObject object, String name) {
        JsonElement value = object.get(name);
        if (value == null) {
            throw new IllegalArgumentException("missing " + name);
        }
        return value;
    }

    private static String string(JsonElement element) {
        if (element instanceof JsonPrimitive value && value.isString()) {
            return value.getAsString();
        }
        throw new IllegalArgumentException("expected a string");
    }

    private static int integer(JsonElement element) {
        if (element instanceof JsonPrimitive value && value.isNumber()) {
            return Integer.parseInt(value.getAsString());
        }
        throw new IllegalArgumentException("expected an integer");
    }

    // Minecraft ships Gson 2.10.1. Its non-lenient reader still accepts unescaped controls and
    // mixed-case literals.
    private static void validateJsonLexemes(String text) {
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (quoted && c == '\\') {
                i++;
                if (i == text.length() || "\"\\/bfnrtu".indexOf(text.charAt(i)) < 0) {
                    throw new IllegalArgumentException("invalid JSON escape");
                }
            } else if ((quoted && c < ' ') || (!quoted && c >= 'A' && c <= 'Z')) {
                throw new IllegalArgumentException("invalid JSON literal or unescaped control");
            }
        }
    }

    private static JsonElement readValue(JsonReader in, int depth) throws IOException {
        if (depth > MAX_JSON_DEPTH) {
            throw new IllegalArgumentException("preset JSON is nested too deeply");
        }
        return switch (in.peek()) {
            case BEGIN_OBJECT -> readObject(in, depth);
            case BEGIN_ARRAY -> readArray(in, depth);
            case STRING -> new JsonPrimitive(in.nextString());
            // Preserve the number's text until its field can validate the integer range and syntax.
            case NUMBER -> JsonParser.parseString(in.nextString());
            case BOOLEAN -> new JsonPrimitive(in.nextBoolean());
            case NULL -> {
                in.nextNull();
                yield JsonNull.INSTANCE;
            }
            default -> throw new IllegalArgumentException("expected a JSON value");
        };
    }

    private static JsonObject readObject(JsonReader in, int depth) throws IOException {
        JsonObject object = new JsonObject();
        in.beginObject();
        while (in.hasNext()) {
            if (object.size() == MAX_PRESETS) {
                throw new IllegalArgumentException("too many entries in a preset object");
            }
            String key = in.nextName();
            if (object.has(key)) {
                throw new IllegalArgumentException("duplicate JSON key");
            }
            object.add(key, readValue(in, depth + 1));
        }
        in.endObject();
        return object;
    }

    private static JsonArray readArray(JsonReader in, int depth) throws IOException {
        JsonArray array = new JsonArray();
        in.beginArray();
        while (in.hasNext()) {
            if (array.size() == MAX_ARRAY_ENTRIES) {
                throw new IllegalArgumentException("too many entries in a preset array");
            }
            array.add(readValue(in, depth + 1));
        }
        in.endArray();
        return array;
    }
}
