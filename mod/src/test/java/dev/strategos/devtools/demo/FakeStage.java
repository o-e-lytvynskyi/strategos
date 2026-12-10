package dev.strategos.devtools.demo;

import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.MapManifest;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.protocol.Command;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.shared.TemplateId;
import dev.strategos.core.shared.Vec2d;
import dev.strategos.core.sim.CommandResult;
import dev.strategos.core.sim.FullSetupPlan;
import dev.strategos.core.sim.MatchQueries;
import dev.strategos.core.sim.MatchRules;
import dev.strategos.core.sim.TickOutputs;
import dev.strategos.core.sim.ai.Levels;
import dev.strategos.core.sim.map.GeneratedMap;
import dev.strategos.core.sim.map.SeededMaps;
import dev.strategos.core.sim.nav.Material;
import dev.strategos.core.sim.nav.MaterialKind;
import dev.strategos.core.testkit.AiProfileFiles;
import dev.strategos.core.testkit.SimHarness;
import dev.strategos.core.testkit.TreeFixtures;
import dev.strategos.core.testkit.VoxelFixtures;
import dev.strategos.core.testkit.VoxelWorld;
import dev.strategos.mod.server.match.MatchRuntime;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * L1's {@link Stage}: a chapter's script on the core's {@link SimHarness}, no Minecraft world. Flat plots count
 * and drop placed blocks, and generated maps publish the pure terrain into the harness. The time
 * is one harness step after every step call of the script, as the director gives one server tick. It does not cover
 * what needs a level, a server or a player ({@code rt}, {@code level}, {@code server}, {@code player}): they throw
 * {@code UnsupportedOperationException("not in the fake")}; commands to the server are recorded, never run.
 */
final class FakeStage implements Stage {
    /** The ground's height in the harness: the first free block above it. */
    static final int FLOOR = 1;

    /** The ground's height when the script dug a pond: deep enough for water two blocks down, as a naval cell needs. */
    static final int LAKE_GROUND = 4;

    private static final Map<String, Short> RIVER_CLASSES = Map.of(
            "minecraft:air", VoxelFixtures.AIR,
            "minecraft:stone", VoxelFixtures.SOLID,
            "minecraft:dirt", VoxelFixtures.SOLID,
            "minecraft:grass_block", VoxelFixtures.SOLID,
            "minecraft:oak_log", VoxelFixtures.SOLID,
            "minecraft:oak_leaves", VoxelFixtures.LEAVES,
            "minecraft:sweet_berry_bush", VoxelFixtures.BUSH,
            "minecraft:water", VoxelFixtures.WATER);
    private static final Map<String, Material> RIVER_YIELDS = Map.of(
            "minecraft:stone", new Material(MaterialKind.STONE, "stone", "rock", 5_000),
            "minecraft:oak_log", new Material(MaterialKind.LOG, "wood", "tree", 20_000),
            "minecraft:sweet_berry_bush", new Material(MaterialKind.FORAGE, "food", "fruit", 60_000));

    private final TemplateSet templates = TemplateSet.builtin();
    private final List<Consumer<TickOutputs>> listeners = new ArrayList<>();
    private final List<String> commands = new ArrayList<>();
    private final List<int[]> trees = new ArrayList<>();
    /** The water the script placed, plot (dx, dy, dz): a pond dug below the plot's floor needs ground to dig in. */
    private final List<int[]> water = new ArrayList<>();

    private int blocks;
    private int size = DemoStage.SIZE;
    private int floorY = FLOOR;
    private @Nullable GeneratedMap generated;
    private @Nullable SimHarness harness;
    private boolean stepped;

    /** Runs {@code chapter}'s script to its end, or until a step throws. */
    static FakeStage run(DemoChapter chapter) {
        FakeStage stage = new FakeStage();
        DemoScript script = new DemoScript();
        chapter.script(script);
        for (DemoScript.Step step : script.steps) {
            int tick = 0;
            boolean done;
            do {
                try {
                    done = step.tick(stage, tick++);
                } catch (RuntimeException e) {
                    throw new IllegalStateException(e.getMessage() + "; " + stage.report(), e);
                }
                stage.advance();
            } while (!done);
        }
        return stage;
    }

