package dev.strategos.mod.server.content;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.strategos.core.content.Blueprint;
import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.RawCiv;
import dev.strategos.core.content.RawTech;
import dev.strategos.core.content.RawTemplate;
import dev.strategos.core.content.TechDef;
import dev.strategos.core.content.TechIdTable;
import dev.strategos.core.content.TemplateCompiler;
import dev.strategos.core.content.TemplateIdTable;
import dev.strategos.core.content.TemplateProblem;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.UnitTemplate;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.MatchCore;
import dev.strategos.core.sim.MatchLifecycle;
import dev.strategos.core.sim.civ.RuleCatalogue;
import dev.strategos.mod.server.match.MatchRuntime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * The server's templates (DATA-03, ADR-0012): the set running matches use and new ones start with, the session's
 * append-only id table, and the problems of the last load. A load whose set has errors, or that drops the template of
 * a live unit, building, queued product or resource node, is refused, and the set stays; a good one goes to every match as a {@link
 * ContentSwap} at its next tick boundary. Before data packs load it holds the bundled set the core has built in.
 * Server thread only.
 */
public final class ServerTemplates {
    private TemplateSet set = TemplateSet.builtin();
    private TechIdTable techTable = new TechIdTable(
            TemplateSet.builtin().techs().stream().map(TechDef::id).toList());
    private TemplateIdTable table = new TemplateIdTable(
            TemplateSet.builtin().all().stream().map(UnitTemplate::id).toList());
    private List<TemplateProblem> problems = List.of();
    private String outcome = "the bundled set; no data pack loaded yet";
    private long loads;

    /** What a load did: whether its set is now the server's, why not, and every problem it found. */
    public record Outcome(boolean accepted, String message, List<TemplateProblem> problems) {}

    public TemplateSet set() {
        return set;
    }

    public TemplateIdTable table() {
        return table;
    }

    /** The session's append-only tech ids (row 20), kept across reloads as {@link #table()} is. */
    public TechIdTable techTable() {
        return techTable;
    }

    /** The last load's problems: its errors when it was refused, its warnings when not. */
    public List<TemplateProblem> problems() {
        return problems;
    }

    /** What the last load did, in words. */
    public String outcome() {
        return outcome;
    }

    /** Loads so far, refused ones included. */
    public long loads() {
        return loads;
    }

    /**
     * Compiles {@code raws} against the session's id table, lints the set and, when it is good and no running match
     * holds a reference the new set cannot preserve, makes it the server's and queues its swap in every match.
     */
    public Outcome load(
            List<RawTemplate> raws,
            List<RawTech> techs,
            List<TemplateProblem> readProblems,
            RegistryAccess registries,
            Collection<MatchRuntime> matches,
            Map<String, Blueprint> blueprints) {
        return load(raws, techs, List.of(), readProblems, registries, matches, blueprints);
    }

    /** As above, with the civilisations (CIV-01): none means the implied default. */
    public Outcome load(
            List<RawTemplate> raws,
            List<RawTech> techs,
            List<RawCiv> civs,
            List<TemplateProblem> readProblems,
            RegistryAccess registries,
            Collection<MatchRuntime> matches,
            Map<String, Blueprint> blueprints) {
        return load(raws, techs, civs, readProblems, registries, matches, blueprints, set -> List.of());
    }

