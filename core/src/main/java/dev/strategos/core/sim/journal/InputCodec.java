package dev.strategos.core.sim.journal;

import dev.strategos.core.content.TemplateIdTable;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.FactionPresentation;
import dev.strategos.core.protocol.TemplateSetView;
import dev.strategos.core.protocol.WireException;
import dev.strategos.core.protocol.WireReader;
import dev.strategos.core.protocol.WireWriter;
import dev.strategos.core.shared.FactionSlot;
import dev.strategos.core.shared.PlayerSlot;
import dev.strategos.core.sim.Agent;
import dev.strategos.core.sim.AgentUpdate;
import dev.strategos.core.sim.CommandEnvelope;
import dev.strategos.core.sim.ContentSwap;
import dev.strategos.core.sim.DiplomacySetup;
import dev.strategos.core.sim.ExternalDamage;
import dev.strategos.core.sim.FactionExpiry;
import dev.strategos.core.sim.InputEvent;
import dev.strategos.core.sim.JobDelivery;
import dev.strategos.core.sim.LeaderUpdate;
import dev.strategos.core.sim.PresentationSetup;
import dev.strategos.core.sim.SliceSource;
import dev.strategos.core.sim.TerrainPage;
import dev.strategos.core.sim.diplomacy.DiplomacyState;
import dev.strategos.core.sim.nav.PageCoord;
import java.util.ArrayList;
import java.util.List;

/**
 * Every journaled input as a one-byte kind and its body: 1 a command envelope; 2 a terrain page, as its page
 * coordinates and its slice's hash, the slice itself in the segment's 'L' records and the page rebuilt from it when
 * read; 3 a path delivery, a count and the ids ascending, each as its gap from the one before; 4 a template set swapped
 * in, as its {@link TemplateSetView}, whose version is checked when read; 5 the tick's agents, a count and each one's
 * id and six floats; 6 damage a body took, as its handle, kind, amount and source kind; 7 a leader pose;
 * 8 a sampled terrain page; 9 a bounded, canonical first-tick diplomacy setup; 10 external damage with its
 * authenticated source faction; 11 public first-tick faction presentation; 12 trusted faction expiry; 13 an open
 * match's first-tick diplomacy setup, tag 9's body then its relation matrix.
 * Existing tags never change meaning.
 */
final class InputCodec {
    private static final int COMMAND = 1;
    private static final int TERRAIN_PAGE = 2;
    private static final int JOB_DELIVERY = 3;
    private static final int CONTENT_SWAP = 4;
    private static final int AGENT_UPDATE = 5;
    private static final int EXTERNAL_DAMAGE = 6;
    private static final int LEADER_UPDATE = 7;
    /** A terrain page with its capture's sample tick (M3): written only when the tick is known. */
    private static final int TERRAIN_PAGE_SAMPLED = 8;

    private static final int DIPLOMACY_SETUP = 9;
    private static final int ATTRIBUTED_EXTERNAL_DAMAGE = 10;
    private static final int PRESENTATION_SETUP = 11;
    private static final int FACTION_EXPIRY = 12;
    private static final int OPEN_DIPLOMACY_SETUP = 13;

    private InputCodec() {}