    /** One tick of the match, if there is one; its outputs go to the listeners. */
    void advance() {
        if (harness != null) {
            TickOutputs out = harness.step();
            stepped = true;
            listeners.forEach(l -> l.accept(out));
        }
    }

    /** What a failed script's reader needs: the stage at a glance and the match's refusals. */
    private String report() {
        SimHarness h = harness;
        if (h == null) {
            return "no match";
        }
        List<String> refused = new ArrayList<>();
        for (CommandResult r : h.events(CommandResult.class)) {
            if (r.rejected() > 0) {
                refused.add(r.kind() + " " + r.firstReason());
            }
        }
        return (stepped ? describe() : "not stepped") + "; refused " + refused;
    }

    /** The harness the match runs on. */
    SimHarness harness() {
        return Objects.requireNonNull(harness, "no match was made");
    }

    /** The server commands the script gave (titles, sprints), in order. */
    List<String> commands() {
        return commands;
    }

    /** How many blocks the script placed, counting every cell of a fill. */
    int blocks() {
        return blocks;
    }

    @Override
    public BlockPos centre() {
        return new BlockPos(0, floor(), 0);
    }

    @Override
    public int floor() {
        return floorY;
    }

    @Override
    public void block(int dx, int dy, int dz, BlockState state) {
        blocks++;
        if (state.is(Blocks.WATER)) {
            water.add(new int[] {dx, dy, dz});
        }
    }

