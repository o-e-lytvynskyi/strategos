package dev.strategos.core.client.order;

import dev.strategos.core.content.CorePaths;
import dev.strategos.core.content.TemplateSet;
import dev.strategos.core.content.ValuePath;
import dev.strategos.core.protocol.Load;
import dev.strategos.core.protocol.UnitSet;
import dev.strategos.core.protocol.Unload;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * The right clicks and the card button of the transports (UNIT-08, M14 T23): land units clicked on an own transport are
 * sent aboard ({@link Load}), a transport with cargo clicked on land, or told to unload here, puts its cargo ashore
 * ({@link Unload}). The server checks every rule again (ownership, room, the landing); this only chooses whether the
 * click is a boarding or an unloading and which of the selected units it sends. The rest of the selection takes the
 * click's ordinary order, as the traders' click leaves it ({@link TradeOrders}).
 */
public final class CarrierOrders {
    /** The class token of a ship, as the data gives it: what a land unit is not. */
    public static final String SHIP = "Ship";

    /** The class token of a transport. */
    public static final String TRANSPORT = "Transport";

    private CarrierOrders() {}

    /** Whether template {@code template} is a transport: a hull that holds units. */
    public static boolean isTransport(TemplateSet templates, int template) {
        return templates.has(template) && templates.byIndex(template).classes().contains(TRANSPORT);
    }

    /** Whether template {@code template} is a land unit: one a transport takes aboard (not a ship, not a building). */
    public static boolean isLandUnit(TemplateSet templates, int template) {
        return templates.has(template)
                && !templates.byIndex(template).isBuilding()
                && !templates.byIndex(template).classes().contains(SHIP);
    }

    /**
     * Whether a unit of template {@code template} is one a hull admitting the class tokens {@code admitted} takes: a
     * land unit with at least one of the tokens (the server's rule: {@code GarrisonHolder/classes}). A catapult is not
     * {@code Organic}, so it is left out and takes the click's plain move.
     */
    public static boolean boards(TemplateSet templates, List<String> admitted, int template) {
        if (!isLandUnit(templates, template)) {
            return false;
        }
        for (String token : templates.byIndex(template).classes()) {
            if (admitted.contains(token)) {
                return true;
            }
        }
        return false;
    }

    /** How many units a hull of template {@code template} holds, from {@code GarrisonHolder/capacity}: 0 for none. */
    public static int capacity(TemplateSet templates, int template) {
        ValuePath path = templates.valuePaths().byPath(CorePaths.GARRISON_CAPACITY);
        return path == null || !templates.has(template)
                ? 0
                : (int) Math.max(0, Math.round(templates.value(template, path.id())));
    }

    /** The cargo line of a transport's panel: {@code 3 / 10 aboard}. */
    public static String cargoLine(int aboard, int capacity) {
        return aboard + " / " + capacity + " aboard";
    }

    /** A selected own transport: its handle, the cell it floats in (match-local) and how many units are aboard. */
    public record Hull(int handle, int x, int z, int cargo) {}

    /** The nearest land cell a land unit could stand on, as {x, z} match-local, null when none lies near. */
    @FunctionalInterface
    public interface Shore {
        int @Nullable [] nearestLand(int x, int z);
    }

    /**
     * The boarding the click on own transport {@code hull} makes: the units among {@code selected} the hull admits
     * ({@code admitted}: its {@code GarrisonHolder/classes} as the player's faction sees them) go aboard it; null when
     * none is selected, so the click is an ordinary one. {@code templateOf} gives a unit's template, -1 for none.
     */
    public static @Nullable Load load(
            TemplateSet templates,
            List<String> admitted,
            List<Integer> selected,
            IntUnaryOperator templateOf,
            int hull) {
        int[] units = selected.stream()
                .filter(h -> h != hull && boards(templates, admitted, templateOf.applyAsInt(h)))
                .mapToInt(Integer::intValue)
                .toArray();
        return units.length == 0 ? null : new Load(UnitSet.of(units), hull);
    }

    /**
     * The land column nearest ({@code x}, {@code z}) within {@code search} blocks that {@code land} says is land, as {x,
     * z}: rings outward from the centre, each in a fixed order; null when there is none.
     */
    public static int @Nullable [] nearestLand(LandTest land, int x, int z, int search) {
        for (int r = 0; r <= search; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if ((Math.abs(dx) == r || Math.abs(dz) == r) && land.land(x + dx, z + dz)) {
                        return new int[] {x + dx, z + dz};
                    }
                }
            }
        }
        return null;
    }

    /** Whether a column is land a unit could stand on. */
    @FunctionalInterface
    public interface LandTest {
        boolean land(int x, int z);
    }

    /** The units of {@code selected} the boarding {@code load} does not send, nor the hull itself: they take the click's order. */
    public static List<Integer> othersThan(List<Integer> selected, Load load) {
        List<Integer> out = new ArrayList<>(selected.size());
        for (int handle : selected) {
            if (handle != load.transport() && !load.units().contains(handle)) {
                out.add(handle);
            }
        }
        return out;
    }

    /**
     * The unloadings of the click on land cell ({@code x}, {@code z}): each hull with cargo sails to its landing there.
     * A hull whose cargo is not known yet ({@code NO_CARGO}: no {@code unit_detail} has come for it) is sent too, and the
     * server decides: it answers an empty hull with a refusal, which costs one feed line, where skipping would turn a
     * loaded hull's click into a plain move on a detail's late arrival. Only a hull known to be empty is left out.
     */
    public static List<Unload> unload(List<Hull> hulls, int x, int z) {
        List<Unload> out = new ArrayList<>(hulls.size());
        for (Hull h : hulls) {
            if (h.cargo() != 0) {
                out.add(new Unload(h.handle(), x, z));
            }
        }
        return out;
    }

    /**
     * The card's unload button: each hull with cargo unloads at the landing nearest its own place, that is at the land
     * cell {@code shore} finds nearest the cell it floats in; a hull with no land near is left out.
     */
    public static List<Unload> unloadHere(List<Hull> hulls, Shore shore) {
        List<Unload> out = new ArrayList<>(hulls.size());
        for (Hull h : hulls) {
            int[] land = h.cargo() > 0 ? shore.nearestLand(h.x(), h.z()) : null;
            if (land != null) {
                out.add(new Unload(h.handle(), land[0], land[1]));
            }
        }
        return out;
    }

    /** The units of {@code selected} the unloadings {@code sent} do not move: they take the click's ordinary order. */
    public static List<Integer> othersThan(List<Integer> selected, List<Unload> sent) {
        List<Integer> out = new ArrayList<>(selected.size());
        for (int handle : selected) {
            boolean moved = false;
            for (Unload u : sent) {
                moved |= u.transport() == handle;
            }
            if (!moved) {
                out.add(handle);
            }
        }
        return out;
    }
}