    public Outcome load(
            List<RawTemplate> raws,
            List<RawTech> techs,
            List<RawCiv> civs,
            List<TemplateProblem> readProblems,
            RegistryAccess registries,
            Collection<MatchRuntime> matches,
            Map<String, Blueprint> blueprints,
            Function<TemplateSet, List<TemplateProblem>> scenarioLint) {
        loads++;
        TemplateCompiler.Result result = TemplateCompiler.compile(raws, techs, civs, table, techTable, blueprints);
        List<TemplateProblem> found = new ArrayList<>(readProblems);
        found.addAll(result.problems());
        found.addAll(TemplateLint.check(result.set(), registries, t -> fileOf(raws, t), t -> techFileOf(techs, t)));
        found.addAll(scenarioLint.apply(result.set()));
        found.addAll(treasureBlocks(result.set(), raws));
        for (CivDef civ : result.set().civs()) { // an unknown rule id or bad parameters never load (CIV-05)
            found.addAll(RuleCatalogue.DEFAULT.problems(civ, civFileOf(civs, civ)));
        }
        long errors = found.stream()
                .filter(p -> p.severity() == TemplateProblem.Severity.ERROR)
                .count();
        if (errors > 0) {
            return refuse(found, errors + " template error" + (errors == 1 ? "" : "s") + "; the set stays " + set);
        }
        String used = usedButMissing(result.set(), matches);
        if (used != null) {
            found.add(TemplateProblem.error("", "", used));
            return refuse(found, used + "; the set stays " + set);
        }
        set = result.set();
        table = result.table();
        techTable = result.techTable();
        problems = List.copyOf(found);
        outcome = "loaded " + set + " from " + raws.size() + " files";
        for (MatchRuntime rt : matches) {
            if (usesTemplates(rt)) {
                rt.queueSwap(new ContentSwap(set));
            }
        }
        return new Outcome(true, outcome, problems);
    }

    private Outcome refuse(List<TemplateProblem> found, String why) {
        problems = List.copyOf(found);
        outcome = "refused: " + why;
        return new Outcome(false, outcome, problems);
    }

    /** The first in-use template that {@code next} lacks, in words; null when none. */
    private static @Nullable String usedButMissing(TemplateSet next, Collection<MatchRuntime> matches) {
        for (MatchRuntime rt : matches) {
            MatchCore core = rt.core();
            if (core == null || !usesTemplates(rt)) {
                continue;
            }
            String problem = core.queries().templateSwapProblem(next);
            if (problem != null) {
                return problem + " in match " + rt.id().value();
            }
        }
        return null;
    }

    private static String civFileOf(List<RawCiv> civs, CivDef civ) {
        for (RawCiv raw : civs) {
            if (raw.id().equals(civ.id())) {
                return raw.file();
            }
        }
        return civ.id().value();
    }

    private static String techFileOf(List<RawTech> techs, TechDef t) {
        for (RawTech raw : techs) {
            if (raw.id().equals(t.id())) {
                return raw.file();
            }
        }
        return t.id().value();
    }

    private static boolean usesTemplates(MatchRuntime rt) {
        return rt.lifecycle() != MatchLifecycle.ENDED
                && rt.lifecycle() != MatchLifecycle.FAULTED
                && rt.lifecycle() != MatchLifecycle.DISPOSED;
    }

    /** Validates each treasure template's {@code Treasure/block} against {@link BuiltInRegistries#BLOCK}. */
    private static List<TemplateProblem> treasureBlocks(TemplateSet compiled, List<RawTemplate> raws) {
        var blockPath = compiled.tokenPaths().byPath("Treasure/block");
        if (blockPath == null) {
            return List.of();
        }
        List<TemplateProblem> found = new ArrayList<>();
        for (UnitTemplate t : compiled.all()) {
            String block = compiled.text(t.netIndex(), blockPath.id());
            if (block == null) {
                continue;
            }
            String file = fileOf(raws, t);
            ResourceLocation key = ResourceLocation.tryParse(block);
            if (key == null || !BuiltInRegistries.BLOCK.containsKey(key)) {
                found.add(TemplateProblem.error(file, "/Treasure/block", "unknown block '" + block + "'"));
                continue;
            }
            BlockState state;
            try {
                state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), block, false)
                        .blockState();
            } catch (CommandSyntaxException e) {
                found.add(TemplateProblem.error(file, "/Treasure/block", "not a block state: " + block));
                continue;
            }
            if (state.isAir()) {
                found.add(TemplateProblem.error(file, "/Treasure/block", "treasure marker block cannot be air"));
            }
        }
        return found;
    }

    private static String fileOf(List<RawTemplate> raws, UnitTemplate t) {
        for (RawTemplate raw : raws) {
            if (raw.id().equals(t.id())) {
                return raw.file();
            }
        }
        return t.id().value();
    }
}
