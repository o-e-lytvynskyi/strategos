package dev.strategos.mod.client.menu;

import dev.strategos.core.client.setup.SetupPresets;
import dev.strategos.core.protocol.FullSetup;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.core.shared.MapGeneratorVersion;
import dev.strategos.core.shared.Victory;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A setup draft. Raw input survives page changes; only a validated, immutable selection can launch or be saved. */
final class FullSetupEditor {
    String authoredMap = "";
    private String customId = "";
    private boolean customMap;
    String seed = "";
    FullSetup.MapKind mapKind = FullSetup.DEFAULTS.mapKind();
    Victory victory = FullSetup.DEFAULTS.victory();
    SkirmishSetup.StartResources resources = SkirmishSetup.DEFAULTS.resources();
    SkirmishSetup.Visibility visibility = SkirmishSetup.DEFAULTS.visibility();
    int size;
    int population;
    boolean dayNight;
    boolean commanderHero;
    boolean openDiplomacy;
    boolean techVision;
    private String generatedBaseMap = "";
    private int generatorVersion;
    private int players;
    // Keep choices for hidden slots in the draft. Empty and shared civilisations keep their wire representation.
    private List<CivId> civs = List.of();
    private final List<Integer> teams = new ArrayList<>();
    private final List<FullSetup.AiChoice> computers = new ArrayList<>();

    FullSetupEditor() {
        load(FullSetup.DEFAULTS);
    }

    void load(FullSetup selection) {
        SkirmishSetup base = selection.base();
        authoredMap = base.map();
        String normalised =
                authoredMap.equals(SkirmishSetup.TEAM_SKIRMISH) ? SkirmishSetup.FIRST_SKIRMISH : authoredMap;
        customMap = !knownMaps().contains(normalised);
        customId = customMap ? authoredMap : "";
        generatedBaseMap = base.map();
        seed = Long.toString(selection.seed());
        mapKind = selection.mapKind();
        generatorVersion = selection.generatorVersion();
        victory = selection.victory();
        size = selection.size();
        resources = base.resources();
        population = base.populationCap();
        visibility = base.visibility();
        dayNight = base.dayNight();
        commanderHero = base.commanderHero();
        openDiplomacy = base.openDiplomacy();
        techVision = base.techVision();
        players = selection.players();
        civs = base.civs();
        if (civs.size() > 1) {
            var expanded = new ArrayList<>(civs);
            while (expanded.size() < FullSetup.MAX_PLAYERS) {
                expanded.add(CivId.DEFAULT);
            }
            civs = expanded;
        }
        teams.clear();
        teams.addAll(selection.teams());
        computers.clear();
        computers.addAll(selection.ai());
        for (int slot = players; slot < FullSetup.MAX_PLAYERS; slot++) {
            teams.add(slot);
            computers.add(FullSetup.DEFAULTS.ai().getFirst());
        }
    }

    int players() {
        return players;
    }

    void setPlayers(int count) {
        if (count != 2 && count != FullSetup.MAX_PLAYERS) {
            throw new IllegalArgumentException("a skirmish has two or four players");
        }
        if (count == players) {
            return;
        }
        players = count;
        authoredMap = resizedMap(authoredMap, count);
        generatedBaseMap = resizedMap(generatedBaseMap, count);
    }

    /** The choice that shows the free-text map id: any exported, imported or data-pack map. */
    static final String CUSTOM = "custom";

    private static List<String> knownMaps() {
        return List.of(SkirmishSetup.FIRST_SKIRMISH, SkirmishSetup.LAKESIDE);
    }

    /**
     * The authored maps the setup screen offers: the first skirmish (which the player count turns into the team
     * skirmish at four), the lake map (whose four starts serve two players or four), and {@link #CUSTOM}.
     */
    List<String> authoredChoices() {
        List<String> choices = new ArrayList<>(knownMaps());
        choices.add(CUSTOM);
        return choices;
    }

    /** The current choice: a known map (the team skirmish is the first skirmish), or {@link #CUSTOM}. */
    String authoredChoice() {
        if (customMap) {
            return CUSTOM;
        }
        return authoredMap.equals(SkirmishSetup.TEAM_SKIRMISH) ? SkirmishSetup.FIRST_SKIRMISH : authoredMap;
    }

