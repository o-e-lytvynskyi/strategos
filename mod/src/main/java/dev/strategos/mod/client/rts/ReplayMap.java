package dev.strategos.mod.client.rts;

import com.mojang.math.Axis;
import dev.strategos.core.client.camera.CameraRig;
import dev.strategos.core.client.look.FactionPalette;
import dev.strategos.core.client.model.ClientMatchModel;
import dev.strategos.core.protocol.ReplaySource;
import dev.strategos.core.shared.TerritoryGrid;
import dev.strategos.mod.client.StrategosClient;
import net.minecraft.client.gui.GuiGraphics;

/** Top-down presentation of the recorded simulation in the offline replay screen. */
final class ReplayMap {
    private ReplayMap() {}

    static void draw(
            GuiGraphics graphics,
            int width,
            int height,
            CameraRig camera,
            ReplaySource source,
            ClientMatchModel model) {
        graphics.fill(0, 0, width, height, 0xFF121B24);
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(width / 2.0, height / 2.0, 0);
        pose.mulPose(Axis.ZP.rotationDegrees((float) (180 - camera.yaw())));
        float scale = (float) (Math.min(width, height) / (4 * camera.height()));
        pose.scale(scale, scale, 1);
        pose.translate(-camera.focusX(), -camera.focusZ(), 0);
        graphics.fill(0, 0, source.sizeX(), source.sizeZ(), 0xFF283930);
        FactionPalette factions = new FactionPalette(source.presentation());
        TerritoryGrid territory = model.territory().grid();
        if (territory != null) drawTerritory(graphics, territory, factions, source, camera, width, height, scale);
        for (var deposit : model.deposits()) {
            mark(graphics, deposit.x(), deposit.z(), 1, 0xFFDFB86D);
        }
        for (var building : model.buildings()) {
            mark(graphics, building.x(), building.z(), 2, colour(factions, building.faction()));
        }
        for (var unit : model.units()) {
            mark(graphics, (int) Math.round(unit.x()), (int) Math.round(unit.z()), 0, colour(factions, unit.faction()));
        }
        pose.popPose();
    }

    private static void drawTerritory(
            GuiGraphics graphics,
            TerritoryGrid territory,
            FactionPalette factions,
            ReplaySource source,
            CameraRig camera,
            int width,
            int height,
            float scale) {
        int tile = TerritoryGrid.TILE;
        double reach = Math.hypot(width, height) / (2 * scale);
        int fromX = Math.max(0, (int) ((camera.focusX() - reach) / tile));
        int fromZ = Math.max(0, (int) ((camera.focusZ() - reach) / tile));
        int toX = Math.min(territory.tilesX(), 1 + (int) ((camera.focusX() + reach) / tile));
        int toZ = Math.min(territory.tilesZ(), 1 + (int) ((camera.focusZ() + reach) / tile));
        for (int z = fromZ; z < toZ; z++) {
            for (int x = fromX; x < toX; x++) {
                int owner = territory.owner(x, z);
                if (owner >= 0) {
                    graphics.fill(
                            x * tile,
                            z * tile,
                            Math.min(source.sizeX(), (x + 1) * tile),
                            Math.min(source.sizeZ(), (z + 1) * tile),
                            (colour(factions, owner) & 0x00FFFFFF) | 0x38000000);
                }
            }
        }
    }

    private static void mark(GuiGraphics graphics, int x, int z, int margin, int colour) {
        graphics.fill(x - margin, z - margin, x + margin + 1, z + margin + 1, colour);
    }

    private static int colour(FactionPalette factions, int faction) {
        return factions.colour(faction, StrategosClient.paletteMode());
    }
}