    @Override
    public void fill(int x0, int y0, int z0, int x1, int y1, int z1, BlockState state) {
        blocks += (Math.abs(x1 - x0) + 1) * (Math.abs(y1 - y0) + 1) * (Math.abs(z1 - z0) + 1);
        if (state.is(Blocks.WATER)) {
            for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) {
                for (int y = Math.min(y0, y1); y <= Math.max(y0, y1); y++) {
                    for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++) {
                        water.add(new int[] {x, y, z});
                    }
                }
            }
        }
    }

    @Override
    public void oak(int dx, int dz, int trunk) {
        blocks += trunk + 9;
        trees.add(new int[] {dx, dz});
    }

    @Override
    public void bush(int dx, int dz) {
        blocks++;
    }

    @Override
    public void match() {
        match(DemoStage.SIZE);
    }

    @Override
    public void match(int size) {
        make(size, false);
    }

    @Override
    public void fogMatch() {
        make(DemoStage.SIZE, true);
    }

    @Override
    public void startGeneratedMatch(FullSetup setup) {
        if (harness != null) {
            throw new IllegalStateException("the chapter made its match twice");
        }
        FullSetupPlan plan = FullSetupPlan.create(setup, MatchRules.DEFAULTS, templates);
        GeneratedMap river = SeededMaps.generate(
                plan.generation().orElseThrow(),
                templates,
                RIVER_YIELDS,
                RIVER_CLASSES,
                plan.rules().economy());
        MapManifest manifest = river.manifest();
        size = manifest.sizeX();
        int minY = manifest.minY();
        floorY = minY + manifest.startSlots().getFirst().y();
        SimHarness h = SimHarness.builder()
                .size(size, manifest.sizeZ())
                .yBand(minY, minY + manifest.height() - 1, floorY)
                .factions(setup.players())
                .seed(setup.seed())
                .starts(manifest.startSlots())
                .templates(templates)
                .rules(plan.rules())
                .build();
        h.publishAll(riverTerrain(river));
        h.step();
        String script = skirmishProfile("");
        var scripts = FullSetupPlan.levelScripts(templates, (profile, personality) -> script);
        for (Command command : plan.commands(null, manifest, templates, scripts)) {
            h.submit(PlayerSlot.ADMIN, command);
        }
        generated = river;
        harness = h;
    }

    @Override
    public boolean generatedMatchReady() {
        return generated != null && stepped;
    }

    GeneratedMap generatedMap() {
        return Objects.requireNonNull(generated, "no generated map");
    }

    private static VoxelWorld riverTerrain(GeneratedMap river) {
        MapManifest manifest = river.manifest();
        var blocks = manifest.palette().stream().map(s -> s.split("\\[", 2)[0]).toList();
        VoxelWorld world = new VoxelWorld(manifest.sizeX(), manifest.height(), manifest.sizeZ());
        for (int x = 0; x < world.sizeX(); x++) {
            for (int z = 0; z < world.sizeZ(); z++) {
                for (int y = 0; y < world.height(); y++) {
                    String id = blocks.get(river.indexAt(x, y, z));
                    world.set(x, y, z, Objects.requireNonNull(RIVER_CLASSES.get(id), id));
                    Material material = RIVER_YIELDS.get(id);
                    if (material != null) {
                        world.material(x, y, z, material);
                    }
                }
            }
        }
        return world;
    }

    private void make(int side, boolean fog) {
        if (harness != null) {
            throw new IllegalStateException("the chapter made its match twice");
        }
        size = side;
        int ground = water.isEmpty() ? FLOOR : LAKE_GROUND;
        floorY = ground;
        SimHarness h = SimHarness.builder()
                .size(side, side)
                .yBand(0, 31, ground)
                .factions(2)
                .templates(templates)
                .rules(MatchRules.DEFAULTS.withPlay(DemoStage.rules(fog)))
                .build();
        VoxelWorld land = VoxelFixtures.flat(side, side, 32, ground);
        for (int[] tree : trees) { // the oaks the script stood before its match: real wood for the computer to find
            TreeFixtures.draw(land, TreeFixtures.Species.OAK, (int) x(tree[0]), ground, (int) z(tree[1]));
        }
        for (int[] w : water) {
            land.set((int) x(w[0]), ground + w[1], (int) z(w[2]), VoxelFixtures.WATER);
        }
        h.publishAll(land);
        harness = h;
    }

    @Override
    public void listen(Consumer<TickOutputs> listener) {
        listeners.add(listener);
    }

    @Override
    public @Nullable MatchQueries queries() {
        return harness == null || !stepped ? null : harness.queries();
    }

    @Override
    public MatchQueries q() {
        return Objects.requireNonNull(queries(), "the match does not step yet");
    }

    @Override
    public double x(double dx) {
        return size / 2.0 + dx;
    }

    @Override
    public double z(double dz) {
        return size / 2.0 + dz;
    }

    @Override
    public void admin(Command command) {
        harness().submit(PlayerSlot.ADMIN, command);
    }

    @Override
    public void order(int faction, Command command) {
        harness().submit(new PlayerSlot(faction), command);
    }

    @Override
    public int[] corner(TemplateId template, double dx, double dz) {
        UnitTemplate t = Objects.requireNonNull(templates.byId(template), template.value());
        Blueprint bp = Objects.requireNonNull(templates.blueprint(t.netIndex()), template.value());
        return new int[] {(int) Math.floor(x(dx)) - bp.sizeX() / 2, (int) Math.floor(z(dz)) - bp.sizeZ() / 2};
    }

    @Override
    public void command(String command) {
        commands.add(command);
    }

    @Override
    public MatchRuntime rt() {
        throw new UnsupportedOperationException("not in the fake");
    }

    @Override
    public ServerLevel level() {
        throw new UnsupportedOperationException("not in the fake");
    }

    @Override
    public MinecraftServer server() {
        throw new UnsupportedOperationException("not in the fake");
    }

    @Override
    public String skirmishScript(String level, String opening, String personality) {
        return Levels.resolve(skirmishProfile(personality), level, opening, personality);
    }

    private static String skirmishProfile(String personality) {
        var skirmish = Objects.requireNonNull(
                FakeStage.class.getResource("/data/strategos/strategos/ai/skirmish.json"), "the shipped skirmish");
        Path data;
        try {
            data = Path.of(skirmish.toURI()).getParent().getParent(); // ai, then the strategy folder
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
        return AiProfileFiles.script(data, Levels.PROFILE, personality);
    }

    @Override
    public ServerPlayer player() {
        throw new UnsupportedOperationException("not in the fake");
    }

    /** The plot's point, for a test's own look at the state. */
    Vec2d point(double dx, double dz) {
        return at(dx, dz);
    }
}
