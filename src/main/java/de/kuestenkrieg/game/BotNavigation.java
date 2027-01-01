package de.kuestenkrieg.game;

import java.util.List;
import java.util.ArrayList;

/** Independent planning layers. Only the helm selects a winner; lower layers cannot clear higher ones. */
final class BotNavigation {
    static final double SHIP_LENGTH = (3.68 + 4.2) * SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    // First ring of the normal combat radar (client: 945 * 2.5 * .62, rings at .33/.66/1).
    static final double RADAR_RING = RadarService.RADAR_RANGE * 2.5 * .62 * .33;
    static final double ROUTE_RANGE = Math.min(16 * SHIP_LENGTH, RADAR_RING);
    static final double ENCOUNTER_RANGE = 10 * SHIP_LENGTH;
    static final double NEAR_RANGE = 3 * SHIP_LENGTH;
    static final double FORWARD_RANGE = 2 * SHIP_LENGTH;
    record Course(double heading, int engineOrder) {}

    private final int phase;
    private long nextTarget = -1, nextRoute = -1, nextEncounter = -1, nextForward = -1;
    Vehicle target;
    long targetLife;
    boolean trackingPeriscope;
    BotAircraftEvasion aircraftEvasion;
    Course route, encounter, near, forward;
    Vector2 largeWaypoint, routeWaypoint;
    /** A detour point round land, kept until reached (see planRoute). */
    Vector2 detourWaypoint;
    Vector2 detourGoal;
    static final double DETOUR_REACHED = 60;
    /** A goal that has moved this far since the detour was chosen is a new goal: plan afresh. */
    static final double DETOUR_GOAL_MOVE = 400;
    /** The destroyer's distant point while it fights with its guns; kept across route updates. */
    Vector2 gunneryWaypoint;
    /** Destroyer lookouts: when each running torpedo was first seen (see DestroyerTorpedoLookout). */
    final java.util.Map<String, Double> torpedoSightings = new java.util.HashMap<>();
    boolean directAttackRoute;
    final BotCruiseAcceleration acceleration = new BotCruiseAcceleration();
    final BotHelm.Helmsman helmsman = new BotHelm.Helmsman();
    private int encounterClearChecks;
    double previousSubmarineEcho;
    boolean nearbyTraffic;

    BotNavigation(String shipId) { phase = Math.floorMod(shipId.hashCode(), 20); }

    boolean targetDue(long tick) {
        if (tick < nextTarget) return false;
        nextTarget = nextSlot(tick, 20, 7);
        return true;
    }
    boolean routeDue(long tick) {
        if (tick < nextRoute) return false;
        nextRoute = nextSlot(tick, 10, 0);
        return true;
    }
    boolean encounterDue(long tick) {
        if (tick < nextEncounter) return false;
        nextEncounter = nextSlot(tick, 10, 5);
        return true;
    }
    boolean forwardDue(long tick) {
        if (tick < nextForward) return false;
        nextForward = nextSlot(tick, 5, 3);
        return true;
    }
    private long nextSlot(long tick, int period, int slot) {
        return tick + 1 + Math.floorMod(slot - phase - (tick + 1), period);
    }
    Course selected(Course urgent) {
        return selected(urgent, null);
    }
    Course selected(Course urgent, Course aircraft) {
        return urgent != null ? urgent : near != null ? near : forward != null ? forward : encounter != null ? encounter : aircraft != null ? aircraft : route;
    }

