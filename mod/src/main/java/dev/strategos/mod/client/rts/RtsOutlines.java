package dev.strategos.mod.client.rts;

import dev.strategos.core.client.look.PaletteMode;
import dev.strategos.core.client.select.Selection;
import dev.strategos.core.protocol.MatchJoin;
import dev.strategos.mod.client.StrategosClient;
import dev.strategos.mod.entity.UnitEntity;
import dev.strategos.mod.entity.UnitSpawnData;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

/** The selection's glow on the unit bodies. Split out of {@link RtsMode} in M11 T2. */
final class RtsOutlines {
    private RtsOutlines() {}

    /** Selected bodies glow in their faction's colour (UNIT-03), others not. */
    static void outlines(Minecraft mc, Selection s, boolean rigActive) {
        if (mc.level == null) {
            return;
        }
        MatchJoin join = StrategosClient.match();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof UnitEntity body) {
                UnitSpawnData data = body.spawnData();
                if (data != null) {
                    var palette = StrategosClient.palette(data.matchId());
                    PaletteMode mode = StrategosClient.paletteMode();
                    body.factionColourOnClient(
                            mode != PaletteMode.DEFAULT || palette.hasExplicitColour(data.faction())
                                    ? (palette.colour(data.faction(), mode) & 0xFFFFFF)
                                    : -1);
                }
                body.selectedOnClient(data != null
                        && rigActive
                        && (join == null || data.matchId() == join.matchId())
                        && s.contains(data.handle()));
            }
        }
    }
}
