package dev.strategos.mod.client.rts;

import dev.strategos.core.client.hud.CarrierNews;
import dev.strategos.core.client.hud.ClientFactionView;
import dev.strategos.core.client.order.CarrierOrders;
import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.core.protocol.UnitDetail;
import dev.strategos.core.protocol.Unload;
import dev.strategos.core.shared.Handle;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.client.rts.RtsMode.Pick;
import dev.strategos.mod.entity.UnitEntity;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

/**
 * The transports' clicks in RTS mode (UNIT-08, M14 T23): the right click on an own transport sends the selected land
 * units aboard, the right click on land sends the selected loaded transports to unload there, and the card's unload
 * button sends each loaded transport to the landing nearest it. The choices are {@link CarrierOrders}'; this reads the
 * world for them (the bodies, the cells that are land) and sends. Client thread only.
 */
final class RtsCarriers {
    /** How far the unload button looks for land from a hull's cell, in blocks. */
    static final int SEARCH = 24;

    private final RtsMode mode;
    private final RtsOrders orders;

    RtsCarriers(RtsMode mode, RtsOrders orders) {
        this.mode = mode;
        this.orders = orders;
    }

    /**
     * Whether the column of world block ({@code x}, {@code z}) is loaded and a unit could stand on its top: the top
     * block that stops motion or holds a fluid (the heightmap the rest of the client reads) has an empty fluid state,
     * so water, lava and a waterlogged block are out, and no lily pad lies on it (a pad over water is not ground; the
     * heightmap already passes it by for the water under it, the check keeps it so).
     */
    static boolean land(Level level, int x, int z) {
        if (!level.hasChunk(x >> 4, z >> 4)) {
            return false;
        }
        BlockPos top = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1, z);
        return level.getFluidState(top).isEmpty()
                && !level.getBlockState(top).isAir()
                && !level.getBlockState(top.above()).is(Blocks.LILY_PAD);
    }

    /** The land column nearest world column ({@code x}, {@code z}) within {@link #SEARCH} as {x, z}, null for none. */
    static int @Nullable [] nearestLand(Level level, int x, int z) {
        return CarrierOrders.nearestLand((cx, cz) -> land(level, cx, cz), x, z, SEARCH);
    }

    /**
     * The right click at {@code pick} with {@code selected}: on an own transport the selected land units board it, on
     * land each selected transport that is not known to be empty unloads there (a hull whose cargo no detail has named
     * yet is sent too: the server decides, see {@link CarrierOrders#unload}) (a click on water, or on anything else, is none of ours).
     * Shift does not queue them: both replace orders. The units left over, which take the ordinary order, or null when
     * nothing was sent.
     */
    @Nullable List<Integer> click(Pick pick, List<Integer> selected) {
        MatchJoin join = StrategosClient.match();
        Minecraft mc = Minecraft.getInstance();
        if (join == null || mc.level == null) {
            return null;
        }
        if (pick.entityId() >= 0) {
            if (!(mc.level.getEntity(pick.entityId()) instanceof UnitEntity body)
                    || body.spawnData() == null
                    || body.spawnData().matchId() != join.matchId()
                    || !join.controlsFaction(body.spawnData().faction())
                    || !CarrierOrders.isTransport(
                            StrategosClient.templates(), body.spawnData().templateIndex())) {
                return null;
            }
            TemplateSet templates = StrategosClient.templates();
            int hull = body.spawnData().handle();
            List<String> admitted = new ClientFactionView(
                            templates,
                            StrategosClient.model().faction(),
                            StrategosClient.model().buildings(),
                            StrategosClient.viewerCiv())
                    .tokens(body.spawnData().templateIndex(), CorePaths.GARRISON_CLASSES);
            Load load = CarrierOrders.load(templates, admitted, selected, this::templateOf, hull);
            boolean full = cargoOf(hull)
                    >= CarrierOrders.capacity(templates, body.spawnData().templateIndex());
            return load != null && orders.sendCarrier(load, new CarrierNews.Sent(CarrierNews.Which.LOAD, full))
                    ? CarrierOrders.othersThan(selected, load)
                    : null;
        }
        int x = (int) Math.floor(pick.x());
        int z = (int) Math.floor(pick.z());
        if (!land(mc.level, x, z)) {
            return null;
        }
        List<Unload> sent = new ArrayList<>();
        for (Unload u : CarrierOrders.unload(hulls(selected, join, mc), x - join.originX(), z - join.originZ())) {
            if (orders.sendCarrier(u, new CarrierNews.Sent(CarrierNews.Which.UNLOAD, false))) {
                sent.add(u);
            }
        }
        return sent.isEmpty() ? null : CarrierOrders.othersThan(selected, sent);
    }

    /** The card's unload button: each selected transport with cargo unloads at the land nearest it. */
    void unloadHere() {
        MatchJoin join = StrategosClient.match();
        Minecraft mc = Minecraft.getInstance();
        if (join == null || mc.level == null) {
            return;
        }
        Level level = mc.level;
        for (Unload u : CarrierOrders.unloadHere(hulls(mode.selection().handles(), join, mc), (x, z) -> {
            int[] land = nearestLand(level, x + join.originX(), z + join.originZ());
            return land == null ? null : new int[] {land[0] - join.originX(), land[1] - join.originZ()};
        })) {
            orders.sendCarrier(u, new CarrierNews.Sent(CarrierNews.Which.UNLOAD, false));
        }
    }

    /** The cargo the last details named for unit {@code handle}, {@code NO_CARGO} when none did. */
    private static int cargoOf(int handle) {
        for (UnitDetail.Unit u : StrategosClient.model().details()) {
            if (u.handle() == handle) {
                return u.cargo();
            }
        }
        return UnitDetail.NO_CARGO;
    }

    /** The selected own transports' places and cargo: those the last details named. */
    private List<CarrierOrders.Hull> hulls(List<Integer> selected, MatchJoin join, Minecraft mc) {
        List<CarrierOrders.Hull> out = new ArrayList<>();
        if (mc.level == null) {
            return out;
        }
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof UnitEntity body
                    && body.spawnData() != null
                    && body.spawnData().matchId() == join.matchId()
                    && selected.contains(body.spawnData().handle())
                    && CarrierOrders.isTransport(
                            StrategosClient.templates(), body.spawnData().templateIndex())) {
                int cargo = cargoOf(body.spawnData().handle());
                out.add(new CarrierOrders.Hull(
                        body.spawnData().handle(),
                        (int) Math.floor(body.getX()) - join.originX(),
                        (int) Math.floor(body.getZ()) - join.originZ(),
                        cargo));
            }
        }
        return out;
    }

    /** A selected unit's template index from its body, -1 for none. */
    private int templateOf(int handle) {
        var unit = StrategosClient.model().unit(Handle.index(handle));
        return unit == null ? -1 : unit.template();
    }
}