    /** Picks a choice of {@link #authoredChoices}; custom brings back the last custom id typed or loaded. */
    void chooseAuthored(String choice) {
        if (choice.equals(CUSTOM)) {
            customMap = true;
            authoredMap = customId;
            return;
        }
        customMap = false;
        authoredMap = resizedMap(choice, players);
    }

    /** The custom id as typed: kept as it is, validated when the setup is built (the map id's pattern). */
    void typeCustom(String id) {
        customMap = true;
        customId = id;
        authoredMap = id;
    }

    String customId() {
        return customId;
    }

    boolean custom() {
        return customMap;
    }

    private static String resizedMap(String map, int count) {
        if (map.equals(SkirmishSetup.FIRST_SKIRMISH) || map.equals(SkirmishSetup.TEAM_SKIRMISH)) {
            return count == 2 ? SkirmishSetup.FIRST_SKIRMISH : SkirmishSetup.TEAM_SKIRMISH;
        }
        return map;
    }

    CivId civ(int slot) {
        return civs.isEmpty() ? CivId.DEFAULT : civs.get(civs.size() == 1 ? 0 : slot);
    }

    void setCiv(int slot, CivId civilisation) {
        List<CivId> expanded = new ArrayList<>(FullSetup.MAX_PLAYERS);
        for (int i = 0; i < FullSetup.MAX_PLAYERS; i++) {
            expanded.add(i == slot ? civilisation : civ(i));
        }
        civs = expanded.stream().allMatch(CivId.DEFAULT::equals) ? List.of() : List.copyOf(expanded);
    }

    int team(int slot) {
        int team = teams.get(slot);
        return team < players ? team : slot;
    }

    void setTeam(int slot, int team) {
        teams.set(slot, team);
    }

    FullSetup.AiChoice ai(int slot) {
        return computers.get(slot - 1);
    }

    void setAi(int slot, FullSetup.AiChoice choice) {
        computers.set(slot - 1, choice);
    }

    Victory baseVictory() {
        if (victory.hasConquest()) {
            return Victory.CONQUEST;
        }
        if (victory.hasCivicCentre()) {
            return Victory.CIVIC_CENTRE;
        }
        return Victory.NONE;
    }

    void setBaseVictory(Victory base) {
        victory = victory.with(Victory.Flag.CONQUEST, base.hasConquest())
                .with(Victory.Flag.CIVIC_CENTRE, base.hasCivicCentre());
    }

    boolean wonder() {
        return victory.hasWonder();
    }

    void setWonder(boolean enabled) {
        victory = victory.with(Victory.Flag.WONDER, enabled);
    }

    boolean regicide() {
        return victory.hasRegicide();
    }

    void setRegicide(boolean enabled) {
        victory = victory.with(Victory.Flag.REGICIDE, enabled);
    }

    boolean relics() {
        return victory.hasRelics();
    }

    void setRelics(boolean enabled) {
        victory = victory.with(Victory.Flag.RELICS, enabled);
    }

    boolean sites() {
        return victory.hasSites();
    }

    void setSites(boolean enabled) {
        victory = victory.with(Victory.Flag.SITES, enabled);
    }

    boolean validSeed() {
        try {
            Long.parseLong(seed);
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    FullSetup build() {
        boolean authored = mapKind == FullSetup.MapKind.AUTHORED;
        List<Integer> activeTeams = new ArrayList<>(players);
        for (int slot = 0; slot < players; slot++) {
            activeTeams.add(team(slot));
        }
        SkirmishSetup base = new SkirmishSetup(
                authored ? authoredMap : generatedBaseMap,
                ai(1).level(),
                resources,
                population,
                visibility,
                civs.size() <= 1 ? civs : civs.subList(0, players),
                dayNight,
                commanderHero,
                openDiplomacy,
                techVision);
        return new FullSetup(
                base,
                mapKind,
                size,
                Long.parseLong(seed),
                authored ? generatorVersion : MapGeneratorVersion.CURRENT,
                players,
                victory,
                activeTeams,
                computers.subList(0, players - 1));
    }

    Map<String, FullSetup> presets(Path directory, UUID profile) throws IOException {
        return SetupPresets.load(directory, profile);
    }

    void savePreset(Path directory, UUID profile, String name) throws IOException {
        SetupPresets.save(directory, profile, name, build());
    }
}