    /** Each finer scan aims at its parent's point; a failed scan contributes no point. */
    void planRoute(Vehicle ship, Vector2 destination, int engineOrder, NavigationService navigation, WorldMap world) {
        double largeRange = planningRange(ship, world);
        // A detour round land, once chosen, is sailed to its point: the goal behind the land has not moved
        // much, so turning back the moment the direct line looks clear for a short way only leads into the
        // same coast again. It ends when the point is reached, the point itself is no longer free, or the
        // direct line to the goal is clear over the full planning range.
        if (detourWaypoint != null) {
            double toDestination = ship.position().distanceTo(destination);
            boolean reached = ship.position().distanceTo(detourWaypoint) < DETOUR_REACHED;
            boolean directClear = clearTowards(ship, destination, Math.min(toDestination, largeRange), navigation, world);
            boolean newGoal = detourGoal == null || detourGoal.distanceTo(destination) > DETOUR_GOAL_MOVE;
            // The kept point becomes the goal of the usual planning: small rocks on the way are still avoided.
            if (!reached && !directClear && !newGoal) {
                planStages(ship, detourWaypoint, ship.position().distanceTo(detourWaypoint), engineOrder, navigation, world);
                return;
            }
            detourWaypoint = null;
        }
        planStages(ship, destination, largeRange, engineOrder, navigation, world);
        if (route != null) {
            // Steering off the direct line means land is in the way: keep that detour (see above).
            Vector2 detour = largeWaypoint != null ? largeWaypoint : routeWaypoint;
            if (Math.abs(MathSupport.normalizeAngle(bearing(ship.position(), detour) - bearing(ship.position(), destination))) > 1e-6
                    && ship.position().distanceTo(detour) > DETOUR_REACHED * 2) {
                detourWaypoint = detour;
                detourGoal = destination;
            }
        }
    }

    private void planStages(Vehicle ship, Vector2 destination, double largeRange, int engineOrder,
                            NavigationService navigation, WorldMap world) {
        largeWaypoint = largeRange > ROUTE_RANGE
                ? freeWaypoint(ship, destination, largeRange, navigation, world) : null;
        Vector2 inherited = largeWaypoint == null ? destination : largeWaypoint;
        routeWaypoint = freeWaypoint(ship, inherited, ROUTE_RANGE, navigation, world);
        if (routeWaypoint == null) {
            routeWaypoint = freeWaypoint(ship, inherited, FORWARD_RANGE, navigation, world);
            engineOrder = Math.min(4, engineOrder);
        }
        if (routeWaypoint == null) {
            route = null;
            encounter = null;
            forward = null;
            near = null;
        } else route = new Course(bearing(ship.position(), routeWaypoint), engineOrder);
    }

    private static boolean clearTowards(Vehicle ship, Vector2 point, double distance, NavigationService navigation, WorldMap world) {
        if (distance < .001) return true;
        return pathClear(ship, bearing(ship.position(), point), distance, navigation, nearbyLand(ship, world, distance));
    }

    static Vector2 freeWaypoint(Vehicle ship, Vector2 destination, double range,
                               NavigationService navigation, WorldMap world) {
        double distance = Math.min(range, ship.position().distanceTo(destination));
        if (distance < .001) return destination;
        double heading = freeHeading(ship, bearing(ship.position(), destination), distance, navigation, world);
        return Double.isNaN(heading) ? null : ship.position().add(Vector2.fromHeading(heading).scale(distance));
    }

    private static double bearing(Vector2 from, Vector2 to) {
        return Math.atan2(to.x() - from.x(), to.z() - from.z());
    }

    static Course freeRoute(Vehicle ship, Course desired, double distance,
                            NavigationService navigation, WorldMap world) {
        double heading = freeHeading(ship, desired.heading(), distance, navigation, world);
        return Double.isNaN(heading) ? new Course(ship.heading(), 3) : new Course(heading, desired.engineOrder());
    }

    private static double freeHeading(Vehicle ship, double desired, double distance,
                                      NavigationService navigation, WorldMap world) {
        world = nearbyLand(ship, world, distance);
        if (pathClear(ship, desired, distance, navigation, world)) return desired;
        // Smallest deviation first. Equal choices use the current heading, avoiding arbitrary flips.
        int firstSide = MathSupport.normalizeAngle(desired - ship.heading()) >= 0 ? 1 : -1;
        for (int step = 1; step <= 18; step++) {
            for (int side : new int[]{firstSide, -firstSide}) {
                double heading = MathSupport.normalizeAngle(desired + side * step * Math.PI / 18);
                if (pathClear(ship, heading, distance, navigation, world)) return heading;
            }
        }
        return Double.NaN;
    }

