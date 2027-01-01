package de.kuestenkrieg.game;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The name painted on a ship, such as "Z 91": given once per hull and type for a whole session and never
 * worked out again. A letter for the type (S torpedo boat, Z destroyer, H freighter, U submarine,
 * F aircraft) and a number in the colour's range. The same hull converted back to its old type gets its
 * old name again; two hulls never share one.
 */
final class ShipDesignations {
  private static final Map<String, Integer> TEAM_BASES = Map.of("light", 50, "dark", 80, "green", 110, "sand", 140);
  private static final int OTHER_TEAM_BASE = 50;

  private final Map<String, String> byHullAndType = new HashMap<>();
  private final Set<String> used = new HashSet<>();

  /** The vehicle's designation, given to it now if it has none yet. */
  String assign(Vehicle vehicle) {
    if (vehicle.designation() != null) return vehicle.designation();
    String key = vehicle.teamId() + "|" + vehicle.id() + "|" + vehicle.vehicleType();
    String designation = byHullAndType.computeIfAbsent(key, ignored -> next(vehicle));
    vehicle.designation(designation);
    return designation;
  }

  private String next(Vehicle vehicle) {
    String prefix = prefix(vehicle.vehicleType());
    int number = TEAM_BASES.getOrDefault(vehicle.teamId(), OTHER_TEAM_BASE) + trailingNumber(vehicle.id());
    while (!used.add(vehicle.teamId() + "|" + prefix + " " + number)) number++;
    return prefix + " " + number;
  }

  static String prefix(String vehicleType) {
    return switch (vehicleType) {
      case Destroyer.TYPE -> "Z";
      case Freighter.TYPE -> "H";
      case "submarine" -> "U";
      case "scout-plane" -> "F";
      default -> "S";
    };
  }

  private static int trailingNumber(String id) {
    int end = id.length(), start = end;
    while (start > 0 && Character.isDigit(id.charAt(start - 1))) start--;
    return start == end || end - start > 6 ? 0 : Integer.parseInt(id.substring(start, end));
  }
}
