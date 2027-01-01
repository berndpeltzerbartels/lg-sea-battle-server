package de.kuestenkrieg.game;

import de.kuestenkrieg.webapp.gameconfig.FleetSizeConfig;
import java.util.*;
import java.util.function.BiPredicate;

/** Capacity and slow reinforcements. Ordinary replacements keep their existing spawn mechanism. */
final class FleetPopulation {
    static final double INCREASE_INTERVAL_SECONDS = 3;
    private FleetSizeConfig sizes;
    private final Set<String> withheld = new HashSet<>();
    private double nextIncrease;
    private int nextTeam;

    void configure(FleetSizeConfig configured, double now) {
        if (!Objects.equals(sizes, configured)) {
            sizes = configured;
            nextIncrease = now + INCREASE_INTERVAL_SECONDS;
        }
    }

    boolean manages(Fleet fleet) {
        return sizes != null && (fleet.teamId().equals("light") || fleet.teamId().equals("dark"));
    }

    private int target(Fleet fleet) { return sizes.total(fleet.teamId()); }

    /**
     * The configured number of each colour's torpedo-boat slots are its bot destroyers, from two boats on and
     * always leaving one ordinary boat, so a person can still take one over. The configured total stays the same.
     */
    static int slots(FleetSizeConfig sizes, String team, String type) {
        int boats = sizes.count(team, "torpedo-boat");
        int destroyers = boats >= 2 ? Math.min(sizes.count(team, Destroyer.TYPE), boats - 1) : 0;
        return switch (type) {
            case Destroyer.TYPE -> destroyers;
            case "torpedo-boat" -> boats - destroyers;
            default -> sizes.count(team, type);
        };
    }

    private static boolean boatClass(String type) {
        return "torpedo-boat".equals(type) || Destroyer.TYPE.equals(type);
    }

    /** Torpedo boats and destroyers share the configured boat count; a person's own destroyer is a boat too. */
    private static boolean fills(Fleet fleet, Vehicle v, String type) {
        return boatClass(type) ? boatClass(v.vehicleType()) : type.equals(v.vehicleType());
    }

    private long reserved(Fleet fleet, java.util.function.Predicate<Vehicle> slot) {
        return fleet.ships().stream().filter(v -> ("active".equals(v.state())
                || "sunk".equals(v.state()) && !withheld.contains(v.id())) && slot.test(v)).count();
    }

    boolean mayReplace(Vehicle vehicle, Fleet fleet) {
        if (!manages(fleet)) return true;
        if (withheld.contains(vehicle.id())) return false;
        String type = fleet.intendedVehicleType(vehicle);
        long active = fleet.ships().stream().filter(v -> "active".equals(v.state())
                && fills(fleet, v, type)).count();
        int target = boatClass(type) ? sizes.count(fleet.teamId(), "torpedo-boat") : sizes.count(fleet.teamId(), type);
        if (active >= target) withheld.add(vehicle.id());
        return !withheld.contains(vehicle.id());
    }

    private String missingType(Fleet fleet) {
        String team = fleet.teamId();
        long boats = reserved(fleet, v -> boatClass("active".equals(v.state()) ? v.vehicleType() : fleet.intendedVehicleType(v)));
        if (boats < sizes.count(team, "torpedo-boat"))
            return reserved(fleet, fleet::isBotDestroyerSlot) < slots(sizes, team, Destroyer.TYPE) ? Destroyer.TYPE : "torpedo-boat";
        for (String type : List.of("submarine", "scout-plane")) {
            long reserved = fleet.ships().stream().filter(v -> "active".equals(v.state())
                    ? fills(fleet, v, type) : "sunk".equals(v.state()) && !withheld.contains(v.id())
                    && type.equals(fleet.intendedVehicleType(v))).count();
            if (reserved < sizes.count(team, type)) return type;
        }
        return null;
    }

    void increase(Map<String, Fleet> fleets, double now, BiPredicate<Fleet, Vehicle> place) {
        if (sizes == null || now < nextIncrease) return;
        nextIncrease = now + INCREASE_INTERVAL_SECONDS; // No catch-up burst after a pause or blocked point.
        for (int offset = 0; offset < 2; offset++) {
            int team = (nextTeam + offset) % 2;
            Fleet fleet = fleets.get(team == 0 ? "light" : "dark");
            if (fleet == null) continue;
            // A regular loss already waiting for replacement reserves its slot.
            long capacity = fleet.ships().stream().filter(v -> "active".equals(v.state())
                    || "sunk".equals(v.state()) && !withheld.contains(v.id())).count();
            String missingType = missingType(fleet);
            if (missingType == null || capacity >= target(fleet)) continue;
            Vehicle slot = fleet.ships().stream().filter(v -> withheld.contains(v.id())
                    && "sunk".equals(v.state())).findFirst().orElse(null);
            Vehicle candidate = slot == null
                    ? fleet.reinforcementCandidate(missingType)
                    : fleet.restoreSlotAs(slot, missingType);
            if (!place.test(fleet, candidate)) continue;
            if (slot == null) fleet.addReinforcement(candidate);
            else withheld.remove(slot.id());
            nextTeam = 1 - team;
            return; // One vehicle in total, across all colours and types.
        }
    }
}