    /** Only the coarse course planner expands near large coasts. Near/traffic checks stay local. */
    static double planningRange(Vehicle ship, WorldMap world) {
        double range = ROUTE_RANGE;
        for (Landmass land : world.landmasses()) {
            if (Math.abs(ship.position().x() - land.x()) <= Math.abs(land.rx()) * 1.51 + ROUTE_RANGE
                    && Math.abs(ship.position().z() - land.z()) <= Math.abs(land.rz()) * 1.51 + ROUTE_RANGE)
                range = Math.max(range, Math.max(Math.abs(land.rx()), Math.abs(land.rz())));
        }
        return range;
    }

    private static WorldMap nearbyLand(Vehicle ship, WorldMap world, double distance) {
        // Once per planning operation: exclude terrain that cannot intersect any candidate corridor.
        // 1.42 encloses rough coastlines; the extra margin includes every hull probe.
        if (world.landmasses().isEmpty()) return world;
        double range = distance + 16;
        var nearby = new ArrayList<Landmass>();
        for (Landmass land : world.landmasses()) {
            if (Math.abs(land.x() - ship.position().x()) <= range + Math.abs(land.rx()) * 1.42
                    && Math.abs(land.z() - ship.position().z()) <= range + Math.abs(land.rz()) * 1.42) nearby.add(land);
        }
        return nearby.size() == world.landmasses().size() ? world : new WorldMap(world.version(), nearby);
    }

    private static boolean pathClear(Vehicle ship, double heading, double distance,
                                     NavigationService navigation, WorldMap world) {
        if (world.landmasses().isEmpty()) return true;
        Vector2 forward = Vector2.fromHeading(heading);
        Vector2 end = ship.position().add(forward.scale(distance));
        var corridorLand = new ArrayList<Landmass>();
        double minX = Math.min(ship.position().x(), end.x()) - 16, maxX = Math.max(ship.position().x(), end.x()) + 16;
        double minZ = Math.min(ship.position().z(), end.z()) - 16, maxZ = Math.max(ship.position().z(), end.z()) + 16;
        for (Landmass land : world.landmasses()) {
            if (land.x() + Math.abs(land.rx()) * 1.42 >= minX && land.x() - Math.abs(land.rx()) * 1.42 <= maxX
                    && land.z() + Math.abs(land.rz()) * 1.42 >= minZ && land.z() - Math.abs(land.rz()) * 1.42 <= maxZ) corridorLand.add(land);
        }
        if (corridorLand.isEmpty()) return true;
        if (corridorLand.size() != world.landmasses().size()) world = new WorldMap(world.version(), corridorLand);
        // The far scan is deliberately coarse: small islands between samples are handled on approach.
        // Near safety checks keep their existing fine spacing.
        int steps = distance > NEAR_RANGE ? 8 : Math.max(1, (int) Math.ceil(distance / 8));
        for (int i = 1; i <= steps; i++) {
            if (navigation.isShipBlocked(ship, ship.position().add(forward.scale(distance * i / steps)), heading, world)) return false;
        }
        return true;
    }

    void planEncounter(Vehicle ship, List<Vehicle> ships, NavigationService navigation, WorldMap world) {
        planEncounter(ship, ships, navigation, world, List.of());
    }

    void planEncounter(Vehicle ship, List<Vehicle> ships, NavigationService navigation, WorldMap world,
                     List<BotWreckObstacle> wrecks) {
        if (route == null) { encounter = null; return; }
        if (trafficClear(ship, route, ships, ENCOUNTER_RANGE, 14, 30, wrecks)) {
            // Do not immediately revert at the boundary of a passing manoeuvre.
            if (++encounterClearChecks >= 2) encounter = null;
            return;
        }
        encounterClearChecks = 0;
        world = nearbyLand(ship, world, ENCOUNTER_RANGE);
        if (encounter != null && trafficClear(ship, encounter, ships, ENCOUNTER_RANGE, 14, 30, wrecks)
                && pathClear(ship, encounter.heading, ENCOUNTER_RANGE, navigation, world)) return;
        encounter = avoidTraffic(ship, encounter == null ? route : encounter, ships,
                ENCOUNTER_RANGE, 14, 30, navigation, world, wrecks);
    }

