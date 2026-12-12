package dev.strategos.core.sim;

import dev.strategos.core.sim.ability.AbilityStore;
import dev.strategos.core.sim.aura.AuraStore;
import dev.strategos.core.sim.capture.CaptureStore;
import dev.strategos.core.sim.econ.HerdStore;
import dev.strategos.core.sim.econ.TreasureStore;
import dev.strategos.core.sim.formation.FormationStore;
import dev.strategos.core.sim.hero.HeroRoster;
import dev.strategos.core.sim.nav.GateOverlay;
import dev.strategos.core.sim.rank.ExperienceStore;
import dev.strategos.core.sim.territory.TerritorySystem;
import dev.strategos.core.sim.trade.MarketBook;
import dev.strategos.core.sim.trade.TradeRoutes;
import dev.strategos.core.sim.victory.RelicStore;
import dev.strategos.core.sim.victory.SiteStore;
import dev.strategos.core.sim.victory.VictoryState;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The play state of a match that the territory, capture and defence rules own: what is being captured, the gates of
 * palisades and walls, what the units have breached, the abilities' cooldowns and the territory system. It belongs to one {@link MatchState}
 * and is reached through {@link MatchState#play()}; the match's own columns are blocked and released through it.
 */
public final class PlayState {
    private final MatchState owner;
    private final TreasureStore treasures = new TreasureStore();
    private final CaptureStore capture;
    private final GateOverlay gates;
    private final BreachLog breaches = new BreachLog(); // saved and hashed (Play.breaches)
    private final AbilityStore abilities = new AbilityStore(); // saved and hashed while it holds anything (UNIT-10)
    private final AuraStore auras = new AuraStore(); // saved and hashed while anything is covered (CMB-14)
    private final ExperienceStore experience =
            new ExperienceStore(); // saved and hashed while it holds anything (CMB-11)
    private final FormationStore formations = new FormationStore(); // saved and hashed while one exists (ORD-06)
    private final HeroRoster heroes; // saved and hashed once a hero was trained or spawned (CMB-14)
    private final VictoryState victory = new VictoryState(); // saved and hashed while a countdown runs (MATCH-10)
    private final RelicStore relics = new RelicStore(); // saved and hashed once a relic was placed (MATCH-10)
    private final SiteStore sites; // saved and hashed once a sacred site was placed (MATCH-15)
    private final HerdStore herds = new HerdStore(); // saved and hashed once a corral trained an animal (ECO-12)
    private final MarketBook market; // saved and hashed once a barter was struck (ECO-13)
    private final TradeRoutes trade = new TradeRoutes(); // saved and hashed while a trader runs a route (ECO-13)
    private @Nullable TerritorySystem territorySystem;

    PlayState(MatchState owner, MatchConfig config) {
        this.owner = owner;
        this.capture = new CaptureStore(config.factions(), config.factions() + 1); // Gaia's slot after the players'
        this.gates = new GateOverlay(
                config.factions(), config.bounds().sizeX(), config.bounds().sizeZ(), owner.legacyReplay());
        this.heroes = new HeroRoster(config.factions());
        this.sites = new SiteStore(config.factions());
        this.market = new MarketBook(config.factions(), config.rules().economy().size());
    }

    public TreasureStore treasures() {
        return treasures;
    }

    /** The abilities' cooldowns and timed modifiers (UNIT-10). */
    public AbilityStore abilities() {
        return abilities;
    }

    /** The active aura covers and per-unit cover counts (CMB-14). */
    public AuraStore auras() {
        return auras;
    }

    /** The experience and ranks the units have earned (CMB-11). */
    public ExperienceStore experience() {
        return experience;
    }

    /** The formations on the march or standing (ORD-06). */
    public FormationStore formations() {
        return formations;
    }

    /** Per-faction living hero handles and used-hero bitsets (CMB-14). */
    public HeroRoster heroes() {
        return heroes;
    }

    /** Active hold-to-win countdowns (MATCH-10). */
    public VictoryState victory() {
        return victory;
    }

    /** The relics and where each is (MATCH-10, T12). */
    public RelicStore relics() {
        return relics;
    }

    /** The sacred sites and who holds each (MATCH-15, T13). */
    public SiteStore sites() {
        return sites;
    }

    /** The domestic animals and whose herd each is (ECO-12, T15). */
    public HerdStore herds() {
        return herds;
    }

    /** Each faction's barter prices (ECO-13, T16). */
    public MarketBook market() {
        return market;
    }

    /** The trade routes the traders run (ECO-13, T17). */
    public TradeRoutes trade() {
        return trade;
    }

    /** What the units have breached lately (BLD-13). */
    public BreachLog breaches() {
        return breaches;
    }

    /** The gates of palisades and walls (PATH-12). */
    public GateOverlay gates() {
        return gates;
    }

    /** Adds a gate of {@code owner} over {@code columns} ({@code x << 16 | z}), blocking them for everyone; its id. */
    public int addGate(int owner, int[] columns) {
        int id = gates.add(owner, columns); // validates first: nothing is blocked for a bad gate
        for (int c : columns) {
            this.owner.blockColumn(c >>> 16, c & 0xFFFF);
        }
        return id;
    }

    /** Removes gate {@code id} and releases its columns. */
    public void removeGate(int id) {
        for (int c : gates.columns(id)) {
            owner.releaseColumn(c >>> 16, c & 0xFFFF);
        }
        gates.remove(id);
    }

    /** A snapshot's gates, their columns blocked again, before the pages are published. */
    void restoreGates(List<Long> saved) {
        gates.restore(saved);
        for (int id : gates.ids()) {
            for (int c : gates.columns(id)) {
                owner.restoreColumn(c >>> 16, c & 0xFFFF);
            }
        }
    }

    /** The buildings being captured (CMB-10). */
    public CaptureStore capture() {
        return capture;
    }

    /** Territory (TERR-01), once the core has made it. */
    public @Nullable TerritorySystem territorySystem() {
        return territorySystem;
    }

    void setTerritorySystem(TerritorySystem territory) {
        this.territorySystem = territory;
    }
}