    static void write(WireWriter out, InputEvent value) {
        switch (value) {
            case CommandEnvelope envelope -> {
                out.writeByte(COMMAND);
                CommandEnvelope.WIRE.write(out, envelope);
            }
            case TerrainPage page -> {
                out.writeByte(page.sampleTick() == TerrainPage.UNKNOWN ? TERRAIN_PAGE : TERRAIN_PAGE_SAMPLED);
                out.writeVarInt(page.coord().x());
                out.writeVarInt(page.coord().z());
                out.writeLong(page.sliceHash());
                if (page.sampleTick() != TerrainPage.UNKNOWN) {
                    out.writeVarLong(page.sampleTick());
                }
            }
            case AgentUpdate update -> {
                out.writeByte(AGENT_UPDATE);
                out.writeVarInt(update.agents().size());
                for (Agent agent : update.agents()) {
                    out.writeZigZag(agent.id());
                    out.writeFloat(agent.x());
                    out.writeFloat(agent.y());
                    out.writeFloat(agent.z());
                    out.writeFloat(agent.vx());
                    out.writeFloat(agent.vz());
                    out.writeFloat(agent.radius());
                }
            }
            case ExternalDamage damage -> {
                boolean attributed = damage.sourceFaction() >= 0;
                out.writeByte(attributed ? ATTRIBUTED_EXTERNAL_DAMAGE : EXTERNAL_DAMAGE);
                out.writeInt(damage.handle());
                out.writeByte(damage.kind().code());
                out.writeFloat(damage.amount());
                out.writeByte(damage.sourceKind().code());
                if (attributed) out.writeVarInt(damage.sourceFaction());
            }
            case ContentSwap swap -> {
                out.writeByte(CONTENT_SWAP);
                TemplateSetView.WIRE.write(out, TemplateSetView.of(swap.set(), TemplateIdTable.EMPTY));
            }
            case LeaderUpdate leader -> {
                out.writeByte(LEADER_UPDATE);
                out.writeVarInt(leader.slot());
                out.writeFloat(leader.x());
                out.writeFloat(leader.z());
                out.writeFloat(leader.yaw());
            }
            case FactionExpiry expiry -> {
                out.writeByte(FACTION_EXPIRY);
                out.writeVarInt(expiry.faction().value());
            }
            case PresentationSetup setup -> {
                out.writeByte(PRESENTATION_SETUP);
                FactionPresentation.WIRE.write(out, setup.presentation());
            }
            case DiplomacySetup setup -> {
                var saved = setup.snapshot();
                out.writeByte(saved.relations().isEmpty() ? DIPLOMACY_SETUP : OPEN_DIPLOMACY_SETUP);
                out.writeVarInt(saved.teams().size());
                for (int team : saved.teams()) out.writeVarInt(team);
                out.writeBoolean(saved.teamsLocked());
                out.writeVarInt(saved.bindings().size());
                for (var binding : saved.bindings()) {
                    out.writeVarInt(binding.player().value())
                            .writeVarInt(binding.faction().value());
                }
                out.writeVarInt(saved.grants().size());
                for (var grant : saved.grants()) {
                    out.writeVarInt(grant.faction().value())
                            .writeVarInt(grant.recipient().value());
                }
                if (!saved.relations().isEmpty()) {
                    for (int stance : saved.relations()) out.writeByte(stance);
                }
            }
            case JobDelivery delivery -> {
                out.writeByte(JOB_DELIVERY);
                out.writeVarInt(delivery.count());
                int last = 0;
                for (int k = 0; k < delivery.count(); k++) {
                    out.writeVarInt(delivery.id(k) - last);
                    last = delivery.id(k);
                }
            }
        }
    }

    private static DiplomacySetup readDiplomacy(WireReader in, boolean open) {
        int n = in.readVarInt(FactionSlot.MAX + 1);
        if (n == 0) throw new WireException("empty diplomacy factions");
        List<Integer> teams = new ArrayList<>(n);
        for (int f = 0; f < n; f++) teams.add(in.readVarInt(FactionSlot.MAX));
        boolean locked = in.readBoolean();
        int players = in.readVarInt(FactionSlot.MAX + 1);
        List<DiplomacyState.Binding> bindings = new ArrayList<>(players);
        for (int p = 0; p < players; p++) {
            bindings.add(new DiplomacyState.Binding(
                    new PlayerSlot(in.readVarInt(FactionSlot.MAX)), new FactionSlot(in.readVarInt(FactionSlot.MAX))));
        }
        int count = in.readVarInt((FactionSlot.MAX + 1) * (FactionSlot.MAX + 1));
        List<DiplomacyState.Grant> grants = new ArrayList<>(count);
        for (int g = 0; g < count; g++) {
            grants.add(new DiplomacyState.Grant(
                    new FactionSlot(in.readVarInt(FactionSlot.MAX)), new PlayerSlot(in.readVarInt(FactionSlot.MAX))));
        }
        List<Integer> relations = new ArrayList<>();
        if (open) {
            for (int k = 0; k < n * n; k++) relations.add(in.readUnsignedByte());
        }
        try {
            return new DiplomacySetup(new DiplomacyState.Snapshot(teams, bindings, grants, locked, relations));
        } catch (IllegalArgumentException e) {
            throw new WireException("invalid diplomacy input: " + e.getMessage());
        }
    }