    void checkForward(Vehicle ship, NavigationService navigation, WorldMap world) {
        Course intended = encounter != null ? encounter : route;
        if (intended == null) { forward = null; return; }
        world = nearbyLand(ship, world, FORWARD_RANGE);
        // Check where the hull is actually going, even while the normal route already asks for a turn.
        // Precision aiming can return to the attack bearing faster than ordinary cruising.
        // Keep the avoidance course until that intended bearing is clear as well.
        if (pathClear(ship, ship.heading(), FORWARD_RANGE, navigation, world)
                && (!directAttackRoute || pathClear(ship, intended.heading(), FORWARD_RANGE, navigation, world))) {
            forward = null;
            return;
        }
        forward = freeRoute(ship, new Course(intended.heading(), Math.min(4, intended.engineOrder())),
                FORWARD_RANGE, navigation, world);
    }

    void checkNear(Vehicle ship, List<Vehicle> ships, NavigationService navigation, WorldMap world) {
        checkNear(ship, ships, navigation, world, List.of());
    }

    void checkNear(Vehicle ship, List<Vehicle> ships, NavigationService navigation, WorldMap world,
                     List<BotWreckObstacle> wrecks) {
        nearbyTraffic = false;
        Course intended = forward != null ? forward : encounter != null ? encounter : route;
        if (intended == null || trafficClear(ship, intended, ships, NEAR_RANGE, 3, SHIP_LENGTH, wrecks)) {
            near = null;
            return;
        }
        world = nearbyLand(ship, world, Math.max(16, Math.abs(ship.speed()) * 2));
        if (near != null && trafficClear(ship, near, ships, NEAR_RANGE, 3, SHIP_LENGTH, wrecks)
                && pathClear(ship, near.heading, Math.max(16, Math.abs(ship.speed()) * 2), navigation, world)) return;
        near = avoidTraffic(ship, intended, ships, NEAR_RANGE, 3, SHIP_LENGTH, navigation, world, wrecks);
    }

    private Course avoidTraffic(Vehicle ship, Course intended, List<Vehicle> ships, double range,
                                double horizon, double clearance, NavigationService navigation, WorldMap world,
                                List<BotWreckObstacle> wrecks) {
        // A single passing side prevents two friends from changing their minds together.
        // If port is blocked, stop rather than creep ahead or switch to starboard.
        double distance = range == NEAR_RANGE ? Math.max(16, Math.abs(ship.speed()) * 2) : range;
        for (int step = 1; step <= 9; step++) {
            Course proposal = new Course(MathSupport.normalizeAngle(intended.heading - step * Math.PI / 18),
                    range == NEAR_RANGE ? Math.min(5, intended.engineOrder) : intended.engineOrder);
            if (trafficClear(ship, proposal, ships, range, horizon, clearance, wrecks)
                    && pathClear(ship, proposal.heading, distance, navigation, world)) return proposal;
        }
        return new Course(ship.heading(), 2);
    }

