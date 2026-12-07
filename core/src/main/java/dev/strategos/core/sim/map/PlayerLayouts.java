package dev.strategos.core.sim.map;

import dev.strategos.core.content.StartSlot;
import dev.strategos.core.shared.CoreApi;
import java.util.ArrayList;
import java.util.List;

/** Deterministic, integer-only start patterns; scripts must level their pads before publishing a layout. */
@CoreApi
public final class PlayerLayouts {
    public static final int CLEARANCE_RADIUS = 12;

    public enum Pattern {
        CIRCLE,
        RIVER,
        LINES
    }

    private record Position(int x, int z, float yaw) {}

    private PlayerLayouts() {}

    public static List<StartSlot> create(MapGenerationRequest request, Pattern pattern, HeightField field) {
        int size = request.size();
        if (field.width() != size || field.depth() != size) {
            throw new IllegalArgumentException("start layout and height field dimensions differ");
        }
        List<Position> positions = switch (pattern) {
            case CIRCLE -> circle(size, request.players());
            case RIVER -> river(size, request.players());
            case LINES ->
                river(size, request.players()).stream()
                        .map(p -> new Position(size - 1 - p.z(), p.x(), (p.yaw() + 90f) % 360f))
                        .toList();
        };
        List<StartSlot> starts = new ArrayList<>(positions.size());
        for (Position position : positions) {
            int top = field.groundTop(position.x(), position.z());
            checkPad(field, position, top);
            starts.add(new StartSlot(position.x(), top + 1, position.z(), position.yaw()));
        }
        return List.copyOf(starts);
    }

    private static List<Position> circle(int size, int players) {
        int near = size / 4;
        int far = size - 1 - near;
        int lowerMiddle = size / 2 - 1;
        int upperMiddle = size / 2;
        Position west = new Position(near, lowerMiddle, 270f);
        Position east = new Position(far, upperMiddle, 90f);
        return players == 2
                ? List.of(west, east)
                : List.of(west, east, new Position(upperMiddle, near, 0f), new Position(lowerMiddle, far, 180f));
    }

    private static List<Position> river(int size, int players) {
        int west = size / 4;
        int east = size - 1 - west;
        if (players == 2) {
            return List.of(new Position(west, size / 2 - 1, 270f), new Position(east, size / 2, 90f));
        }
        int north = size / 3;
        int south = size - 1 - north;
        return List.of(
                new Position(west, north, 270f),
                new Position(east, south, 90f),
                new Position(west, south, 270f),
                new Position(east, north, 90f));
    }

    private static void checkPad(HeightField field, Position position, int top) {
        for (int dz = -CLEARANCE_RADIUS; dz <= CLEARANCE_RADIUS; dz++) {
            for (int dx = -CLEARANCE_RADIUS; dx <= CLEARANCE_RADIUS; dx++) {
                if (field.groundTop(position.x() + dx, position.z() + dz) != top) {
                    throw new IllegalArgumentException("uneven starting pad at " + position.x() + ", " + position.z());
                }
            }
        }
    }
}
