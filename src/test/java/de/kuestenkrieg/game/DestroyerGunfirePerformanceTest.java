package de.kuestenkrieg.game;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Four fully crewed player ships firing every gun as fast as the cooldowns allow, in a fleet of
 * 26 moving bots that hold fire: destroyers (five guns each) against torpedo boats (two guns each).
 * Runs alternate and repeat so JIT warmup does not favour one variant.
 */
class DestroyerGunfirePerformanceTest {

    private static final double MAX_P95_TICK_MILLIS = 10.0;
    private static final int PLAYERS = 4;
    private static final int WARMUP_TICKS = 80;
    private static final int MEASURED_TICKS = 400;
    private static final int ENGINE_HALF = 5;

    private static final Map<String, List<String>> GUNS = Map.of(
            "torpedo-boat", List.of("flak", "cannon"),
            "destroyer", List.of("flak", "flak-aft", "cannon", "cannon-aft", "cannon-mid-port", "cannon-mid-starboard"));

    private final RadarService radarService = new RadarService();
    private final NavigationService navigationService = new NavigationService();

    @Test
    void fourFiringDestroyersStayWithinTheTickBudget() {
        Map<String, List<Result>> results = new LinkedHashMap<>();
        for (int round = 0; round < 3; round++) {
            for (String type : List.of("torpedo-boat", "destroyer")) {
                results.computeIfAbsent(type, key -> new ArrayList<>()).add(run(type));
            }
        }
        results.forEach((type, runs) -> {
            Result last = runs.get(runs.size() - 1);
            for (Result run : runs) {
                System.out.printf(Locale.ROOT,
                        "Gunfire %-12s avg=%.3fms p95=%.3fms max=%.3fms shotsPerSecond=%.0f projectilesAvg=%.0f projectilesMax=%d snapshotKb=%.0f%n",
                        type, run.average, run.p95, run.max, run.shotsPerSecond, run.projectilesAverage, run.projectilesMax, run.snapshotKb);
            }
            assertTrue(last.p95 <= MAX_P95_TICK_MILLIS, type + " p95 " + last.p95);
        });
    }

    private Result run(String type) {
        GameSession session = new GameSession(setup(type));
        List<Vehicle> shooters = new ArrayList<>();
        for (int i = 0; i < PLAYERS; i++) {
            String player = "gunner-" + i;
            session.assignPlayerVehicle(player, "light", type);
            Vehicle ship = session.calculationShips().stream()
                    .filter(candidate -> player.equals(candidate.controlledBy())).findFirst().orElseThrow();
            assertEquals(type, ship.vehicleType());
            shooters.add(ship);
        }

        List<Double> durations = new ArrayList<>();
        long projectileSum = 0;
        int projectileMax = 0, shots = 0, cannonShots = 0;
        long snapshotBytes = 0;
        int snapshotSamples = 0;
        com.google.gson.Gson gson = new com.google.gson.Gson();
        java.util.Set<String> seenShots = new java.util.HashSet<>();
        for (int tick = 0; tick < WARMUP_TICKS + MEASURED_TICKS; tick++) {
            for (int i = 0; i < shooters.size(); i++) {
                String player = "gunner-" + i;
                shooters.set(i, session.calculationShips().stream()
                        .filter(candidate -> player.equals(candidate.controlledBy())).findFirst().orElse(shooters.get(i)));
            }
            long start = System.nanoTime();
            for (int i = 0; i < shooters.size(); i++) fireEveryGun(session, "gunner-" + i, shooters.get(i), type, tick);
            session.update(.1, radarService, navigationService, session.worldMap());
            double millis = (System.nanoTime() - start) / 1_000_000.0;
            if (tick < WARMUP_TICKS) {
                session.snapshot().weaponShots().forEach(shot -> seenShots.add(shot.id()));
                continue;
            }
            durations.add(millis);
            GameSnapshot snapshot = session.snapshot();
            int projectiles = snapshot.flakProjectiles().size();
            projectileSum += projectiles;
            // Size of the state every browser receives, ten times a second (Gson as an estimate).
            if (tick % 20 == 0) {
                snapshotBytes += gson.toJson(snapshot.withoutFlightTracks()).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                snapshotSamples++;
            }
            projectileMax = Math.max(projectileMax, projectiles);
            for (var shot : snapshot.weaponShots()) if (seenShots.add(shot.id())) {
                shots++;
                if (shot.id().startsWith("cannon")) cannonShots++;
            }
        }
        List<Double> sorted = durations.stream().sorted().toList();
        System.out.printf(Locale.ROOT, "Gunfire %-12s shooters active at end=%d cannon shots=%d of %d%n", type,
                shooters.stream().filter(ship -> "active".equals(ship.state())).count(), cannonShots, shots);
        return new Result(
                sorted.stream().mapToDouble(Double::doubleValue).average().orElseThrow(),
                sorted.get((int) Math.floor((sorted.size() - 1) * .95)),
                sorted.get(sorted.size() - 1),
                shots / (MEASURED_TICKS * .1),
                projectileSum / (double) MEASURED_TICKS,
                projectileMax,
                snapshotBytes / (double) snapshotSamples / 1024);
    }