    private boolean trafficClear(Vehicle ship, Course course, List<Vehicle> ships,
                                        double range, double horizon, double clearance, List<BotWreckObstacle> wrecks) {
        double ownSpeed = Math.max(Math.abs(ship.speed()), Math.max(0, EngineOrders.speedFor(course.engineOrder)));
        double vx = Math.sin(course.heading) * ownSpeed, vz = Math.cos(course.heading) * ownSpeed;
        for (Vehicle other : ships) {
            if (other == ship || !"active".equals(other.state()) || other.isScoutPlane()
                    || !other.teamId().equals(ship.teamId()) || !sameDepth(ship, other)) continue;
            double dx = other.position().x() - ship.position().x(), dz = other.position().z() - ship.position().z();
            double d2 = dx * dx + dz * dz;
            if (d2 > range * range) continue;
            // Reuse this scan: a close passing situation must not be slowed by the cruise startup ramp.
            if (range == NEAR_RANGE) nearbyTraffic = true;
            if (d2 < clearance * clearance) {
                // Existing close groups must be able to open up, even when normally yielding.
                double ownApproach = dx * vx + dz * vz;
                double relativeApproach = dx * (Math.sin(other.heading()) * other.speed() - vx)
                        + dz * (Math.cos(other.heading()) * other.speed() - vz);
                double actualApproach = (dx * Math.sin(ship.heading()) + dz * Math.cos(ship.heading())) * ship.speed();
                if (ownApproach < -.001 && actualApproach <= 0 && relativeApproach >= 0) continue;
                if (mustYieldTo(ship, other)) return false;
                continue;
            }
            double rvx = Math.sin(other.heading()) * other.speed() - vx;
            double rvz = Math.cos(other.heading()) * other.speed() - vz;
            double relative2 = rvx * rvx + rvz * rvz;
            double dot = dx * rvx + dz * rvz;
            // Ships already separating need not manoeuvre back into each other's way.
            if (dot >= 0) continue;
            double t = MathSupport.clamp(-dot / Math.max(.001, relative2), 0, horizon);
            double x = dx + rvx * t, z = dz + rvz * t;
            if (x * x + z * z < clearance * clearance) return false;
        }
        for (BotWreckObstacle wreck : wrecks) {
            if (!wreck.courseClear(ship, course, range, horizon)) {
                if (range == NEAR_RANGE) nearbyTraffic = true;
                return false;
            }
        }
        return true;
    }
    static boolean mustYieldTo(Vehicle vehicle, Vehicle other) {
        if (!other.isBotControlled()) return true;
        double alignment = Math.cos(vehicle.heading() - other.heading());
        double dx = other.position().x() - vehicle.position().x();
        double dz = other.position().z() - vehicle.position().z();
        double along = dx * (Math.sin(vehicle.heading()) + Math.sin(other.heading()))
                + dz * (Math.cos(vehicle.heading()) + Math.cos(other.heading()));
        return alignment > .5 && Math.abs(along) > 1
                ? along > 0 : vehicle.id().compareTo(other.id()) > 0;
    }

    // Only needed when a land escape actually requests reverse, not during every planning layer.
    static boolean reverseTrafficClear(Vehicle vehicle, List<Vehicle> vehicles) {
        Vector2 stern = Vector2.fromHeading(vehicle.heading()).scale(-1);
        for (Vehicle other : vehicles) {
            if (other == vehicle || !"active".equals(other.state()) || other.isScoutPlane()
                    || !other.teamId().equals(vehicle.teamId()) || !sameDepth(vehicle, other)) continue;
            Vector2 offset = other.position().subtract(vehicle.position());
            if (offset.x() * stern.x() + offset.z() * stern.z() >= 0
                    && offset.x() * offset.x() + offset.z() * offset.z() < SHIP_LENGTH * SHIP_LENGTH) return false;
        }
        return true;
    }

    // The coast escape outranks ordinary avoidance. Only while it runs, this cheap check keeps it from
    // driving its bow into a human fleet mate; bot friends already back off from each other on contact.
    static boolean forwardEscapeTrafficClear(Vehicle vehicle, List<Vehicle> vehicles) {
        Vector2 bow = Vector2.fromHeading(vehicle.heading());
        for (Vehicle other : vehicles) {
            if (other == vehicle || other.isBotControlled() || !"active".equals(other.state()) || other.isScoutPlane()
                    || !other.teamId().equals(vehicle.teamId()) || !sameDepth(vehicle, other)) continue;
            Vector2 offset = other.position().subtract(vehicle.position());
            double along = offset.x() * bow.x() + offset.z() * bow.z();
            double side = offset.x() * bow.z() - offset.z() * bow.x();
            if (along > 0 && along < 2 * SHIP_LENGTH && Math.abs(side) < .75 * SHIP_LENGTH) return false;
        }
        return true;
    }

    private static boolean sameDepth(Vehicle a, Vehicle b) {
        if (Math.abs(a.y() - b.y()) < 5) return true;
        // A friendly mast at periscope depth is still a surface collision obstacle.
        return a.y() >= -1 && b.isSubmarine() && b.y() + SubmarinePeriscopeGeometry.topAboveRoot(b.y()) >= -.93
                || b.y() >= -1 && a.isSubmarine() && a.y() + SubmarinePeriscopeGeometry.topAboveRoot(a.y()) >= -.93;
    }
}
