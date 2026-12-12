package dev.strategos.core.sim.persist;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.strategos.core.shared.Hex64;
import dev.strategos.core.shared.TechId;
import dev.strategos.core.sim.PageRef;
import dev.strategos.core.sim.build.BuildingStore;
import dev.strategos.core.sim.econ.CarryStore;
import dev.strategos.core.sim.econ.EconomyRules;
import dev.strategos.core.sim.econ.NodeStore;
import java.util.List;

/** Snapshot codecs for terrain pages, resource nodes, unit carry and buildings. */
final class BuildingsSection {
    static final Codec<PageRef> PAGE = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("x").forGetter(PageRef::x),
                    Codec.INT.fieldOf("z").forGetter(PageRef::z),
                    Hex64.CODEC.fieldOf("slice").forGetter(PageRef::slice),
                    Codec.BOOL.optionalFieldOf("pending", false).forGetter(PageRef::pending))
            .apply(i, PageRef::new));

    /** A node's deposit or animal (ECO-08, -16), as two flat optional fields: a builder takes at most sixteen. */
    private record NodeLink(String template, int unit) {}

    private static final MapCodec<NodeLink> NODE_LINK = RecordCodecBuilder.mapCodec(i -> i.group(
                    Codec.STRING.optionalFieldOf("template", "").forGetter(NodeLink::template),
                    Codec.INT.optionalFieldOf("unit", 0).forGetter(NodeLink::unit))
            .apply(i, NodeLink::new));

    static final Codec<NodeStore.Saved> NODE = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("kind").forGetter(NodeStore.Saved::kind),
                    Codec.INT.fieldOf("resource").forGetter(NodeStore.Saved::resource),
                    Codec.INT.fieldOf("subtype").forGetter(NodeStore.Saved::subtype),
                    Codec.LONG.fieldOf("perBlock").forGetter(NodeStore.Saved::perBlock),
                    Codec.LONG.fieldOf("amount").forGetter(NodeStore.Saved::amount),
                    Codec.DOUBLE.fieldOf("anchorX").forGetter(NodeStore.Saved::anchorX),
                    Codec.DOUBLE.fieldOf("anchorZ").forGetter(NodeStore.Saved::anchorZ),
                    Codec.INT.fieldOf("baseY").forGetter(NodeStore.Saved::baseY),
                    Codec.LONG.listOf().fieldOf("blocks").forGetter(NodeStore.Saved::blocks),
                    Codec.INT.fieldOf("gone").forGetter(NodeStore.Saved::gone),
                    Codec.INT.listOf().fieldOf("slots").forGetter(NodeStore.Saved::slots),
                    Codec.INT.listOf().fieldOf("claims").forGetter(NodeStore.Saved::claims),
                    Codec.LONG.optionalFieldOf("most", 0L).forGetter(NodeStore.Saved::most),
                    Codec.LONG.optionalFieldOf("regrow", 0L).forGetter(NodeStore.Saved::regrow),
                    Codec.INT.optionalFieldOf("growth", 0).forGetter(NodeStore.Saved::growth),
                    NODE_LINK.forGetter(n -> new NodeLink(n.template(), n.unit())))
            .apply(
                    i,
                    (kind,
                            resource,
                            subtype,
                            perBlock,
                            amount,
                            anchorX,
                            anchorZ,
                            baseY,
                            blocks,
                            gone,
                            slots,
                            claims,
                            most,
                            regrow,
                            growth,
                            link) -> new NodeStore.Saved(
                            kind,
                            resource,
                            subtype,
                            perBlock,
                            amount,
                            anchorX,
                            anchorZ,
                            baseY,
                            blocks,
                            gone,
                            slots,
                            claims,
                            most,
                            regrow,
                            growth,
                            link.template(),
                            link.unit())));

    static final Codec<CarryStore.Saved> CARRY = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("handle").forGetter(CarryStore.Saved::handle),
                    Codec.INT.fieldOf("resource").forGetter(CarryStore.Saved::resource),
                    Codec.INT.fieldOf("subtype").forGetter(CarryStore.Saved::subtype),
                    Codec.LONG.fieldOf("amount").forGetter(CarryStore.Saved::amount))
            .apply(i, CarryStore.Saved::new));

    private static final Codec<BuildingStore.Site> SITE = RecordCodecBuilder.create(i -> i.group(
                    Codec.LONG.optionalFieldOf("work", 0L).forGetter(BuildingStore.Site::work),
                    Codec.INT.optionalFieldOf("placed", 0).forGetter(BuildingStore.Site::placed),
                    Codec.INT.listOf().optionalFieldOf("slots", List.of()).forGetter(BuildingStore.Site::slots),
                    Codec.INT.listOf().optionalFieldOf("claims", List.of()).forGetter(BuildingStore.Site::claims),
                    Codec.LONG
                            .validate(Codec.checkRange(0L, Long.MAX_VALUE))
                            .listOf(0, EconomyRules.MAX)
                            .optionalFieldOf("paidCost")
                            .forGetter(BuildingStore.Site::paidCost))
            .apply(i, BuildingStore.Site::new));

    /** Tech ids as strings, each checked as a {@link TechId} when read: a malformed one fails the decode. */
    static final Codec<List<String>> TECH_IDS = TechId.CODEC
            .listOf()
            .xmap(
                    ids -> ids.stream().map(TechId::value).toList(),
                    ids -> ids.stream().map(TechId::new).toList());

    private static final Codec<BuildingStore.Production> PRODUCTION = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.listOf().optionalFieldOf("queue", List.of()).forGetter(BuildingStore.Production::queue),
                    Codec.LONG.optionalFieldOf("trained", 0L).forGetter(BuildingStore.Production::trained),
                    Codec.BOOL.optionalFieldOf("reserved", false).forGetter(BuildingStore.Production::reserved),
                    Codec.BOOL.optionalFieldOf("waiting", false).forGetter(BuildingStore.Production::waiting),
                    Codec.INT
                            .listOf()
                            .optionalFieldOf("batches", List.of())
                            .forGetter(BuildingStore.Production::batches),
                    Codec.BOOL.optionalFieldOf("autoReseed", false).forGetter(BuildingStore.Production::autoReseed),
                    TECH_IDS.optionalFieldOf("techs", List.of()).forGetter(BuildingStore.Production::techs))
            .apply(i, BuildingStore.Production::new));

    private static final Codec<BuildingStore.Rally> RALLY = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.optionalFieldOf("kind", BuildingStore.RALLY_NONE).forGetter(BuildingStore.Rally::kind),
                    Codec.DOUBLE.optionalFieldOf("x", 0.0).forGetter(BuildingStore.Rally::x),
                    Codec.DOUBLE.optionalFieldOf("z", 0.0).forGetter(BuildingStore.Rally::z),
                    Codec.INT.optionalFieldOf("target", 0).forGetter(BuildingStore.Rally::target))
            .apply(i, BuildingStore.Rally::new));

    private record BuildingTail(int field, int stage, boolean sloped) {}

    private static final MapCodec<BuildingTail> BUILDING_TAIL = RecordCodecBuilder.mapCodec(i -> i.group(
                    Codec.INT.optionalFieldOf("field", 0).forGetter(BuildingTail::field),
                    Codec.INT.optionalFieldOf("stage", 0).forGetter(BuildingTail::stage),
                    Codec.BOOL.optionalFieldOf("sloped", false).forGetter(BuildingTail::sloped))
            .apply(i, BuildingTail::new));

    static final Codec<BuildingStore.Saved> BUILDING = RecordCodecBuilder.create(i -> i.group(
                    Codec.INT.fieldOf("generation").forGetter(BuildingStore.Saved::generation),
                    Codec.BOOL.fieldOf("alive").forGetter(BuildingStore.Saved::alive),
                    Codec.INT.fieldOf("template").forGetter(BuildingStore.Saved::template),
                    Codec.INT.fieldOf("faction").forGetter(BuildingStore.Saved::faction),
                    Codec.INT.fieldOf("x").forGetter(BuildingStore.Saved::anchorX),
                    Codec.INT.fieldOf("z").forGetter(BuildingStore.Saved::anchorZ),
                    Codec.INT.fieldOf("rotation").forGetter(BuildingStore.Saved::rotation),
                    Codec.INT.fieldOf("baseY").forGetter(BuildingStore.Saved::baseY),
                    Codec.INT.fieldOf("state").forGetter(BuildingStore.Saved::state),
                    Codec.LONG.fieldOf("progress").forGetter(BuildingStore.Saved::progress),
                    Codec.DOUBLE.fieldOf("damage").forGetter(BuildingStore.Saved::damage),
                    SITE.optionalFieldOf("site", BuildingStore.Site.NONE).forGetter(BuildingStore.Saved::site),
                    PRODUCTION
                            .optionalFieldOf("production", BuildingStore.Production.NONE)
                            .forGetter(BuildingStore.Saved::production),
                    RALLY.optionalFieldOf("rally", BuildingStore.Rally.NONE).forGetter(BuildingStore.Saved::rally),
                    BUILDING_TAIL.forGetter(b -> new BuildingTail(b.field(), b.stage(), b.sloped())))
            .apply(
                    i,
                    (generation,
                            alive,
                            template,
                            faction,
                            anchorX,
                            anchorZ,
                            rotation,
                            baseY,
                            state,
                            progress,
                            damage,
                            site,
                            production,
                            rally,
                            tail) -> new BuildingStore.Saved(
                            generation,
                            alive,
                            template,
                            faction,
                            anchorX,
                            anchorZ,
                            rotation,
                            baseY,
                            state,
                            progress,
                            damage,
                            site,
                            production,
                            rally,
                            tail.field(),
                            tail.stage(),
                            tail.sloped())));

    private BuildingsSection() {}
}