    // Each gun fires up and away on its own bearing, like flak at a plane, once its cooldown allows.
    private static void fireEveryGun(GameSession session, String player, Vehicle ship, String type, int tick) {
        if (!"active".equals(ship.state())) return;
        List<String> guns = GUNS.get(type);
        for (int g = 0; g < guns.size(); g++) {
            String mount = guns.get(g);
            double yaw = ship.heading() + g * 1.1 + tick * .03;
            double pitch = mount.startsWith("flak") ? .55 : .3;
            double speed = mount.startsWith("flak") ? 110 : 140;
            double horizontal = Math.cos(pitch) * speed;
            FlakFireRequest request = new FlakFireRequest(player, ship.teamId(), ship.id(),
                    ship.position().x(), 3, ship.position().z(),
                    Math.sin(yaw) * horizontal, Math.sin(pitch) * speed, Math.cos(yaw) * horizontal,
                    yaw - ship.heading(), pitch);
            if (mount.startsWith("flak")) session.applyFireFlak(request, player, mount);
            else session.applyFireCannon(request, player, mount);
        }
    }

    private static GameSetup setup(String type) {
        List<VehicleSetup> light = new ArrayList<>(), dark = new ArrayList<>();
        double spacing = 70;
        for (int index = 0; index < 15; index++) {
            double x = (index % 5 - 2) * spacing, z = (index / 5 - 1) * spacing;
            String darkType = index % 5 == 0 ? "submarine" : "torpedo-boat";
            // The four shooter slots lie apart from the bot fleet, so no collision sinks them; the
            // other light bots are freighters, so the player assignment always takes these slots.
            if (index < PLAYERS) light.add(ship("light-" + index, "light", -900 + index * 80, 600, 0, index, type));
            else light.add(ship("light-" + index, "light", x - spacing * .45, z, Math.PI / 2, index,
                    index % 5 == 0 ? "submarine" : "freighter"));
            dark.add(ship("dark-" + index, "dark", x + spacing * .45, z, -Math.PI / 2, index, darkType));
        }
        return new GameSetup("gunfire-" + type, new WorldMap(9801, List.of()),
                List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)),
                List.of(new Vector2(-spacing, 0), new Vector2(spacing, 0)));
    }

    private static VehicleSetup ship(String id, String team, double x, double z, double heading, int index, String type) {
        return new VehicleSetup(id, team, new Vector2(x, z), MathSupport.normalizeAngle(heading), "bot",
                // Bots move but hold fire, so no shooter sinks and both variants fire the whole run.
                ENGINE_HALF, 0, 1e6, type, 0);
    }

    private record Result(double average, double p95, double max, double shotsPerSecond,
                          double projectilesAverage, int projectilesMax, double snapshotKb) {}
}
