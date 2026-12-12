package dev.strategos.core.sim.persist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.Handle;
import dev.strategos.core.sim.AiSlots;
import dev.strategos.core.sim.FogSnapshot;
import dev.strategos.core.sim.MatchConfig;
import dev.strategos.core.sim.MatchSnapshot;
import dev.strategos.core.sim.Outcome;
import dev.strategos.core.sim.PageResidency;
import dev.strategos.core.sim.PlaySnapshot;
import dev.strategos.core.sim.ability.AbilityStore;
import dev.strategos.core.sim.ai.board.AiState;
import dev.strategos.core.sim.aura.AuraStore;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.combat.Damage;
import dev.strategos.core.sim.combat.ShotStore;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.econ.HerdStore;
import dev.strategos.core.sim.econ.TreasureStore;
import dev.strategos.core.sim.formation.FormationStore;
import dev.strategos.core.sim.garrison.GarrisonStore;
import dev.strategos.core.sim.hero.HeroRoster;
import dev.strategos.core.sim.order.StanceStore;
import dev.strategos.core.sim.rank.ExperienceStore;
import dev.strategos.core.sim.replicate.BuildingMemory;
import dev.strategos.core.sim.scenario.ScenarioRuntime;
import dev.strategos.core.sim.trade.MarketBook;
import dev.strategos.core.sim.trade.TradeRoutes;
import dev.strategos.core.sim.victory.RelicStore;
import dev.strategos.core.sim.victory.SiteStore;
import dev.strategos.core.sim.victory.VictoryState;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Snapshot codecs and cross-record checks for the play section of a match snapshot. */
final class PlaySection {
    static final Codec<AiSlots.Saved> COMPUTER = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("faction").forGetter(AiSlots.Saved::faction),
                    Codec.STRING.fieldOf("profile").forGetter(AiSlots.Saved::profile),
                    Codec.STRING.fieldOf("script").forGetter(AiSlots.Saved::script),
                    Codec.LONG.listOf().fieldOf("memory").forGetter(AiSlots.Saved::memory),
                    AiStateCodec.SAVED
                            .optionalFieldOf("plans", AiState.Saved.EMPTY)
                            .forGetter(AiSlots.Saved::plans))
            .apply(i, AiSlots.Saved::new));

    private static final Codec<Damage.Bonus> SHOT_BONUS = RecordCodecBuilder.create(i -> i.group(
                    Codec.STRING.fieldOf("token").forGetter(Damage.Bonus::token),
                    Codec.FLOAT.fieldOf("multiplier").forGetter(Damage.Bonus::multiplier))
            .apply(i, Damage.Bonus::new));

    private static final Codec<Damage> SHOT_DAMAGE = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("target").forGetter(Damage::target),
                    Codec.INT.fieldOf("attacker").forGetter(Damage::attacker),
                    Codec.FLOAT.fieldOf("hack").forGetter(Damage::hack),
                    Codec.FLOAT.fieldOf("pierce").forGetter(Damage::pierce),
                    Codec.FLOAT.fieldOf("crush").forGetter(Damage::crush),
                    Codec.FLOAT.fieldOf("fire").forGetter(Damage::fire),
                    SHOT_BONUS.listOf().fieldOf("bonuses").forGetter(Damage::bonuses),
                    Codec.BOOL.fieldOf("lethal").forGetter(Damage::lethal),
                    Codec.intRange(Damage.UNATTRIBUTED, FactionSlot.MAX + 1)
                            .optionalFieldOf("sourceFaction", Damage.UNATTRIBUTED)
                            .forGetter(Damage::sourceFaction),
                    Codec.BOOL
                            .optionalFieldOf("siege")
                            .forGetter(d -> d.siege() ? Optional.of(true) : Optional.empty()))
            .apply(
                    i,
                    (target, attacker, hack, pierce, crush, fire, bonuses, lethal, source, siege) -> new Damage(
                            target,
                            attacker,
                            hack,
                            pierce,
                            crush,
                            fire,
                            bonuses,
                            lethal,
                            source,
                            siege.orElse(false))));

    private static final Codec<ShotStore.Release> RELEASE = RecordCodecBuilder.create(i -> i.group(
                    Codec.DOUBLE.fieldOf("x").forGetter(ShotStore.Release::x),
                    Codec.DOUBLE.fieldOf("y").forGetter(ShotStore.Release::y),
                    Codec.DOUBLE.fieldOf("z").forGetter(ShotStore.Release::z),
                    Codec.LONG.fieldOf("tick").forGetter(ShotStore.Release::tick))
            .apply(i, ShotStore.Release::new));

    private static final Codec<ShotStore.Shot> SHOT = RecordCodecBuilder.create(i -> i.group(
                    Codec.LONG.fieldOf("id").forGetter(ShotStore.Shot::id),
                    Codec.INT.fieldOf("shooter").forGetter(ShotStore.Shot::shooter),
                    Codec.INT.fieldOf("target").forGetter(ShotStore.Shot::target),
                    Codec.LONG.fieldOf("landTick").forGetter(ShotStore.Shot::landTick),
                    Codec.DOUBLE.fieldOf("landingX").forGetter(ShotStore.Shot::landingX),
                    Codec.DOUBLE.fieldOf("landingY").forGetter(ShotStore.Shot::landingY),
                    Codec.DOUBLE.fieldOf("landingZ").forGetter(ShotStore.Shot::landingZ),
                    SHOT_DAMAGE.fieldOf("damage").forGetter(ShotStore.Shot::damage),
                    RELEASE.optionalFieldOf("release").forGetter(shot -> Optional.ofNullable(shot.release())),
                    Codec.intRange(1, Integer.MAX_VALUE)
                            .optionalFieldOf("splashRadius")
                            .forGetter(shot ->
                                    shot.splashRadius() > 0 ? Optional.of(shot.splashRadius()) : Optional.empty()),
                    Codec.BOOL
                            .optionalFieldOf("splashFriendlyFire")
                            .forGetter(shot -> shot.splashRadius() > 0
                                    ? Optional.of(shot.splashFriendlyFire())
                                    : Optional.empty()))
            .apply(
                    i,
                    (id, shooter, target, landTick, x, y, z, damage, release, splashRadius, splashFriendlyFire) ->
                            new ShotStore.Shot(
                                    id,
                                    shooter,
                                    target,
                                    landTick,
                                    x,
                                    y,
                                    z,
                                    damage,
                                    release.orElse(null),
                                    splashRadius.orElse(0),
                                    splashFriendlyFire.orElse(false))));

    static final Codec<ShotStore.Snapshot> SHOTS = RecordCodecBuilder.create(i -> i.group(
                    Codec.LONG.fieldOf("nextId").forGetter(ShotStore.Snapshot::nextId),
                    SHOT.listOf().fieldOf("rows").forGetter(ShotStore.Snapshot::rows))
            .apply(i, ShotStore.Snapshot::new));

    private static final Codec<StanceStore.Saved> STANCE = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("unit").forGetter(StanceStore.Saved::handle),
                    Codec.INT.fieldOf("stance").forGetter(StanceStore.Saved::stance),
                    Codec.DOUBLE.fieldOf("x").forGetter(StanceStore.Saved::x),
                    Codec.DOUBLE.fieldOf("z").forGetter(StanceStore.Saved::z))
            .apply(i, StanceStore.Saved::new));

    private static final Codec<GarrisonStore.Saved> GARRISON = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("unit").forGetter(GarrisonStore.Saved::unit),
                    Codec.INT.fieldOf("building").forGetter(GarrisonStore.Saved::building),
                    Codec.BOOL.optionalFieldOf("bell", false).forGetter(GarrisonStore.Saved::bell))
            .apply(i, GarrisonStore.Saved::new));

    private static final Codec<FogSnapshot> FOG = RecordCodecBuilder.create(i -> i.group(
                    Codec.LONG
                            .listOf(0, FogSnapshot.MAX_RECEIVED_WORDS)
                            .optionalFieldOf("received", List.of())
                            .forGetter(FogSnapshot::received),
                    BuildingMemory.CODEC
                            .listOf(0, MatchConfig.MAX_FACTIONS)
                            .optionalFieldOf("memories", List.of())
                            .forGetter(FogSnapshot::memories))
            .apply(i, FogSnapshot::new));

    private static final Codec<AbilityStore.Saved> ABILITIES = RecordCodecBuilder.create(i -> i.group(
                    Codec.STRING.listOf().optionalFieldOf("ids", List.of()).forGetter(AbilityStore.Saved::ids),
                    Codec.LONG
                            .listOf()
                            .optionalFieldOf("cooldowns", List.of())
                            .forGetter(AbilityStore.Saved::cooldowns),
                    Codec.LONG.listOf().optionalFieldOf("timed", List.of()).forGetter(AbilityStore.Saved::timed))
            .apply(i, AbilityStore.Saved::new));

    private static final Codec<ExperienceStore.Saved> EXPERIENCE = RecordCodecBuilder.create(i -> i.group(
                    Codec.LONG.listOf().optionalFieldOf("earned", List.of()).forGetter(ExperienceStore.Saved::earned),
                    Codec.LONG.listOf().optionalFieldOf("ranks", List.of()).forGetter(ExperienceStore.Saved::ranks))
            .apply(i, ExperienceStore.Saved::new));

    private static final Codec<FormationStore.Row> FORMATION_ROW = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("id").forGetter(FormationStore.Row::id),
                    Codec.INT.fieldOf("shape").forGetter(FormationStore.Row::shape),
                    Codec.DOUBLE.listOf().fieldOf("route").forGetter(FormationStore.Row::route),
                    Codec.BOOL.optionalFieldOf("more", false).forGetter(FormationStore.Row::more),
                    Codec.DOUBLE.fieldOf("goalX").forGetter(FormationStore.Row::goalX),
                    Codec.DOUBLE.fieldOf("goalZ").forGetter(FormationStore.Row::goalZ),
                    Codec.DOUBLE.fieldOf("along").forGetter(FormationStore.Row::along),
                    Codec.DOUBLE.fieldOf("facingX").forGetter(FormationStore.Row::facingX),
                    Codec.DOUBLE.fieldOf("facingZ").forGetter(FormationStore.Row::facingZ),
                    Codec.BOOL.optionalFieldOf("holding", false).forGetter(FormationStore.Row::holding),
                    Codec.BOOL.optionalFieldOf("advancing", false).forGetter(FormationStore.Row::advancing),
                    Codec.INT.optionalFieldOf("waited", 0).forGetter(FormationStore.Row::waited),
                    Codec.INT.listOf().fieldOf("members").forGetter(FormationStore.Row::members),
                    Codec.DOUBLE.listOf().fieldOf("lateral").forGetter(FormationStore.Row::lateral),
                    Codec.DOUBLE.listOf().fieldOf("forward").forGetter(FormationStore.Row::forward))
            .apply(i, FormationStore.Row::new));

    private static final Codec<FormationStore.Saved> FORMATIONS =
            FORMATION_ROW.listOf().xmap(FormationStore.Saved::new, FormationStore.Saved::formations);

    private static final Codec<AuraStore.Row> AURA_ROW = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("emitter").forGetter(AuraStore.Row::emitter),
                    Codec.INT.fieldOf("aura").forGetter(AuraStore.Row::aura),
                    Codec.INT.listOf().fieldOf("targets").forGetter(AuraStore.Row::targets))
            .apply(i, AuraStore.Row::new));

    private static final Codec<AuraStore.Saved> AURAS = RecordCodecBuilder.create(i -> i.group(
                    Codec.STRING.listOf().optionalFieldOf("ids", List.of()).forGetter(AuraStore.Saved::ids),
                    AURA_ROW.listOf().optionalFieldOf("rows", List.of()).forGetter(AuraStore.Saved::rows))
            .apply(i, AuraStore.Saved::new));

    private static final Codec<HeroRoster.Row> HERO_ROW = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("faction").forGetter(HeroRoster.Row::faction),
                    Codec.INT.fieldOf("alive").forGetter(HeroRoster.Row::alive),
                    Codec.STRING.listOf().optionalFieldOf("used", List.of()).forGetter(HeroRoster.Row::used),
                    Codec.INT
                            .optionalFieldOf("regicide")
                            .forGetter(r -> r.regicide() == Handle.NONE ? Optional.empty() : Optional.of(r.regicide())),
                    Codec.BOOL
                            .optionalFieldOf("regicideLost")
                            .forGetter(r -> r.regicideLost() ? Optional.of(true) : Optional.empty()))
            .apply(
                    i,
                    (faction, alive, used, regicide, regicideLost) -> new HeroRoster.Row(
                            faction, alive, used, regicide.orElse(Handle.NONE), regicideLost.orElse(false))));

    private static final Codec<HeroRoster.Saved> HEROES =
            HERO_ROW.listOf().xmap(HeroRoster.Saved::new, HeroRoster.Saved::rows);

    private static final Codec<VictoryState.Row> VICTORY_ROW = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("condition").forGetter(VictoryState.Row::condition),
                    Codec.INT.fieldOf("holder").forGetter(VictoryState.Row::holder),
                    Codec.LONG.fieldOf("endTick").forGetter(VictoryState.Row::endTick),
                    Codec.INT
                            .optionalFieldOf("target")
                            .forGetter(r -> r.target() == Handle.NONE ? Optional.empty() : Optional.of(r.target())))
            .apply(
                    i,
                    (condition, holder, endTick, target) ->
                            new VictoryState.Row(condition, holder, endTick, target.orElse(Handle.NONE))));

    private static final Codec<VictoryState.Saved> VICTORY =
            VICTORY_ROW.listOf().xmap(VictoryState.Saved::new, VictoryState.Saved::rows);

    private static final Codec<RelicStore.Row> RELIC_ROW = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("kind").forGetter(RelicStore.Row::kind),
                    Codec.INT.fieldOf("a").forGetter(RelicStore.Row::a),
                    Codec.INT.optionalFieldOf("b", 0).forGetter(RelicStore.Row::b),
                    Codec.INT.optionalFieldOf("c", 0).forGetter(RelicStore.Row::c))
            .apply(i, RelicStore.Row::new));

    private static final Codec<RelicStore.Saved> RELICS =
            RELIC_ROW.listOf().xmap(RelicStore.Saved::new, RelicStore.Saved::rows);

    private static final Codec<SiteStore.Row> SITE_ROW = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("x").forGetter(SiteStore.Row::x),
                    Codec.INT.fieldOf("y").forGetter(SiteStore.Row::y),
                    Codec.INT.fieldOf("z").forGetter(SiteStore.Row::z),
                    Codec.INT.fieldOf("owner").forGetter(SiteStore.Row::owner),
                    Codec.INT.optionalFieldOf("claimant", -1).forGetter(SiteStore.Row::claimant),
                    Codec.INT.optionalFieldOf("points", 0).forGetter(SiteStore.Row::points))
            .apply(i, SiteStore.Row::new));

    private static final Codec<SiteStore.Saved> SITES =
            SITE_ROW.listOf().xmap(SiteStore.Saved::new, SiteStore.Saved::rows);

    private static final Codec<HerdStore.Row> HERD_ROW = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("handle").forGetter(HerdStore.Row::handle),
                    Codec.INT.fieldOf("owner").forGetter(HerdStore.Row::owner))
            .apply(i, HerdStore.Row::new));

    private static final Codec<HerdStore.Saved> HERDS =
            HERD_ROW.listOf().xmap(HerdStore.Saved::new, HerdStore.Saved::rows);

    private static final Codec<MarketBook.Saved> MARKET =
            Codec.INT.listOf().xmap(MarketBook.Saved::new, MarketBook.Saved::prices);

    private static final Codec<TradeRoutes.Row> TRADE_ROW = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("handle").forGetter(TradeRoutes.Row::handle),
                    Codec.INT.fieldOf("home").forGetter(TradeRoutes.Row::home),
                    Codec.INT.fieldOf("far").forGetter(TradeRoutes.Row::far),
                    Codec.INT.optionalFieldOf("leg", TradeRoutes.OUT).forGetter(TradeRoutes.Row::leg),
                    Codec.LONG.optionalFieldOf("cargo", 0L).forGetter(TradeRoutes.Row::cargo))
            .apply(i, TradeRoutes.Row::new));

    private static final Codec<TradeRoutes.Saved> TRADE =
            TRADE_ROW.listOf().xmap(TradeRoutes.Saved::new, TradeRoutes.Saved::rows);

    /** The M10 parts of a play, as fields of the play itself (see {@link PlaySnapshot.Depth}). */
    private static final MapCodec<PlaySnapshot.Depth> DEPTH = RecordCodecBuilder.mapCodec(i -> i.group(
                    ABILITIES
                            .optionalFieldOf("abilities", AbilityStore.Saved.EMPTY)
                            .forGetter(PlaySnapshot.Depth::abilities),
                    EXPERIENCE
                            .optionalFieldOf("experience", ExperienceStore.Saved.EMPTY)
                            .forGetter(PlaySnapshot.Depth::experience),
                    FORMATIONS
                            .optionalFieldOf("formations", FormationStore.Saved.EMPTY)
                            .forGetter(PlaySnapshot.Depth::formations),
                    TreasureCodec.SAVED
                            .optionalFieldOf("treasures", TreasureStore.Saved.EMPTY)
                            .forGetter(PlaySnapshot.Depth::treasures),
                    ScenarioRuntime.Saved.CODEC
                            .optionalFieldOf("scenario", ScenarioRuntime.Saved.EMPTY)
                            .forGetter(PlaySnapshot.Depth::scenario),
                    AURAS.optionalFieldOf("auras", AuraStore.Saved.EMPTY).forGetter(PlaySnapshot.Depth::auras),
                    HEROES.optionalFieldOf("heroes", HeroRoster.Saved.EMPTY).forGetter(PlaySnapshot.Depth::heroes),
                    VICTORY.optionalFieldOf("victory", VictoryState.Saved.EMPTY).forGetter(PlaySnapshot.Depth::victory),
                    RELICS.optionalFieldOf("relics", RelicStore.Saved.EMPTY).forGetter(PlaySnapshot.Depth::relics),
                    SITES.optionalFieldOf("sites", SiteStore.Saved.EMPTY).forGetter(PlaySnapshot.Depth::sites),
                    HERDS.optionalFieldOf("herds", HerdStore.Saved.EMPTY).forGetter(PlaySnapshot.Depth::herds),
                    MARKET.optionalFieldOf("market", MarketBook.Saved.EMPTY).forGetter(PlaySnapshot.Depth::market),
                    TRADE.optionalFieldOf("trade", TradeRoutes.Saved.EMPTY).forGetter(PlaySnapshot.Depth::trade))
            .apply(i, PlaySnapshot.Depth::new));

    /** M7's diplomacy and presentation and M8's fog, flat fields of the play: a builder takes at most sixteen. */
    private record Authority(DiplomacyState diplomacy, FactionPresentation presentation, FogSnapshot fog) {}

    private static final MapCodec<Authority> AUTHORITY = RecordCodecBuilder.mapCodec(i -> i.group(
                    DiplomacyCodec.STATE.fieldOf("diplomacy").forGetter(Authority::diplomacy),
                    PresentationCodec.STATE.fieldOf("presentation").forGetter(Authority::presentation),
                    FOG.optionalFieldOf("fog", FogSnapshot.EMPTY).forGetter(Authority::fog))
            .apply(i, Authority::new));

    static final Codec<PlaySnapshot> PLAY = RecordCodecBuilder.create(i -> i.group(
                    Codec.LONG.listOf().optionalFieldOf("outcome", List.of()).forGetter(PlaySnapshot::outcome),
                    COMPUTER.listOf().optionalFieldOf("ai", List.of()).forGetter(PlaySnapshot::ai),
                    Codec.LONG.optionalFieldOf("aiWake", 0L).forGetter(PlaySnapshot::aiWake),
                    Codec.LONG.listOf().optionalFieldOf("alerts", List.of()).forGetter(PlaySnapshot::alerts),
                    BuildingsSection.TECH_IDS
                            .listOf()
                            .optionalFieldOf("progress", List.of())
                            .forGetter(PlaySnapshot::progress),
                    Codec.LONG.listOf().optionalFieldOf("matchStats", List.of()).forGetter(PlaySnapshot::matchStats),
                    Codec.LONG.listOf().optionalFieldOf("vision", List.of()).forGetter(PlaySnapshot::vision),
                    SHOTS.optionalFieldOf("shots", ShotStore.Snapshot.EMPTY).forGetter(PlaySnapshot::shots),
                    STANCE.listOf().optionalFieldOf("stances", List.of()).forGetter(PlaySnapshot::stances),
                    GARRISON.listOf().optionalFieldOf("garrisons", List.of()).forGetter(PlaySnapshot::garrisons),
                    Codec.LONG.listOf().optionalFieldOf("territory", List.of()).forGetter(PlaySnapshot::territory),
                    Codec.LONG.listOf().optionalFieldOf("capture", List.of()).forGetter(PlaySnapshot::capture),
                    Codec.LONG.listOf().optionalFieldOf("gates", List.of()).forGetter(PlaySnapshot::gates),
                    Codec.LONG.listOf().optionalFieldOf("breaches", List.of()).forGetter(PlaySnapshot::breaches),
                    DEPTH.forGetter(PlaySnapshot::depth),
                    AUTHORITY.forGetter(p -> new Authority(
                            Objects.requireNonNull(p.diplomacy()), Objects.requireNonNull(p.presentation()), p.fog())))
            .apply(
                    i,
                    (outcome,
                            ai,
                            aiWake,
                            alerts,
                            progress,
                            matchStats,
                            vision,
                            shots,
                            stances,
                            garrisons,
                            territory,
                            capture,
                            gates,
                            breaches,
                            depth,
                            authority) -> new PlaySnapshot(
                            outcome,
                            ai,
                            aiWake,
                            alerts,
                            progress,
                            matchStats,
                            vision,
                            shots,
                            stances,
                            garrisons,
                            territory,
                            capture,
                            gates,
                            breaches,
                            depth,
                            authority.diplomacy(),
                            authority.presentation(),
                            authority.fog())));

    static DataResult<MatchSnapshot> validate(MatchSnapshot snapshot) {
        if (!snapshot.play()
                .depth()
                .treasures()
                .valid(
                        snapshot.config().bounds(),
                        snapshot.config().rules().economy().size())) {
            return DataResult.error(() -> "invalid saved treasure records");
        }
        if (!snapshot.play().scenario().validAt(snapshot.tick())) {
            return DataResult.error(() -> "invalid saved scenario runtime");
        }
        List<Long> outcome = snapshot.play().outcome();
        if (!outcome.isEmpty()) {
            if (outcome.size() != 6) {
                return DataResult.error(() -> "schema 6 outcome needs its full winner mask");
            }
            var restored = new Outcome();
            restored.restore(outcome);
            long allowed = (1L << snapshot.config().factions()) - 1;
            if (((outcome.get(0) | outcome.get(1) | outcome.get(5)) & ~allowed) != 0
                    || outcome.get(2) < 0
                    || outcome.get(2) > 1
                    || outcome.get(4) < 0
                    || outcome.get(4) > snapshot.tick()
                    || (outcome.get(5) & outcome.get(1)) != 0
                    || (outcome.get(5) & ~outcome.get(0)) != 0
                    || (!restored.ended() && outcome.get(4) != 0)) {
                return DataResult.error(() -> "invalid terminal outcome metadata");
            }
            if (restored.winners().size() > 1) {
                if (!snapshot.diplomacy().teamPlay()) {
                    return DataResult.error(() -> "coalition outcome requires locked teams or open relations");
                }
                int coalition = 0;
                for (int faction : restored.winners()) {
                    if (faction < 0 || faction >= snapshot.diplomacy().factions()) {
                        return DataResult.error(() -> "coalition winners must be allied");
                    }
                    coalition |= 1 << faction;
                }
                if (!snapshot.diplomacy().pairwiseAllied(coalition)) {
                    return DataResult.error(() -> "coalition winners must be allied");
                }
            }
        }
        if (snapshot.templateBindings().isEmpty()
                && snapshot.buildings().stream().anyMatch(BuildingStore.Saved::alive)) {
            return DataResult.error(() -> "schema 3 snapshot with live buildings needs template bindings");
        }
        for (ShotStore.Shot shot : snapshot.play().shots().rows()) {
            int source = shot.damage().sourceFaction();
            if (source > snapshot.config().factions()) {
                return DataResult.error(() -> "shot source faction is outside the match");
            }
            if (snapshot.diplomacy().teamPlay() && shot.shooter() != Handle.NONE && source == Damage.UNATTRIBUTED) {
                return DataResult.error(() -> "current locked-team shot needs its explicit source faction");
            }
        }
        if (snapshot.residency() != null) {
            String problem =
                    PageResidency.savedProblem(snapshot.config().bounds(), snapshot.tick(), snapshot.residency());
            if (problem != null) {
                return DataResult.error(() -> problem);
            }
        }
        return DataResult.success(snapshot);
    }

    private PlaySection() {}
}
