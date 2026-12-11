package dev.strategos.mod.client.menu;

import dev.strategos.core.content.CivDef;
import dev.strategos.core.content.CivilisationArt;
import dev.strategos.core.protocol.SkirmishSetup;
import dev.strategos.core.shared.CivId;
import dev.strategos.mod.server.net.LobbyConfiguration;
import java.util.ArrayList;
import java.util.List;

/**
 * The civilisations a multiplayer lobby seat cycles through (T26): the default civilisation in its two looks (plain,
 * and M7's Roman) and every other civilisation of the set with the art of its record. A choice sets the faction's
 * {@code civs} entry in the setup and its seats' art, so the server derives the presentation from the civilisation.
 */
final class LobbyCivChoices {
    /** One entry of the cycle: the civilisation and the art its seats carry. */
    record Choice(CivId civ, String art) {}

    private LobbyCivChoices() {}

    static List<Choice> of(List<CivDef> civs) {
        List<Choice> out = new ArrayList<>();
        out.add(new Choice(CivId.DEFAULT, CivilisationArt.PLACEHOLDER));
        out.add(new Choice(CivId.DEFAULT, CivilisationArt.ROMAN));
        for (CivDef civ : civs) {
            if (!civ.id().equals(CivId.DEFAULT)) {
                out.add(new Choice(civ.id(), civ.art().palette()));
            }
        }
        return out;
    }

    /** The choice after the one {@code seat} holds in {@code config}; the first when it holds none of the list. */
    static Choice next(List<Choice> choices, LobbyConfiguration config, LobbyConfiguration.Seat seat) {
        Choice held = new Choice(config.setup().civ(seat.faction()), seat.civilisation());
        int at = choices.indexOf(held);
        if (at < 0) {
            // a civilisation other than the default carries its own art, whatever the seat says
            for (int i = 0; i < choices.size(); i++) {
                if (!held.civ().equals(CivId.DEFAULT) && choices.get(i).civ().equals(held.civ())) {
                    at = i;
                }
            }
        }
        return choices.get((at + 1) % choices.size());
    }

    /** {@code config} with faction {@code faction}'s civilisation and seats' art set to {@code choice}. */
    static LobbyConfiguration apply(LobbyConfiguration config, int faction, Choice choice) {
        List<CivId> civs = new ArrayList<>(config.factionCapacity());
        for (int f = 0; f < config.factionCapacity(); f++) {
            civs.add(f == faction ? choice.civ() : config.setup().civ(f));
        }
        SkirmishSetup s = config.setup();
        SkirmishSetup setup = new SkirmishSetup(
                s.map(),
                s.level(),
                s.resources(),
                s.populationCap(),
                s.visibility(),
                civs.stream().allMatch(CivId.DEFAULT::equals) ? List.of() : civs,
                s.dayNight(),
                s.commanderHero(),
                s.openDiplomacy(),
                s.techVision());
        List<LobbyConfiguration.Seat> seats = config.seats().stream()
                .map(seat -> seat.faction() == faction
                        ? new LobbyConfiguration.Seat(
                                seat.player(), seat.kind(), seat.faction(), seat.team(), choice.art(), seat.colour())
                        : seat)
                .toList();
        return new LobbyConfiguration(config.factionCapacity(), seats, setup);
    }
}