    static InputEvent read(WireReader in, SliceSource slices) {
        int kind = in.readUnsignedByte();
        return switch (kind) {
            case COMMAND -> CommandEnvelope.WIRE.read(in);
            case TERRAIN_PAGE, TERRAIN_PAGE_SAMPLED -> {
                PageCoord coord = new PageCoord(in.readVarInt(), in.readVarInt());
                long hash = in.readLong();
                long sampleTick = kind == TERRAIN_PAGE_SAMPLED ? in.readVarLong() : TerrainPage.UNKNOWN;
                byte[] slice = slices.slice(hash);
                if (slice == null) {
                    throw new WireException("terrain page " + coord + " names slice " + Long.toHexString(hash)
                            + ", which no 'L' record of its segment holds");
                }
                TerrainPage page = TerrainPage.rebuild(coord, slice, sampleTick);
                if (page.sliceHash() != hash) {
                    throw new WireException(
                            "the slice of terrain page " + coord + " does not hash to " + Long.toHexString(hash));
                }
                yield page;
            }
            case AGENT_UPDATE -> {
                int n = in.readVarInt(AgentUpdate.MAX_AGENTS);
                List<Agent> agents = new ArrayList<>(n);
                for (int k = 0; k < n; k++) {
                    int id = in.readZigZagInt();
                    float x = in.readFloat();
                    float y = in.readFloat();
                    float z = in.readFloat();
                    float vx = in.readFloat();
                    float vz = in.readFloat();
                    float radius = in.readFloat();
                    try {
                        agents.add(new Agent(id, x, y, z, vx, vz, radius));
                    } catch (IllegalArgumentException e) {
                        throw new WireException("agent update: " + e.getMessage());
                    }
                }
                yield new AgentUpdate(agents);
            }
            case LEADER_UPDATE -> {
                int slot = in.readVarInt();
                float x = in.readFloat();
                float z = in.readFloat();
                float yaw = in.readFloat();
                try {
                    yield new LeaderUpdate(slot, x, z, yaw);
                } catch (IllegalArgumentException e) {
                    throw new WireException("leader update: " + e.getMessage());
                }
            }
            case EXTERNAL_DAMAGE, ATTRIBUTED_EXTERNAL_DAMAGE -> {
                int handle = in.readInt();
                int damageKind = in.readUnsignedByte();
                float amount = in.readFloat();
                int source = in.readUnsignedByte();
                try {
                    yield new ExternalDamage(
                            handle,
                            ExternalDamage.Kind.ofCode(damageKind),
                            amount,
                            ExternalDamage.SourceKind.ofCode(source),
                            kind == ATTRIBUTED_EXTERNAL_DAMAGE
                                    ? in.readVarInt(FactionSlot.MAX + 1)
                                    : dev.strategos.core.sim.combat.Damage.UNATTRIBUTED);
                } catch (IllegalArgumentException e) {
                    throw new WireException("external damage: " + e.getMessage());
                }
            }
            case CONTENT_SWAP -> {
                TemplateSetView view = TemplateSetView.WIRE.read(in);
                TemplateSet set;
                try {
                    set = view.toSet();
                } catch (IllegalArgumentException e) {
                    throw new WireException("content swap: " + e.getMessage());
                }
                if (!set.version().equals(view.version())) {
                    throw new WireException(
                            "content swap: the set decodes to " + set.version() + ", not " + view.version());
                }
                yield new ContentSwap(set);
            }
            case JOB_DELIVERY -> {
                int n = in.readVarInt(JobDelivery.MAX_IDS);
                int[] ids = new int[n];
                int last = 0;
                for (int k = 0; k < n; k++) {
                    int gap = in.readVarInt(Integer.MAX_VALUE);
                    if (gap < 1 || last > Integer.MAX_VALUE - gap) {
                        throw new WireException("path delivery: ids must rise, gap " + gap + " after " + last);
                    }
                    last += gap;
                    ids[k] = last;
                }
                yield new JobDelivery(ids);
            }
            case FACTION_EXPIRY -> new FactionExpiry(new FactionSlot(in.readVarInt(FactionSlot.MAX)));
            case DIPLOMACY_SETUP -> readDiplomacy(in, false);
            case OPEN_DIPLOMACY_SETUP -> readDiplomacy(in, true);
            case PRESENTATION_SETUP -> new PresentationSetup(FactionPresentation.WIRE.read(in));
            default -> throw new WireException("unknown input kind " + kind);
        };
    }
}
