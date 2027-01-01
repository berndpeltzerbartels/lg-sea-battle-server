package de.kuestenkrieg.game;

import static de.kuestenkrieg.game.GameRules.*;

import java.util.*;
import java.util.function.Supplier;
import de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig;
import de.kuestenkrieg.webapp.gameconfig.BotCombatConfig;

public final class GameSession {

    static final GameRuntimeConfig DEFAULT_RUNTIME_CONFIG = GameRuntimeConfig.defaults();
    private final Supplier<GameRuntimeConfig> runtimeConfigSource;
    private GameRuntimeConfig runtimeConfig = DEFAULT_RUNTIME_CONFIG;
    private final String id;
    private final String instanceId = java.util.UUID.randomUUID().toString();
    private final WorldMap worldMap;
    private final PeriscopeWarnings periscopeWarnings = new PeriscopeWarnings();
    final AircraftAttackWarnings aircraftWarnings = new AircraftAttackWarnings();
    final WorldMap scoutPlaneObstacleMap;
    private final Map<String, Fleet> fleets;
    /** Supply freighters on fixed sea lanes; outside the fleets, so fleet sizes and players never touch them. */
    private final List<Freighter> freighters = new ArrayList<>();
    private FreighterTraffic freighterTraffic;
    private final List<Vector2> respawnCandidates;
    private final FleetPopulation fleetPopulation = new FleetPopulation();
    private final boolean adjustableFleet;
    private WaterPointGrid waterPointGrid;
    final Vector2 patrolCenter;
    private final Map<String, Integer> destroyedShipsByTeam = new LinkedHashMap<>();
    private final Map<String, Integer> lossPointsByTeam = new LinkedHashMap<>();
    private final Map<String, Integer> killsByPlayer = new LinkedHashMap<>();
    private final Map<String, Double> nextFlakFireTimeByShipId = new LinkedHashMap<>();
    private final Map<String, Double> nextCannonFireTimeByShipId = new LinkedHashMap<>();
    final List<Torpedo> torpedoes = new ArrayList<>();
    private final List<Wreck> wrecks = new ArrayList<>();
    private long nextWreckId;
    private final Map<String, HullPose> previousWreckTargets = new HashMap<>();
    /** Until when a ship stopped at a sinking hull is not stopped again by it (ship id | wreck id). */
    private final Map<String, Double> wreckStopUntil = new HashMap<>();
    private double previousWreckCheckTime;
    private record PendingDepthCharge(String shipId, String playerId, int lane, double at) {}
    private final List<PendingDepthCharge> pendingDepthCharges = new ArrayList<>();
    private final List<DepthChargeSnapshot> depthCharges = new ArrayList<>();
    private static class DepthChargeReload {
        // Lanes 0/1 stern racks, 2/3 side throwers, 4/5 the destroyer's second pair of throwers.
        final double[] readyAt = new double[6];
        String queuedPlayer;
    }
    private final Map<String, DepthChargeReload> depthChargeReloads = new HashMap<>();
    private int nextDepthChargeId;
    static final double DEPTH_CHARGE_RADIUS = 24;
    static final double DEPTH_CHARGE_RELOAD = 4.8;
    static final double DESTROYER_OUTER_THROW = 52;
    static final double BOT_DEPTH_CHARGE_DETECTION_RADIUS = 6 * BotNavigation.SHIP_LENGTH;
    private double nextBotDepthChargeCheck;
    private final List<TorpedoImpactSnapshot> torpedoImpacts = new ArrayList<>();
    private final List<Bomb> bombs = new ArrayList<>();
    private final List<PendingBombRelease> pendingBombReleases = new ArrayList<>();
    private final List<BombImpactSnapshot> bombImpacts = new ArrayList<>();
    private final List<FlakProjectile> flakProjectiles = new ArrayList<>();
    private final List<FlakProjectileSnapshot> weaponShots = new ArrayList<>();
    private final List<ProjectileHitSnapshot> projectileHits = new ArrayList<>();
    private final List<FlakImpactSnapshot> flakImpacts = new ArrayList<>();
    private final List<RamHitSnapshot> ramHits = new ArrayList<>();
    private final Map<String, Double> ramImpactStopUntilSecondsByShipId = new LinkedHashMap<>();
    final Map<String, Integer> botScoutPlaneNonHumanAttackStreakByHumanTarget = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> botScoutPlaneNonHumanAttackStreakByPlane = new LinkedHashMap<>();
    final Map<String, Vector2> botScoutPlaneFlyThroughTargets = new LinkedHashMap<>();
    final Map<String, Double> botScoutPlaneFlyThroughUntil = new LinkedHashMap<>();
    private int nextTorpedoId = 1;
    private int nextBombId = 1;
    private int nextFlakProjectileId = 1;
    private int nextRespawnCandidateIndex;
    private int lastRespawnCandidateIndex = -1;
    private long humanRespawnSelections;
    private final Set<String> playersAwaitingRespawn = new HashSet<>();
    private final ShipDesignations designations = new ShipDesignations();
    private final List<ShipLossSnapshot> shipLosses = new ArrayList<>();
    private int nextShipLossId = 1;

    /** What sank a ship: the ship that fired, rammed or sank beside it, and with what. */
    private record LossCause(String shipId, String weapon) {}
    double nowSeconds;
    double nextBotScoutPlaneTorpedoTime;
    private String state = "running";
    private Map<String, BotGoal> lastBotGoals = Map.of();
    private GameMode mode = GameMode.ENDLESS;
    private String winningTeam;
    private Supplier<Map<String, Integer>> humanCounts = Map::of;

    synchronized void configureRound(GameMode mode, Supplier<Map<String, Integer>> humanCounts) {
        configureRound(mode, humanCounts, runtimeConfigSource.get());
    }

    synchronized void configureRound(GameMode mode, Supplier<Map<String, Integer>> humanCounts, GameRuntimeConfig initialConfiguration) {
        if (nowSeconds != 0) throw new IllegalStateException("Der Spielmodus wird vor Rundenbeginn festgelegt.");
        this.mode = Objects.requireNonNull(mode);
        this.humanCounts = Objects.requireNonNull(humanCounts);
        if (mode == GameMode.BURN_DOWN && adjustableFleet) {
            var size = initialConfiguration.fleetSize();
            if (size != null) for (Fleet fleet : fleets.values()) {
                configureInitialFleet(fleet, size);
            }
        }
    }

    /** This fleet's freighters afloat; empty on maps without them. */
    List<Freighter> activeFreighters(String teamId) {
        if (freighters.isEmpty()) return List.of();
        List<Freighter> active = new ArrayList<>(2);
        for (Freighter freighter : freighters)
            if (freighter.teamId().equals(teamId) && "active".equals(freighter.state())) active.add(freighter);
        return active;
    }

    /** The open-sea maps give the light and the dark fleet their freighters, on lanes computed once per map. */
    private record HullStart(Vector2 position, double heading, int engineOrder) {}
    private final Map<String, HullStart> freighterHomes = new HashMap<>();

    private void launchFreighters() {
        // A freighter from the setup itself (duel) keeps its start as its home and returns there after sinking.
        for (Vehicle v : allShips()) if (v instanceof Freighter f) freighterHomes.put(f.id(), new HullStart(f.position(), f.heading(), f.engineOrder()));
        if (!adjustableFleet || !fleets.containsKey("light") || !fleets.containsKey("dark")) return;
        freighterTraffic = new FreighterTraffic(worldMap, id.hashCode());
        if (!freighterTraffic.isUsable()) return;
        var size = runtimeConfigSource.get() == null ? null : runtimeConfigSource.get().fleetSize();
        int light = size == null ? FreighterTraffic.PER_FLEET : size.count("light", "freighter");
        int dark = size == null ? FreighterTraffic.PER_FLEET : size.count("dark", "freighter");
        Map<String, Integer> perTeam = new LinkedHashMap<>();
        perTeam.put("light", light);
        perTeam.put("dark", dark);
        freighters.addAll(freighterTraffic.createFreighters(perTeam));
    }

    /** The open-sea maps give each colour its bot destroyers (admin: fleet size) that people can join as gunners. */
    private void designateBotDestroyers() {
        if (!adjustableFleet) return;
        var size = runtimeConfigSource.get() == null ? null : runtimeConfigSource.get().fleetSize();
        for (Fleet fleet : fleets.values()) {
            if (!fleet.teamId().equals("light") && !fleet.teamId().equals("dark")) continue;
            long boats = fleet.ships().stream().filter(v -> v instanceof TorpedoBoat).count();
            if (boats < 2) continue;
            int wanted = size == null ? de.kuestenkrieg.webapp.gameconfig.FleetSizeConfig.DEFAULT_DESTROYERS
                    : FleetPopulation.slots(size, fleet.teamId(), Destroyer.TYPE);
            fleet.designateBotDestroyers((int) Math.min(wanted, boats - 1));
        }
    }

    /** Runs once before publication; live rounds never change their initial composition. */
    private void configureInitialFleet(Fleet fleet, de.kuestenkrieg.webapp.gameconfig.FleetSizeConfig size) {
        int total = size.total(fleet.teamId());
        if (total < 0 || total > 600) throw new IllegalArgumentException("Die Gesamtflotte muss zwischen 0 und 600 liegen.");
        fleet.trimInitialFleet(total);
        Map<String, Integer> counts = new HashMap<>();
        fleet.ships().forEach(v -> counts.merge(v.vehicleType(), 1, Integer::sum));
        for (String type : List.of(Destroyer.TYPE, "torpedo-boat", "submarine", "scout-plane")) {
            while (counts.getOrDefault(type, 0) < FleetPopulation.slots(size, fleet.teamId(), type)) {
                Vehicle surplus = fleet.ships().stream().filter(v ->
                        counts.getOrDefault(v.vehicleType(), 0) > FleetPopulation.slots(size, fleet.teamId(), v.vehicleType())).findFirst().orElse(null);
                Vehicle vehicle;
                if (surplus != null) {
                    counts.merge(surplus.vehicleType(), -1, Integer::sum);
                    vehicle = fleet.restoreSlotAs(surplus, type);
                } else vehicle = fleet.reinforcementCandidate(type);
                if (!placeReinforcement(fleet, vehicle)) throw new IllegalArgumentException("Nicht genug freie Startplätze für die Flotte.");
                if (surplus == null) fleet.addReinforcement(vehicle);
                counts.merge(type, 1, Integer::sum);
            }
        }
    }

    synchronized Optional<VehicleSnapshot> reenter(String player, String team, String preferred) {
        if (!"running".equals(state)) return Optional.empty();
        Fleet fleet = fleets.get(team);
        if (fleet == null) return Optional.empty();
        return assignPlayerShip(fleet, player, preferred == null ? fleet.previousVehicleType(player) : preferred).map(this::snapshotOf);
    }

    synchronized int torpedoBoatCapacity(String team) {
        Fleet fleet = fleets.get(team);
        if (fleet == null) return 0;
        int count = 0;
        for (Vehicle vehicle : fleet.ships())
            if (vehicle instanceof TorpedoBoat && "active".equals(vehicle.state())) count += 4;
        return count;
    }


    private final BotCalculation botCalculation;
    private final BotTargetSelection targetSelection;
    private final int simulationThreads;
    final boolean parallelBotNavigation;
    GameSession(GameSetup setup) {
        this(setup, Integer.getInteger("seaBattle.simulationThreads", 1),
                Boolean.getBoolean("seaBattle.parallelBotNavigation"));
    }

    GameSession(GameSetup setup, Supplier<GameRuntimeConfig> configuration) {
        this(setup, Integer.getInteger("seaBattle.simulationThreads", 1),
                Boolean.getBoolean("seaBattle.parallelBotNavigation"), BotAlgorithms.calculation(),
                BotAlgorithms.targetSelection(), configuration);
    }

    GameSession(GameSetup setup, int simulationThreads) {
        this(setup, simulationThreads, false);
    }

    GameSession(GameSetup setup, int simulationThreads, boolean parallelBotNavigation) {
        this(setup, simulationThreads, parallelBotNavigation, BotAlgorithms.calculation());
    }

    GameSession(GameSetup setup, int simulationThreads, boolean parallelBotNavigation, BotCalculation calculation) {
        this(setup, simulationThreads, parallelBotNavigation, calculation, BotAlgorithms.targetSelection());
    }

    GameSession(GameSetup setup, int simulationThreads, boolean parallelBotNavigation, BotCalculation calculation,
                BotTargetSelection targetSelection) {
        this(setup, simulationThreads, parallelBotNavigation, calculation, targetSelection, () -> DEFAULT_RUNTIME_CONFIG);
    }

    GameSession(GameSetup setup, int simulationThreads, boolean parallelBotNavigation, BotCalculation calculation,
                BotTargetSelection targetSelection, Supplier<GameRuntimeConfig> configuration) {
        this.runtimeConfigSource = Objects.requireNonNull(configuration, "configuration");
        this.botCalculation = Objects.requireNonNull(calculation, "calculation");
        this.targetSelection = Objects.requireNonNull(targetSelection, "targetSelection");
        if (simulationThreads != 1 && simulationThreads != 2) {
            throw new IllegalArgumentException("simulationThreads must be 1 or 2");
        }
        this.simulationThreads = simulationThreads;
        this.parallelBotNavigation = parallelBotNavigation;
        this.id = setup.id();
        this.worldMap = setup.worldMap();
        this.scoutPlaneObstacleMap = LandGeometry.obstacleMapForMinimumTerrainHeight(
                worldMap,
                Math.min(BOT_SCOUT_PLANE_TORPEDO_ATTACK_Y, BOT_SCOUT_PLANE_BOMB_ATTACK_Y) - BOT_SCOUT_PLANE_TERRAIN_CLEARANCE
        );
        this.fleets = createFleets(setup.fleets());
        this.respawnCandidates = List.copyOf(setup.respawnCandidates());
        this.adjustableFleet = Set.of("default", "dense-land", "islands", "scout-plane").contains(id);
        designateBotDestroyers();
        launchFreighters();
        // Static landscape work happens before the game loop, never on an increase tick.
        if (adjustableFleet) this.waterPointGrid = WaterPointGrid.cached(worldMap, respawnCandidates);
        this.patrolCenter = mapCenter(worldMap, respawnCandidates);
        this.fleets.keySet().forEach(teamId -> { destroyedShipsByTeam.put(teamId, 0); lossPointsByTeam.put(teamId, 0); });
    }

    GameRuntimeConfig runtimeConfig() {
        return runtimeConfig;
    }

    /** Shared algorithms read the independent configuration of the actual bot type. */
    BotCombatConfig botCombatConfig(Vehicle vehicle) {
        if (!vehicle.isBotControlled()) return DEFAULT_RUNTIME_CONFIG.torpedoBoatBot();
        return vehicle.isSubmarine() ? runtimeConfig.submarineBot().combat() : runtimeConfig.torpedoBoatBot();
    }

    double botAimErrorAngle(Vehicle vehicle, Vehicle target) {
        return vehicle.isBotControlled() && vehicle instanceof SurfaceVehicle surface
                ? surface.botAimError.angle(surface, target, botCombatConfig(vehicle).aimErrorAngle()) : 0;
    }

    private double underwaterBotRange(Vehicle observer) {
        return observer.isBotControlled() ? runtimeConfig.submarineBot().underwaterContactRange()
                : GameRules.BOT_SUBMARINE_UNDERWATER_RANGE;
    }

    WorldMap worldMap() {
        return worldMap;
    }

    List<Vector2> respawnCandidates() {
        return respawnCandidates;
    }

    synchronized List<Vector2> waterPoints() {
        if (waterPointGrid == null) waterPointGrid = WaterPointGrid.cached(worldMap, respawnCandidates);
        return waterPointGrid.points();
    }

    synchronized List<Vector2> spawnWaterPoints() {
        if (waterPointGrid == null) waterPointGrid = WaterPointGrid.cached(worldMap, respawnCandidates);
        return waterPointGrid.spawnPoints();
    }

    private boolean placeReinforcement(Fleet fleet, Vehicle vehicle) {
        List<Vector2> points = spawnWaterPoints();
        if (points.isEmpty()) return false;
        var random = new SplittableRandom(Double.doubleToLongBits(nowSeconds) ^ vehicle.id().hashCode());
        var navigation = new NavigationService();
        for (int attempt = 0; attempt < Math.min(32, points.size()); attempt++) {
            Vector2 point = points.get(random.nextInt(points.size()));
            double heading = angleTo(patrolCenter, point);
            if (activeShipsTooClose(point, Set.of()) || spawnOverlapsWreck(vehicle, point, worldMap)) continue;
            Vector2 forward = Vector2.fromHeading(heading);
            boolean clear = true;
            for (int step = 0; step <= 6; step++) {
                Vector2 ahead = point.add(forward.scale(step * BotNavigation.SHIP_LENGTH / 3));
                if (navigation.isShipBlocked(ahead, heading, worldMap)) { clear = false; break; }
            }
            if (!clear) continue;
            vehicle.respawn(point, heading, nowSeconds);
            vehicle.applyCommand(vehicle.isScoutPlane() ? ENGINE_FULL : ENGINE_ONE_THIRD, 0);
            return true;
        }
        return false;
    }

    boolean hasHumanControlledShip(Set<String> activePlayerIds) {
        if (activePlayerIds == null || activePlayerIds.isEmpty()) {
            return false;
        }
        // Gunners of a bot destroyer steer nothing but are playing; also while their ship awaits respawn.
        if (botCrewPlayersByShipId.values().stream().flatMap(Set::stream).anyMatch(activePlayerIds::contains)) return true;
        return allShips().stream()
                .anyMatch(ship -> "active".equals(ship.state())
                        && ship.controlledBy() != null
                        && activePlayerIds.contains(ship.controlledBy()));
    }

    synchronized BotNavigationDebug botNavigationDebug() {
        var plans = new ArrayList<BotNavigationDebug.Plan>();
        for (Fleet fleet : fleets.values()) for (Vehicle vehicle : fleet.ships()) {
            BotGoal goal = lastBotGoals.get(vehicle.id());
            if (goal == null || !vehicle.isBotControlled() || !"active".equals(vehicle.state())) continue;
            BotNavigation plan = vehicle instanceof SurfaceVehicle surface ? surface.botNavigation : null;
            plans.add(new BotNavigationDebug.Plan(vehicle.id(), goal.kind().name(), goal.targetShipId(),
                    new Vector2(goal.x(), goal.z()), plan == null ? null : plan.largeWaypoint,
                    plan == null ? null : plan.routeWaypoint, plan == null ? null : plan.detourWaypoint,
                    vehicle instanceof Destroyer destroyer ? destroyerMode(destroyer, goal) : null,
                    vehicle instanceof Destroyer destroyer ? destroyer.escortFreighterId : null));
        }
        return new BotNavigationDebug(instanceId, nowSeconds, List.copyOf(plans));
    }

    /** What the bot destroyer is doing, for the admin debug map. */
    private static String destroyerMode(Destroyer destroyer, BotGoal goal) {
        if (destroyer.combingTorpedoId != null) return "evade";
        if (destroyer.submarineSearch() != null || destroyer.botSubmarineAttackCourse != null) return "hunt";
        if (goal.kind() == BotGoal.Kind.ENEMY) return "fight";
        if (destroyer.escortWaypoint != null) return destroyer.engagedTargetId != null ? "escort-fire" : "escort";
        if (destroyer.escortFreighterId != null) return "join";
        return "patrol";
    }

    public synchronized GameSnapshot snapshot() {
        // Every update repeats the recent shots, so a browser missing one update still gets them.
        weaponShots.removeIf(shot -> nowSeconds - shot.firedAt() > WEAPON_SHOT_EVENT_SECONDS);
        return new GameSnapshot(
                "state",
                id,
                state,
                MathSupport.round(nowSeconds),
                allShips().stream()
                        .filter(Vehicle::isVisibleInSnapshot)
                        .map(this::snapshotOf)
                        .toList(),
                torpedoes.stream()
                        .filter(torpedo -> "running".equals(torpedo.state()) || "airborne".equals(torpedo.state()))
                        .map(Torpedo::snapshot)
                        .toList(),
                torpedoImpacts.stream()
                        .filter(impact -> nowSeconds - impact.t() <= TORPEDO_IMPACT_VISIBILITY_SECONDS)
                        .toList(),
                bombs.stream()
                        .filter(bomb -> "falling".equals(bomb.state()))
                        .map(Bomb::snapshot)
                        .toList(),
                bombImpacts.stream()
                        .filter(impact -> nowSeconds - impact.t() <= TORPEDO_IMPACT_VISIBILITY_SECONDS)
                        .toList(),
                flakProjectiles.stream()
                        .filter(projectile -> "flying".equals(projectile.state()))
                        .map(FlakProjectile::snapshot)
                        .toList(),
                List.copyOf(weaponShots),
                projectileHits.stream()
                        .filter(hit -> nowSeconds - hit.t() <= FLAK_HIT_VISIBILITY_SECONDS)
                        .toList(),
                flakImpacts.stream()
                        .filter(impact -> nowSeconds - impact.t() <= FLAK_HIT_VISIBILITY_SECONDS)
                        .toList(),
                ramHits.stream()
                        .filter(hit -> nowSeconds - hit.t() <= TORPEDO_IMPACT_VISIBILITY_SECONDS)
                        .toList(),
                Map.copyOf(destroyedShipsByTeam),
                Map.copyOf(lossPointsByTeam),
                Map.copyOf(killsByPlayer),
                instanceId,
                List.copyOf(depthCharges),
                depthChargeControls(),
                periscopeWarnings.snapshot(),
                aircraftWarnings.snapshot(),
                targetSelection.submarineDetections(nowSeconds),
                wrecks.stream().map(Wreck::snapshot).toList(), mode, winningTeam, List.copyOf(shipLosses)
        );
    }

    public synchronized GameSnapshot updatePlayerState(PlayerStateUpdate update, NavigationService navigationService, WorldMap worldMap) {
        applyPlayerState(update, navigationService, worldMap);
        return snapshot();
    }

    public synchronized void dropDepthCharges(String controller, String actor, String shipId) {
        if (!"running".equals(state)) return;
        Vehicle ship = findShipById(shipId).filter(s -> controller.equals(s.controlledBy())
                && "active".equals(s.state()) && !s.isSubmarine() && !s.isScoutPlane()).orElseThrow(
                        () -> new IllegalArgumentException("Kein aktives Torpedoboot."));
        var reload = depthChargeReloads.computeIfAbsent(shipId, ignored -> new DepthChargeReload());
        if (reload.queuedPlayer != null)
            throw new IllegalArgumentException("Eine weitere Serie ist bereits vorgemerkt.");
        if (hasPendingDepthCharges(shipId) || nowSeconds < reload.readyAt[0]) {
            reload.queuedPlayer = actor;
        } else {
            scheduleDepthChargeSalvo(ship, actor);
        }
        updateDepthCharges();
    }

    private boolean hasPendingDepthCharges(String shipId) {
        return pendingDepthCharges.stream().anyMatch(c -> c.shipId().equals(shipId));
    }

    private Map<String, DepthChargeControlSnapshot> depthChargeControls() {
        var controls = new HashMap<String, DepthChargeControlSnapshot>();
        depthChargeReloads.forEach((id, reload) -> controls.put(id, new DepthChargeControlSnapshot(
                hasPendingDepthCharges(id), reload.queuedPlayer != null, reload.readyAt[0])));
        return Map.copyOf(controls);
    }

    private void scheduleDepthChargeSalvo(Vehicle ship, String actor) {
        // Aim for a slightly overlapping diamond at steady forward speed. Limit waiting
        // when stopped/reversing; the release positions still follow the actual ship.
        double speed = Math.max(0, ship.speed());
        double separation = 36;
        double launcherOffset = 4.45 * TORPEDO_BOAT_MODEL_SCALE + speed * 0.6;
        double sideDelay = speed > 0 ? MathSupport.clamp((separation - launcherOffset) / speed, 0.1, 3) : 3;
        double sternDelay = speed > 0 ? MathSupport.clamp((separation + launcherOffset) / speed, 0.1, 6) : 6;
        pendingDepthCharges.add(new PendingDepthCharge(ship.id(), actor, 0, nowSeconds));
        pendingDepthCharges.add(new PendingDepthCharge(ship.id(), actor, 2, nowSeconds + sideDelay));
        pendingDepthCharges.add(new PendingDepthCharge(ship.id(), actor, 3, nowSeconds + sideDelay));
        if (ship instanceof Destroyer) {
            // The second pair throws farther out in the same row: the pattern grows from 96 to 152 wide.
            pendingDepthCharges.add(new PendingDepthCharge(ship.id(), actor, 4, nowSeconds + sideDelay));
            pendingDepthCharges.add(new PendingDepthCharge(ship.id(), actor, 5, nowSeconds + sideDelay));
        }
        pendingDepthCharges.add(new PendingDepthCharge(ship.id(), actor, 1, nowSeconds + sideDelay + sternDelay));
    }

    private void updateDepthCharges() {
        depthChargeReloads.entrySet().removeIf(entry -> {
            var ship = findShipById(entry.getKey()).filter(s -> "active".equals(s.state()));
            if (ship.isEmpty()) {
                pendingDepthCharges.removeIf(c -> c.shipId().equals(entry.getKey()));
                return true;
            }
            var reload = entry.getValue();
            if (reload.queuedPlayer != null && !hasPendingDepthCharges(entry.getKey()) && nowSeconds >= reload.readyAt[0]) {
                scheduleDepthChargeSalvo(ship.get(), reload.queuedPlayer);
                reload.queuedPlayer = null;
            }
            return reload.queuedPlayer == null && !hasPendingDepthCharges(entry.getKey())
                    && java.util.Arrays.stream(reload.readyAt).allMatch(t -> t <= nowSeconds);
        });
        var releases = pendingDepthCharges.iterator();
        while (releases.hasNext()) {
            var release = releases.next();
            var reload = depthChargeReloads.get(release.shipId());
            if (release.at() > nowSeconds || nowSeconds < reload.readyAt[release.lane()]) continue;
            releases.remove();
            findShipById(release.shipId()).filter(s -> "active".equals(s.state())).ifPresent(ship -> {
                Vector2 forward = Vector2.fromHeading(ship.heading());
                Vector2 right = new Vector2(Math.cos(ship.heading()), -Math.sin(ship.heading()));
                // Short free flight retains ship velocity; drag stops horizontal travel in water.
                boolean sideThrower = release.lane() >= 2;
                double side = release.lane() % 2 == 0 ? -1 : 1;
                Vector2 position = ship.position().add(forward.scale(
                                (sideThrower ? 0.1 : HullProfile.of(ship).sternZ() - 0.15) * TORPEDO_BOAT_MODEL_SCALE
                                        + ship.speed() * (sideThrower ? 1.3 : 0.7)))
                        .add(right.scale(side * (release.lane() >= 4 ? DESTROYER_OUTER_THROW
                                : sideThrower ? 24 : 0.225 * TORPEDO_BOAT_MODEL_SCALE)));
                reload.readyAt[release.lane()] = nowSeconds + DEPTH_CHARGE_RELOAD;
                depthCharges.add(new DepthChargeSnapshot("depth-charge-" + ++nextDepthChargeId, ship.id(), release.playerId(),
                        release.lane(), nowSeconds, nowSeconds + 2.5, position.x(), position.z(), ship.heading(),
                        DEPTH_CHARGE_RADIUS, false, List.of(), reload.readyAt[release.lane()]));
            });
        }
        for (int i = 0; i < depthCharges.size(); i++) {
            var charge = depthCharges.get(i);
            if (charge.exploded() || charge.explodesAt() > nowSeconds) continue;
            Vector2 center = new Vector2(charge.x(), charge.z());
            var targets = new ArrayList<String>();
            for (Vehicle target : allShips()) {
                if (target.isSubmarine() && "active".equals(target.state())
                        && target.position().distanceTo(center) <= charge.radius()
                        && sinkShip(target, charge.playerId(), new LossCause(charge.shipId(), "depth-charge"))) targets.add(target.id());
            }
            depthCharges.set(i, new DepthChargeSnapshot(charge.id(), charge.shipId(), charge.playerId(), charge.lane(),
                    charge.releasedAt(), charge.explodesAt(), charge.x(), charge.z(), charge.heading(), charge.radius(), true, List.copyOf(targets), charge.readyAt()));
        }
        depthCharges.removeIf(c -> nowSeconds - c.explodesAt() > 3);
    }

    public synchronized void assignPlayerVehicle(String playerId, String teamId, String vehicleType) {
        if (mode == GameMode.BURN_DOWN && !"running".equals(state)) return;
        Fleet fleet = fleets.get(teamId);
        if (fleet == null) {
            return;
        }
        var assigned = assignPlayerShip(fleet, playerId, vehicleType);
        if (isTwoShipDuel() && assigned.isEmpty()) throw duelSlotUnavailable();
    }

    private Optional<Vehicle> assignPlayerShip(Fleet fleet, String player, String type) {
        Optional<Vehicle> assigned = mode == GameMode.BURN_DOWN
                ? fleet.assignExistingVehicle(player, type) : fleet.assignNextShipToPlayer(player, type);
        assigned.ifPresent(ship -> prepareHumanReentry(ship, player));
        return assigned;
    }

    private void prepareHumanReentry(Vehicle ship, String player) {
        if (!playersAwaitingRespawn.remove(player) || isTwoShipDuel() || mode == GameMode.BURN_DOWN) return;
        var navigation = new NavigationService();
        Vector2 point = findHumanRespawnPosition(ship, navigation, worldMap, Set.of());
        if (!navigation.isShipBlocked(ship, point, ship.heading(), worldMap)
                && !activeShipsTooCloseExcept(point, ship) && !spawnOverlapsWreck(ship, point, worldMap)) {
            ship.respawn(point, respawnHeading(ship, point, worldMap), nowSeconds);
            ship.controlledBy(player);
            ship.nextFireTime(0);
        }
    }

    private boolean activeShipsTooCloseExcept(Vector2 point, Vehicle own) {
        double square = RESPAWN_MIN_SHIP_DISTANCE * RESPAWN_MIN_SHIP_DISTANCE;
        return allShips().stream().anyMatch(v -> v != own && "active".equals(v.state())
                && squaredDistance(point, v.position()) < square);
    }

    private boolean isTwoShipDuel() {
        return "two-ship-duel".equals(id) || "two-ship-duel-freighter".equals(id);
    }

    private DuelSlotUnavailableException duelSlotUnavailable() {
        return new DuelSlotUnavailableException();
    }

    private Vehicle additionalPlayerShip(Fleet fleet, String player, Vector2 position, double heading, String vehicle, double y) {
        if (isTwoShipDuel() || mode == GameMode.BURN_DOWN) throw duelSlotUnavailable();
        Vehicle ship = fleet.assignAdditionalShipToPlayer(player, position, heading, vehicle, y);
        prepareHumanReentry(ship, player);
        return ship;
    }

    public synchronized void addTeams(GameSetup setup) {
        for (FleetSetup fleet : setup.fleets()) {
            fleets.computeIfAbsent(fleet.teamId(), id -> new Fleet(id, createShips(fleet.ships())));
            destroyedShipsByTeam.putIfAbsent(fleet.teamId(), 0);
            lossPointsByTeam.putIfAbsent(fleet.teamId(), 0);
        }
        designateBotDestroyers();
    }

    public synchronized void restorePlayer(String player, String team, String vehicle, VehicleSnapshot previous, int score) {
        Fleet fleet = fleets.get(team);
        if (fleet == null) throw new IllegalArgumentException("Unknown team");
        if (mode == GameMode.BURN_DOWN) {
            assignPlayerShip(fleet, player, vehicle);
        } else if (isTwoShipDuel()) {
            assignPlayerShip(fleet, player, vehicle).orElseThrow(this::duelSlotUnavailable);
        } else if (previous != null) {
            fleets.values().forEach(f -> f.removeUnoccupiedShipAt(previous));
            Vector2 position = new Vector2(previous.x(), previous.z());
            // A remaining crew keeps its hull; place a departing member alongside, never inside it.
            if (allShips().stream().anyMatch(s -> "active".equals(s.state()) && s.position().distanceTo(new Vector2(previous.x(), previous.z())) < 20)) {
                position = nearbyFreeReturnPosition(previous);
            }
            Vehicle ship = fleet.assignAdditionalShipToPlayer(player, position,
                    previous.heading(), vehicle, "submarine".equals(vehicle) ? previous.y() : 0);
            ship.applyCommand(previous.engineOrder(), previous.rudderDegrees());
        } else {
            assignPlayerShip(fleet, player, vehicle);
        }
        killsByPlayer.put(player, score);
    }

    private Vector2 nearbyFreeReturnPosition(VehicleSnapshot previous) {
        var navigation = new NavigationService();
        for (int radius : new int[]{40, 60, 80}) {
            for (int direction = 0; direction < 8; direction++) {
                double angle = previous.heading() + Math.PI / 2 + direction * Math.PI / 4;
                var point = new Vector2(previous.x() + Math.sin(angle) * radius, previous.z() + Math.cos(angle) * radius);
                if (!navigation.isShipBlocked(point, previous.heading(), worldMap)
                        && allShips().stream().noneMatch(s -> "active".equals(s.state()) && s.position().distanceTo(point) < 35)) return point;
            }
        }
        throw new IllegalArgumentException("Am bisherigen Ort ist kein freier Platz fuer ein weiteres Schiff.");
    }

    public synchronized void restorePersonalScore(String player, int score) {
        killsByPlayer.put(player, score);
    }

    public synchronized void applyPlayerState(PlayerStateUpdate update, NavigationService navigationService, WorldMap worldMap) {
        Fleet fleet = fleets.get(update.teamId());
        if (fleet == null) {
            return;
        }

        if (!"running".equals(state)) return;
        Optional<Vehicle> assignedShip = fleet.assignedShip(update.playerId())
                .map(current -> mode == GameMode.BURN_DOWN ? current : fleet.changeVehicleType(current, update.vehicleType()));
        if (mode == GameMode.BURN_DOWN && (assignedShip.isEmpty()
                || !assignedShip.get().vehicleType().equals(update.vehicleType())
                || assignedShip.get().position().distanceTo(new Vector2(update.x(), update.z())) > 2 * BotNavigation.SHIP_LENGTH)) return;
        Vehicle ship = assignedShip
                .or(() -> assignPlayerShip(fleet, update.playerId(), update.vehicleType()))
                .orElseGet(() -> additionalPlayerShip(fleet,
                        update.playerId(),
                        new Vector2(update.x(), update.z()),
                        update.heading(),
                        update.vehicleType(),
                        update.y()
                ));
        ship.applyPlayerState(update, navigationService, worldMap);
        applyPendingRamImpactStop(ship);
    }

    public synchronized GameSnapshot fireTorpedo(FireTorpedoRequest request) {
        applyFireTorpedo(request);
        return snapshot();
    }

    public synchronized void applyFireTorpedo(FireTorpedoRequest request) {
        Fleet fleet = fleets.get(request.teamId());
        if (mode == GameMode.BURN_DOWN && (!"running".equals(state) || fleet == null || fleet.assignedShip(request.playerId()).isEmpty())) return;
        if (fleet == null) {
            return;
        }

        Vehicle ship = fleet.assignedShip(request.playerId())
                .or(() -> assignPlayerShip(fleet, request.playerId(), request.vehicleType()))
                .orElseGet(() -> additionalPlayerShip(fleet,
                        request.playerId(),
                        new Vector2(request.x(), request.z()),
                        request.heading(),
                        request.vehicleType(),
                        request.y()
                ));
        if (mode == GameMode.BURN_DOWN && !ship.vehicleType().equals(request.vehicleType())) return;
        if ("scout-plane".equals(request.vehicleType())) {
            if (!ship.isScoutPlane()) {
                return;
            }
            if (request.includesPlayerState()) {
                ship.applyScoutPlaneWeaponState(
                        new Vector2(request.x(), request.z()),
                        request.y(),
                        request.heading(),
                        request.speed(),
                        request.verticalSpeed()
                );
            }
            firePlayerAirTorpedo(ship, PLAYER_SCOUT_PLANE_TORPEDO_COOLDOWN_SECONDS, request.heading());
            return;
        }
        if (ship.isScoutPlane()) {
            return;
        }
        fireTorpedo(ship, 2.4, 0, request.tubeSide());
    }

    public synchronized GameSnapshot dropBomb(BombDropRequest request) {
        applyDropBomb(request);
        return snapshot();
    }

    public synchronized void applyDropBomb(BombDropRequest request) {
        Fleet fleet = fleets.get(request.teamId());
        if (mode == GameMode.BURN_DOWN && (!"running".equals(state) || fleet == null || fleet.assignedShip(request.playerId()).isEmpty())) return;
        if (fleet == null) {
            return;
        }

        Vehicle ship = fleet.assignedShip(request.playerId())
                .or(() -> assignPlayerShip(fleet, request.playerId(), null))
                .orElseThrow(() -> new IllegalStateException("No active ship available for team: " + request.teamId()));
        if (!ship.isScoutPlane() && !"scout-plane".equals(request.vehicleType())) {
            return;
        }
        if (!ship.canDropBomb(nowSeconds)) {
            return;
        }

        ship.applyScoutPlaneWeaponState(
                new Vector2(request.x(), request.z()),
                request.y(),
                request.heading(),
                request.speed(),
                request.verticalSpeed()
        );
        dropBombsFromScoutPlane(ship, BOMB_DROP_COOLDOWN_SECONDS);
        releasePendingBombs();
    }

    void dropBombsFromScoutPlane(Vehicle ship, double cooldownSeconds) {
        ship.markFired(nowSeconds, cooldownSeconds);
        for (int index = 0; index < BOMBS_PER_DROP; index += 1) {
            pendingBombReleases.add(new PendingBombRelease(
                    ship.id(),
                    nowSeconds + index * BOMB_RELEASE_INTERVAL_SECONDS,
                    index
            ));
        }
    }

    public synchronized GameSnapshot fireFlak(FlakFireRequest request) {
        applyFireFlak(request);
        return snapshot();
    }

    public synchronized GameSnapshot fireCannon(FlakFireRequest request) {
        applyFireCannon(request);
        return snapshot();
    }

    public synchronized GameSnapshot reportClientPlaneHit(ClientPlaneHitRequest request) {
        applyClientPlaneHit(request);
        return snapshot();
    }

    public synchronized void applyFireFlak(FlakFireRequest request) {
        applyFireFlak(request, request.playerId());
    }

    public synchronized void applyFireFlak(FlakFireRequest request, String shooterPlayerId) {
        applyFireFlak(request, shooterPlayerId, "flak");
    }

    /** {@code mount} is the crew station of the firing gun: "flak", or a destroyer's "flak-aft". */
    public synchronized void applyFireFlak(FlakFireRequest request, String shooterPlayerId, String mount) {
        Fleet fleet = fleets.get(request.teamId());
        if (mode == GameMode.BURN_DOWN && (!"running".equals(state) || fleet == null || fleet.assignedShip(request.playerId()).isEmpty())) return;
        if (fleet == null) {
            return;
        }

        Vehicle ship = fleet.assignedShip(request.playerId())
                .or(() -> assignPlayerShip(fleet, request.playerId(), null))
                .orElse(null);
        if (ship == null) {
            return;
        }
        if (ship.isScoutPlane() || !ship.id().equals(request.shipId()) || !canFireFlak(ship, mount)) {
            return;
        }
        if (!hasShotVelocity(request)) {
            return;
        }

        launchShell(ship, request, shooterPlayerId, mount, true);
    }

    /** The shared end of every flak and cannon shot, by people and by the bot destroyer's free guns. */
    private boolean launchShell(Vehicle ship, FlakFireRequest request, String shooterPlayerId, String mount, boolean flak) {
        if (!aimMount(ship, mount, request.weaponYaw(), request.weaponPitch())) return false;
        (flak ? nextFlakFireTimeByShipId : nextCannonFireTimeByShipId).put(gunKey(ship, mount),
                nowSeconds + (flak ? FLAK_FIRE_COOLDOWN_SECONDS : CANNON_FIRE_COOLDOWN_SECONDS));
        flakProjectiles.add(new FlakProjectile(
                (flak ? "flak-" : "cannon-") + nextFlakProjectileId++,
                ship.teamId(),
                ship.id(),
                request.x(),
                Math.max(0, request.y()),
                request.z(),
                request.vx(),
                request.vy(),
                request.vz(),
                nowSeconds, shooterPlayerId
        ).firedFrom(mount));
        weaponShots.add(flakProjectiles.get(flakProjectiles.size() - 1).snapshot());
        return true;
    }

    /** A bot destroyer's free gun; same cooldowns and projectiles as a person's shot. */
    boolean botFireGun(Vehicle ship, String mount, FlakFireRequest shot) {
        boolean flak = "flak".equals(CrewService.weaponOf(mount));
        if (!"running".equals(state) || !"active".equals(ship.state()) || !hasShotVelocity(shot)) return false;
        if (flak ? !canFireFlak(ship, mount) : !canFireCannon(ship, mount)) return false;
        return launchShell(ship, shot, "bot", mount, flak);
    }

    boolean botGunReady(Vehicle ship, String mount) {
        return "flak".equals(CrewService.weaponOf(mount)) ? canFireFlak(ship, mount) : canFireCannon(ship, mount);
    }

    public synchronized void applyFireCannon(FlakFireRequest request) {
        applyFireCannon(request, request.playerId());
    }

    public synchronized void applyFireCannon(FlakFireRequest request, String shooterPlayerId) {
        applyFireCannon(request, shooterPlayerId, "cannon");
    }

    /** {@code mount} is the crew station of the firing gun: "cannon", or a destroyer's "cannon-aft". */
    public synchronized void applyFireCannon(FlakFireRequest request, String shooterPlayerId, String mount) {
        Fleet fleet = fleets.get(request.teamId());
        if (mode == GameMode.BURN_DOWN && (!"running".equals(state) || fleet == null || fleet.assignedShip(request.playerId()).isEmpty())) return;
        if (fleet == null) {
            return;
        }

        Vehicle ship = fleet.assignedShip(request.playerId())
                .or(() -> assignPlayerShip(fleet, request.playerId(), null))
                .orElse(null);
        if (ship == null) {
            return;
        }
        if (ship.isScoutPlane() || !ship.id().equals(request.shipId()) || !canFireCannon(ship, mount)) {
            return;
        }
        if (!hasShotVelocity(request)) {
            return;
        }

        launchShell(ship, request, shooterPlayerId, mount, false);
    }

    public synchronized void applyClientPlaneHit(ClientPlaneHitRequest request) {
        applyClientPlaneHit(request, request.playerId());
    }

    public synchronized void applyClientPlaneHit(ClientPlaneHitRequest request, String shooterPlayerId) {
        Fleet fleet = fleets.get(request.teamId());
        if (mode == GameMode.BURN_DOWN && (!"running".equals(state) || fleet == null || fleet.assignedShip(request.playerId()).isEmpty())) return;
        if (fleet == null) {
            return;
        }

        Vehicle shooter = fleet.assignedShip(request.playerId())
                .orElseThrow(() -> new IllegalStateException("No active ship available for team: " + request.teamId()));
        if (shooter.isScoutPlane() || !shooter.id().equals(request.shipId())) {
            return;
        }

        Optional<Vehicle> target = allShips().stream()
                .filter(ship -> ship.id().equals(request.targetShipId()))
                .findFirst();
        if (target.isEmpty() || !target.get().isScoutPlane() || !"active".equals(target.get().state())) {
            return;
        }

        if (sinkShip(target.get(), creditFor(shooter.id(), shooterPlayerId), new LossCause(shooter.id(), "flak"))) {
            recordClientPlaneHit(request, shooter, target.get());
        }
    }

    /** Each gun reloads on its own: the forward guns keep the ship id, a destroyer's extra guns add their station. */
    private static String gunKey(Vehicle ship, String mount) {
        return "flak".equals(mount) || "cannon".equals(mount) ? ship.id() : ship.id() + "#" + mount;
    }

    /** Aims the gun at {@code mount}; false if this ship has no such gun. */
    private static boolean aimMount(Vehicle ship, String mount, double yaw, double pitch) {
        if ("flak".equals(mount)) ship.flakAim(yaw, pitch);
        else if ("cannon".equals(mount)) ship.cannonAim(yaw, pitch);
        else if (ship instanceof Destroyer destroyer && Destroyer.EXTRA_GUNS.contains(mount)) destroyer.extraGunAim(mount, yaw, pitch);
        else return false;
        return true;
    }

    private boolean canFireFlak(Vehicle ship, String mount) {
        return ship.isOnSurface() && nowSeconds >= nextFlakFireTimeByShipId.getOrDefault(gunKey(ship, mount), 0.0);
    }

    private boolean canFireCannon(Vehicle ship, String mount) {
        return nowSeconds >= nextCannonFireTimeByShipId.getOrDefault(gunKey(ship, mount), 0.0);
    }

    private boolean hasShotVelocity(FlakFireRequest request) {
        double squaredLength = request.vx() * request.vx() + request.vy() * request.vy() + request.vz() * request.vz();
        return squaredLength > 0.000001;
    }

    public synchronized void releasePlayer(String playerId) {
        fleets.values().forEach(fleet -> fleet.releasePlayer(playerId));
    }

    public synchronized void transferCrewController(String previous, String next, String team) {
        Fleet fleet = fleets.get(team);
        if (fleet != null) fleet.transferController(previous, next);
    }

    private final Map<String, Set<String>> crewedBotGunsByShipId = new HashMap<>();
    /** Game time of each bot destroyer's next cannon salvo. */
    final Map<String, Double> botCannonSalvoAt = new HashMap<>();
    /** Targets and gun timing of each bot destroyer's gunnery. */
    final Map<String, BotDestroyerGunnery.State> botGunnery = new HashMap<>();
    /** Cannons still to fire in the running salvo, with their moment, per bot destroyer. */
    final Map<String, Map<String, Double>> botSalvoQueue = new HashMap<>();
    private final Map<String, Set<String>> botCrewPlayersByShipId = new HashMap<>();

    /** People aboard a destroyer (a bot's or a player's) and their stations; the bot gunners leave those guns to them. */
    synchronized void crewedBotGuns(String shipId, Map<String, String> stationByPlayer) {
        if (stationByPlayer.isEmpty()) {
            crewedBotGunsByShipId.remove(shipId);
            botCrewPlayersByShipId.remove(shipId);
        } else {
            crewedBotGunsByShipId.put(shipId, Set.copyOf(stationByPlayer.values()));
            botCrewPlayersByShipId.put(shipId, Set.copyOf(stationByPlayer.keySet()));
        }
    }

    private void fireBotDestroyerGuns(Map<String, BotGoal> goals) {
        if (SCOUT_PLANE_EXPERIMENT_PEACEFUL_BOTS) return;
        List<Vehicle> candidates = null;
        for (Fleet fleet : fleets.values()) for (Vehicle ship : fleet.ships()) {
            // Bots man every free gun: on the colour's bot destroyer and on a player's own destroyer.
            if (!(ship instanceof Destroyer destroyer) || !"active".equals(ship.state())
                    || !(ship.isBotControlled() ? fleet.isBotDestroyerSlot(ship) : isHumanController(ship.controlledBy()))) continue;
            if (candidates == null) candidates = allShips();
            BotGoal goal = goals.get(ship.id());
            Vehicle target = goal != null && goal.kind() == BotGoal.Kind.ENEMY ? goal.target() : null;
            // A bot destroyer on its escort keeps its chosen enemy under fire without steering for it.
            if (target == null && ship.isBotControlled()) {
                Vehicle chosen = destroyer.botNavigation.target;
                if (chosen != null && chosen.lifeId() == destroyer.botNavigation.targetLife && "active".equals(chosen.state()))
                    target = chosen;
            }
            BotDestroyerGunnery.fire(this, destroyer, target, crewedBotGunsByShipId.getOrDefault(ship.id(), Set.of()), candidates);
        }
    }

    /** Active bot destroyers people may join as gunners. */
    synchronized List<VehicleSnapshot> crewableBotShips() {
        return fleets.values().stream().flatMap(fleet -> fleet.activeShips().stream()
                .filter(v -> v.isBotControlled() && fleet.isBotDestroyerSlot(v))).map(this::snapshotOf).toList();
    }

    synchronized boolean bindBotCrew(String crewKey, String team, String shipId) {
        Fleet fleet = fleets.get(team);
        return fleet != null && fleet.bindCrew(crewKey, shipId);
    }

    synchronized void unbindBotCrew(String crewKey, String team) {
        Fleet fleet = fleets.get(team);
        if (fleet != null) fleet.unbindCrew(crewKey);
    }

    public synchronized void aimCrewWeapon(String player, String team, String station, double yaw, double pitch) {
        Fleet fleet = fleets.get(team);
        if (fleet == null) return;
        fleet.assignedShip(player).ifPresent(ship -> aimMount(ship, station, yaw, pitch));
    }

    public synchronized void update(double deltaSeconds, RadarService radarService, NavigationService navigationService, WorldMap worldMap) {
        if (!"running".equals(state)) {
            return;
        }
        // Capture once: target selection, navigation and firing see the same immutable values.
        runtimeConfig = Objects.requireNonNull(runtimeConfigSource.get(), "runtime configuration");
        nowSeconds += deltaSeconds;
        fleetPopulation.configure(mode.replacesLosses() && adjustableFleet ? runtimeConfig.fleetSize() : null, nowSeconds);
        // Refill fleet slots before combat. Deaths during this tick are replaced
        // on the next tick, without waiting for their visual wrecks to disappear.
        respawnSunkShips(navigationService, worldMap, radarService);
        if (mode.replacesLosses()) fleetPopulation.increase(fleets, nowSeconds, this::placeReinforcement);
        wrecks.removeIf(wreck -> nowSeconds - wreck.sunkAt() >= WRECK_VISIBILITY_SECONDS);
        updateDepthCharges();
        if (freighterTraffic != null) freighterTraffic.update(allShips(), nowSeconds, mode.replacesLosses(), navigationService, worldMap);
        if (!TEMPORARILY_DISABLE_BOTS) {
            long botTickId = (long) Math.floor(nowSeconds * 10 + 1e-6);
            BotRound round = prepareBotRound(radarService, navigationService, worldMap);
            botCalculation.calculate(new BotSituation(this, radarService, navigationService, worldMap, round),
                    botTickId, round.goals());
            fireBotDestroyerGuns(round.goals());
            if (simulationThreads == 1) {
                allShips().stream()
                        .filter(this::isMotionIntegratedOnServer)
                        .forEach(ship -> {
                            applyPendingRamImpactStop(ship);
                            ship.update(deltaSeconds, navigationService, worldMap);
                        });
            } else {
                List<Vehicle> movingShips = allShips().stream().filter(this::isMotionIntegratedOnServer).toList();
                movingShips.forEach(this::applyPendingRamImpactStop);
                // Only independent movement runs concurrently; combat reads the completed round.
                TwoThreadSimulation.forEach(movingShips, ship -> ship.update(deltaSeconds, navigationService, worldMap));
            }
        }
        updateTorpedoes(deltaSeconds, navigationService, worldMap);
        Set<String> releasedBombIds = releasePendingBombs();
        updateBombs(deltaSeconds, releasedBombIds);
        updateFlakProjectiles(deltaSeconds);
        updateFlakHits();
        updateFlakTerrainImpacts(worldMap);
        updateRamCollisions(navigationService);
        updateWreckCollisions();
        torpedoes.removeIf(torpedo -> !torpedoVisibleInWorld(torpedo));
        torpedoImpacts.removeIf(impact -> nowSeconds - impact.t() > TORPEDO_IMPACT_VISIBILITY_SECONDS);
        bombs.removeIf(bomb -> !"falling".equals(bomb.state()));
        bombImpacts.removeIf(impact -> nowSeconds - impact.t() > TORPEDO_IMPACT_VISIBILITY_SECONDS);
        shipLosses.removeIf(loss -> nowSeconds - loss.t() > TORPEDO_IMPACT_VISIBILITY_SECONDS);
        flakProjectiles.removeIf(projectile -> !"flying".equals(projectile.state()));
        projectileHits.removeIf(hit -> nowSeconds - hit.t() > FLAK_HIT_VISIBILITY_SECONDS);
        flakImpacts.removeIf(impact -> nowSeconds - impact.t() > FLAK_HIT_VISIBILITY_SECONDS);
        ramHits.removeIf(hit -> nowSeconds - hit.t() > TORPEDO_IMPACT_VISIBILITY_SECONDS);
        checkGameOver();
    }

    public synchronized void finish() {
        state = "finished";
    }

    public synchronized void updateIdle(double deltaSeconds, RadarService radarService, NavigationService navigationService, WorldMap worldMap) {
        if (!"running".equals(state)) {
            return;
        }
        // Capture once: target selection, navigation and firing see the same immutable values.
        runtimeConfig = Objects.requireNonNull(runtimeConfigSource.get(), "runtime configuration");
        nowSeconds += deltaSeconds;
        fleetPopulation.configure(mode.replacesLosses() && adjustableFleet ? runtimeConfig.fleetSize() : null, nowSeconds);
        respawnSunkShips(navigationService, worldMap, radarService);
        if (mode.replacesLosses()) fleetPopulation.increase(fleets, nowSeconds, this::placeReinforcement);
        wrecks.removeIf(wreck -> nowSeconds - wreck.sunkAt() >= WRECK_VISIBILITY_SECONDS);
        updateDepthCharges();
        updateTorpedoes(deltaSeconds, navigationService, worldMap);
        Set<String> releasedBombIds = releasePendingBombs();
        updateBombs(deltaSeconds, releasedBombIds);
        updateFlakProjectiles(deltaSeconds);
        updateFlakHits();
        updateFlakTerrainImpacts(worldMap);
        updateWreckCollisions();
        torpedoes.removeIf(torpedo -> !torpedoVisibleInWorld(torpedo));
        torpedoImpacts.removeIf(impact -> nowSeconds - impact.t() > TORPEDO_IMPACT_VISIBILITY_SECONDS);
        bombs.removeIf(bomb -> !"falling".equals(bomb.state()));
        bombImpacts.removeIf(impact -> nowSeconds - impact.t() > TORPEDO_IMPACT_VISIBILITY_SECONDS);
        shipLosses.removeIf(loss -> nowSeconds - loss.t() > TORPEDO_IMPACT_VISIBILITY_SECONDS);
        flakProjectiles.removeIf(projectile -> !"flying".equals(projectile.state()));
        projectileHits.removeIf(hit -> nowSeconds - hit.t() > FLAK_HIT_VISIBILITY_SECONDS);
        flakImpacts.removeIf(impact -> nowSeconds - impact.t() > FLAK_HIT_VISIBILITY_SECONDS);
        ramHits.removeIf(hit -> nowSeconds - hit.t() > TORPEDO_IMPACT_VISIBILITY_SECONDS);
        checkGameOver();
    }

    public synchronized void update(double deltaSeconds) {
        throw new IllegalStateException("World navigation is required for server simulation");
    }

    private boolean isMotionIntegratedOnServer(Vehicle ship) {
        return ship.isServerSimulated() || (!ship.isScoutPlane() && isHumanController(ship.controlledBy()));
    }

    double calculationTime() { return nowSeconds; }

    List<Vehicle> calculationShips() { return allShips(); }

    record BotIntent(Vehicle contact, boolean routeUpdated, BotTargetSituation situation) {}
    record BotRound(List<Vehicle> activeVehicles, List<Vehicle> waterVehicles, RadarService.VisibilityCache cache,
                    Map<Vehicle, BotIntent> boats, Map<Vehicle, Vehicle> planes, Map<String, BotGoal> goals) {}

    private BotRound prepareBotRound(RadarService radarService, NavigationService navigationService, WorldMap worldMap) {
        if ("side-view-sandbox".equals(id)) {
            return new BotRound(List.of(), List.of(), null, Map.of(), Map.of(), Map.of());
        }
        if (radarService == null || worldMap == null) {
            return new BotRound(List.of(), List.of(), null, Map.of(), Map.of(), Map.of());
        }

        List<Vehicle> activeShips = allShips().stream()
                .filter(ship -> "active".equals(ship.state()))
                .toList();
        List<Vehicle> surfaceShips = activeShips.stream()
                .filter(ship -> !ship.isScoutPlane())
                .toList();
        // People at the guns of a bot destroyer get the same lookout reports as a helmsman.
        List<Vehicle> humanSurfaceShips = surfaceShips.stream()
                .filter(ship -> isHumanControlled(ship) || hasHumanCrew(ship))
                .toList();
        RadarService.VisibilityCache visibilityCache = radarService.visibilityCache(worldMap, activeShips);
        periscopeWarnings.update(nowSeconds, humanSurfaceShips, visibilityCache, worldMap);
        aircraftWarnings.expire(nowSeconds);
        boolean checkDepthCharges = nowSeconds >= nextBotDepthChargeCheck;
        if (checkDepthCharges) nextBotDepthChargeCheck = nowSeconds + .5;
        // One fleet pass per round, not another fleet scan for each selecting bot.
        Map<String, Map<String, Integer>> waterTargetReservations = new HashMap<>();
        for (Vehicle vehicle : surfaceShips) {
            SurfaceVehicle boat = (SurfaceVehicle) vehicle;
            if (!boat.isBotControlled()) continue;
            Map<String, Integer> assigned = waterTargetReservations.computeIfAbsent(boat.teamId(), ignored -> new HashMap<>());
            if (hasAssignedWaterTarget(boat)) assigned.merge(boat.botNavigation.target.id(), 1, Integer::sum);
        }
        Map<String, Integer> scoutPlaneTargetReservations = new LinkedHashMap<>();
        Map<Vehicle, BotIntent> boats = new LinkedHashMap<>();
        Map<Vehicle, Vehicle> planes = new LinkedHashMap<>();
        for (Vehicle ship : activeShips) {
            if (!ship.isBotControlled()) continue;
            if (ship.isScoutPlane()) {
                Vehicle target = selectBotScoutPlaneTarget(ship, activeShips, scoutPlaneTargetReservations, visibilityCache).orElse(null);
                planes.put(ship, target);
                if (target != null) scoutPlaneTargetReservations.merge(target.id(), 1, Integer::sum);
            } else {
                if (checkDepthCharges) tryBotDepthCharges(ship, visibilityCache);
                boats.put(ship, prepareBotIntent(ship, visibilityCache, waterTargetReservations.get(ship.teamId())));
            }
        }
        Map<String, BotGoal> goals = new LinkedHashMap<>();
        for (var entry : boats.entrySet()) {
            Vehicle ship = entry.getKey();
            BotIntent intent = entry.getValue();
            goals.put(ship.id(), targetSelection.goal(intent.situation(), intent.contact(), intent.routeUpdated()));
        }
        for (var entry : planes.entrySet()) {
            Vehicle target = entry.getValue(), plane = entry.getKey();
            goals.put(plane.id(), targetSelection.goal(new BotTargetSituation(this, plane, List.of(), visibilityCache,
                    scoutPlaneTargetReservations), target, true));
        }
        lastBotGoals = Map.copyOf(goals);
        return new BotRound(activeShips, surfaceShips, visibilityCache, boats, planes, lastBotGoals);
    }

    private void tryBotDepthCharges(Vehicle ship, RadarService.VisibilityCache visibilityCache) {
        if (ship.isSubmarine()) return;
        double strength = 0;
        Vehicle sonarContact = null;
        for (Vehicle target : visibilityCache.candidates(ship, BOT_DEPTH_CHARGE_DETECTION_RADIUS)) {
            if (!"active".equals(target.state()) || target.teamId().equals(ship.teamId())
                    || !target.isSubmarine() || target.isOnSurface() || target.y() >= -1) continue;
            double distance = ship.position().distanceTo(target.position());
            double echo = 1 - distance / BOT_DEPTH_CHARGE_DETECTION_RADIUS;
            if (echo > strength) { strength = echo; sonarContact = target; }
        }
        double previous = ship.surface().botNavigation.previousSubmarineEcho;
        ship.surface().botNavigation.previousSubmarineEcho = strength;
        // A confirmed enemy echo is contact even on approach, or while launchers reload.
        if (sonarContact instanceof Submarine submarine) {
            targetSelection.sonarContact(new BotTargetSituation(this, ship, List.of(), visibilityCache, Map.of()),
                    submarine, (long) Math.floor(nowSeconds * 10 + 1e-6));
        }
        // Like the visible echo meter: strongest at the closest pass, independent of speed.
        // No signal, first contact, steady or growing signal: do not drop.
        if (strength <= 0 || previous <= 0 || strength >= previous - 1e-6) return;
        if (hasPendingDepthCharges(ship.id())) return;
        var reload = depthChargeReloads.get(ship.id());
        if (reload != null && (reload.queuedPlayer != null
                || java.util.Arrays.stream(reload.readyAt).anyMatch(t -> nowSeconds < t))) return;
        dropDepthCharges(ship.controlledBy(), ship.controlledBy(), ship.id());
    }

    private Optional<Vehicle> selectBotScoutPlaneTarget(Vehicle plane, List<Vehicle> activeShips,
                                                     Map<String, Integer> targetReservations, RadarService.VisibilityCache visibilityCache) {
        List<Vehicle> candidates = activeShips.stream()
                .filter(ship -> !ship.teamId().equals(plane.teamId()))
                .filter(ship -> !ship.isScoutPlane())
                .filter(ship -> !ship.isFullySubmerged())
                .filter(ship -> !ship.isAtPeriscopeDepth())
                .toList();
        long tick = (long) Math.floor(nowSeconds * 10 + 1e-6);
        BotTargetSituation situation = new BotTargetSituation(this, plane, candidates, visibilityCache, targetReservations);
        targetSelection.observe(situation, tick);
        return Optional.ofNullable(situation.validate(targetSelection.select(situation, tick)));
    }

    private boolean hasHumanCrew(Vehicle ship) {
        Set<String> crew = botCrewPlayersByShipId.get(ship.id());
        return crew != null && crew.stream().anyMatch(this::isHumanController);
    }

    boolean isHumanControlled(Vehicle ship) {
        return isHumanController(ship.controlledBy());
    }

    void recordBotScoutPlaneAttack(Vehicle plane, Vehicle target) {
        if (isHumanControlled(target)) {
            clearBotScoutPlaneNonHumanAttackStreakForHuman(plane.teamId(), target.id());
            return;
        }
        activeHumanTargetsForScoutPlaneTeam(plane.teamId()).forEach(human -> {
            String key = scoutPlaneHumanAttackStreakKey(plane.teamId(), human.id());
            botScoutPlaneNonHumanAttackStreakByHumanTarget.merge(key, 1, Integer::sum);
            botScoutPlaneNonHumanAttackStreakByPlane
                    .computeIfAbsent(plane.id(), ignored -> new LinkedHashMap<>())
                    .merge(key, 1, Integer::sum);
        });
    }

    private void clearBotScoutPlaneNonHumanAttackStreakForHuman(String attackingTeamId, String humanShipId) {
        String key = scoutPlaneHumanAttackStreakKey(attackingTeamId, humanShipId);
        botScoutPlaneNonHumanAttackStreakByHumanTarget.remove(key);
        botScoutPlaneNonHumanAttackStreakByPlane.values()
                .forEach(streaks -> streaks.remove(key));
        botScoutPlaneNonHumanAttackStreakByPlane.entrySet()
                .removeIf(entry -> entry.getValue().isEmpty());
    }

    List<Vehicle> activeHumanTargetsForScoutPlaneTeam(String teamId) {
        return allShips().stream()
                .filter(candidate -> "active".equals(candidate.state()))
                .filter(candidate -> !candidate.teamId().equals(teamId))
                .filter(candidate -> !candidate.isScoutPlane())
                .filter(this::isHumanControlled)
                .toList();
    }

    String scoutPlaneHumanAttackStreakKey(String attackingTeamId, String humanShipId) {
        return attackingTeamId + ">" + humanShipId;
    }

    private BotIntent prepareBotIntent(Vehicle ship, RadarService.VisibilityCache visibilityCache, Map<String, Integer> assignedTargets) {
        BotNavigation plan = ship.surface().botNavigation;
        long tick = (long) Math.floor(nowSeconds * 10 + 1e-6);
        boolean targetSelectionDue = plan.targetDue(tick);
        List<Vehicle> targets = targetSelectionDue ? visibleTargets(ship, visibilityCache) : List.of();
        BotTargetSituation situation = new BotTargetSituation(this, ship, targets, visibilityCache, Map.of(), assignedTargets);
        if (targetSelectionDue) {
            targetSelection.observe(situation, tick);
            Vehicle nextTarget = situation.validate(targetSelection.select(situation, tick));
            if (nextTarget != plan.target || nextTarget != null && nextTarget.lifeId() != plan.targetLife) {
                plan.trackingPeriscope = false;
            }
            if (hasAssignedWaterTarget(ship.surface())) {
                String previousId = plan.target.id();
                int count = assignedTargets.getOrDefault(previousId, 0);
                if (count <= 1) assignedTargets.remove(previousId);
                else assignedTargets.put(previousId, count - 1);
            }
            plan.target = nextTarget;
            plan.targetLife = plan.target == null ? -1 : plan.target.lifeId();
            if (hasAssignedWaterTarget(ship.surface())) assignedTargets.merge(plan.target.id(), 1, Integer::sum);
        }
        Vehicle contact = observedBotTarget(ship, plan, visibilityCache);
        return new BotIntent(contact, plan.routeDue(tick), situation);
    }

    private static boolean hasAssignedWaterTarget(SurfaceVehicle vehicle) {
        Vehicle target = vehicle.botNavigation.target;
        return target != null && target.lifeId() == vehicle.botNavigation.targetLife
                && "active".equals(target.state()) && !target.teamId().equals(vehicle.teamId());
    }

    private Vehicle observedBotTarget(Vehicle ship, BotNavigation plan, RadarService.VisibilityCache cache) {
        Vehicle target = plan.target;
        if (target == null || target.lifeId() != plan.targetLife || !"active".equals(target.state())) {
            plan.trackingPeriscope = false;
            return null;
        }
        if (ship.isFullySubmerged()) {
            plan.trackingPeriscope = false;
            return isUnderwaterBotContact(ship, target) && target.isFullySubmerged() ? target : null;
        }
        // Forget tracking as soon as the mast submerges or leaves range, not when the search timer expires.
        plan.trackingPeriscope = isVisiblePeriscopeRamContact(ship, target, plan.trackingPeriscope);
        return isStrategicHumanContact(ship, target) || cache.isVisible(ship, target, RadarService.RADAR_RANGE)
                || plan.trackingPeriscope ? target : null;
    }

    private static Vector2 mapCenter(WorldMap map, List<Vector2> spawns) {
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (Landmass land : map.landmasses()) {
            minX = Math.min(minX, land.x() - Math.abs(land.rx()));
            maxX = Math.max(maxX, land.x() + Math.abs(land.rx()));
            minZ = Math.min(minZ, land.z() - Math.abs(land.rz()));
            maxZ = Math.max(maxZ, land.z() + Math.abs(land.rz()));
        }
        if (map.landmasses().isEmpty()) {
            for (Vector2 spawn : spawns) {
                minX = Math.min(minX, spawn.x()); maxX = Math.max(maxX, spawn.x());
                minZ = Math.min(minZ, spawn.z()); maxZ = Math.max(maxZ, spawn.z());
            }
        }
        return Double.isFinite(minX) ? new Vector2((minX + maxX) / 2, (minZ + maxZ) / 2) : new Vector2(0, 0);
    }

    boolean submarineHasAscentShot(Vehicle ship, Vehicle target) {
        if (Math.abs(relativeBearing(ship, target.position())) > botCombatConfig(ship).fireArc()) return false;
        Vector2 muzzle = torpedoMuzzlePosition(ship, ship.heading(), 1);
        return torpedoLineHitsShip(muzzle, Vector2.fromHeading(ship.heading()), target,
                botCombatConfig(ship).fireMaxRange(), TORPEDO_HULL_MARGIN)
                && !torpedoLaunchWouldHitFriendlyShip(ship, muzzle, ship.heading());
    }

    static double botPeriscopeRamDetectionRange(Vehicle target) {
        double speed=Math.abs(target.speed());
        double lengths=PERISCOPE_SIGHT_LENGTHS[0];
        if (speed <= PERISCOPE_SIGHT_SPEEDS[0]) return BOT_PERISCOPE_RAM_SHIP_LENGTH*lengths/BOT_PERISCOPE_AHEAD_FACTOR;
        for(int i=1;i<PERISCOPE_SIGHT_SPEEDS.length;i++) {
            lengths=mix(PERISCOPE_SIGHT_LENGTHS[i-1],PERISCOPE_SIGHT_LENGTHS[i],
                    (speed-PERISCOPE_SIGHT_SPEEDS[i-1])/(PERISCOPE_SIGHT_SPEEDS[i]-PERISCOPE_SIGHT_SPEEDS[i-1]));
            if(speed<=PERISCOPE_SIGHT_SPEEDS[i])break;
        }
        // This base range is multiplied by the bearing factor at the observer.
        return BOT_PERISCOPE_RAM_SHIP_LENGTH*lengths/BOT_PERISCOPE_AHEAD_FACTOR;
    }

    private static double mix(double start, double end, double ratio) {
        return start + (end - start) * MathSupport.clamp(ratio, 0, 1);
    }

    private List<Vehicle> visibleTargets(Vehicle ship, RadarService.VisibilityCache visibilityCache) {
        if (ship.isFullySubmerged()) {
            return visibilityCache.candidates(ship, underwaterBotRange(ship)).stream()
                    .filter(target -> !target.teamId().equals(ship.teamId()))
                    .filter(target -> isUnderwaterBotContact(ship, target) && target.isFullySubmerged())
                    .toList();
        }
        return visibilityCache.candidates(ship, RadarService.HUMAN_TARGET_RANGE).stream()
                .filter(target -> !target.teamId().equals(ship.teamId()))
                .filter(target -> !target.isScoutPlane())
                .filter(target -> isStrategicHumanContact(ship, target)
                        || visibilityCache.isVisible(ship, target, RadarService.RADAR_RANGE)
                        || isVisiblePeriscopeRamContact(ship, target,
                            ship.surface().botNavigation.trackingPeriscope && ship.surface().botNavigation.target == target
                                    && ship.surface().botNavigation.targetLife == target.lifeId()))
                .toList();
    }

    boolean isUnderwaterBotContact(Vehicle observer, Vehicle target) {
        return observer.isSubmarine() && target.isSubmarine() && !target.isOnSurface()
                && !observer.id().equals(target.id()) && "active".equals(target.state())
                && observer.position().distanceTo(target.position()) <= underwaterBotRange(observer);
    }

    boolean isVisiblePeriscopeRamContact(Vehicle observer, Vehicle target) {
        return isVisiblePeriscopeRamContact(observer, target, false);
    }

    boolean isVisiblePeriscopeRamContact(Vehicle observer, Vehicle target, boolean tracking) {
        // The depth order changes immediately; visibility changes only when the mast actually submerges.
        if (!target.isSubmarine() || target.isOnSurface()
                || target.y() + SubmarinePeriscopeGeometry.topAboveRoot(target.y()) <= 0) return false;
        double dx = target.position().x() - observer.position().x();
        double dz = target.position().z() - observer.position().z();
        double distance = Math.hypot(dx, dz);
        if (distance < 1e-9) return true;
        if (tracking) return distance <= botPeriscopeRamDetectionRange(target) * BOT_PERISCOPE_AHEAD_FACTOR;
        double forward = (dx * Math.sin(observer.heading()) + dz * Math.cos(observer.heading())) / distance;
        if (forward < -1e-9) return false;
        double directionFactor = .3 + (BOT_PERISCOPE_AHEAD_FACTOR-.3) * MathSupport.clamp(forward, 0, 1);
        return distance <= botPeriscopeRamDetectionRange(target) * directionFactor;
    }

    boolean isStrategicHumanContact(Vehicle observer, Vehicle target) {
        return isHumanControlled(target)
                && target.isOnSurface()
                && observer.position().distanceTo(target.position()) > RadarService.RADAR_RANGE;
    }

    List<Vehicle> activeTeamShips(String teamId) {
        return allShips().stream()
                .filter(ship -> teamId.equals(ship.teamId()))
                .filter(ship -> "active".equals(ship.state()))
                .toList();
    }

    private void updateRamCollisions(NavigationService navigationService) {
        List<Vehicle> activeShips = allShips().stream()
                .filter(ship -> "active".equals(ship.state()))
                .filter(ship -> !ship.isScoutPlane())
                .toList();
        for (int i = 0; i < activeShips.size(); i += 1) {
            Vehicle left = activeShips.get(i);
            for (int j = i + 1; j < activeShips.size(); j += 1) {
                if (!"active".equals(left.state())) break;
                Vehicle right = activeShips.get(j);
                if (!"active".equals(right.state())) continue;
                if (left.position().distanceTo(right.position()) > broadPhaseRadius(left, right)) {
                    continue;
                }

                RamDepthMode ramDepthMode = ramDepthMode(left, right);
                if (ramDepthMode == RamDepthMode.NONE) {
                    continue;
                }
                if (ramDepthMode == RamDepthMode.PERISCOPE) {
                    resolvePeriscopeRamCollision(left, right);
                    continue;
                }
                if (ramDepthMode == RamDepthMode.SUBMERGED_SUBMARINES) {
                    resolveSubmergedSubmarineRamCollision(left, right);
                    continue;
                }

                RamImpact leftImpact = ramImpact(left, right);
                RamImpact rightImpact = ramImpact(right, left);
                boolean hullsOverlap = hullsOverlap(left, right);
                if (!leftImpact.hits() && !rightImpact.hits() && !hullsOverlap) {
                    continue;
                }

                if (hullsOverlap && left.isBotControlled() && right.isBotControlled()) {
                    preventNewBotHullOverlap(left.surface(), right.surface(), navigationService);
                }
                if (left.teamId().equals(right.teamId()) && left.isBotControlled() && right.isBotControlled()) {
                    backOffYieldingFriend(left, right);
                    backOffYieldingFriend(right, left);
                    continue;
                }

                if (left.isBotControlled() && right.isBotControlled()) {
                    resolveGlancingRam(left, right);
                    continue;
                }

                double collisionSpeed = ramCollisionSpeed(left, right);
                if (collisionSpeed < ramDamageMinClosingSpeed(left, right)) {
                    if (left.isSubmarine() || right.isSubmarine()) {
                        stopAfterRamImpact(left);
                        stopAfterRamImpact(right);
                    } else {
                        resolveGlancingRam(left, right);
                    }
                    continue;
                }

                // The heavier class always wins and only stops; equal classes use the rules below.
                int leftRank = hullRamRank(left), rightRank = hullRamRank(right);
                if (leftRank != rightRank) {
                    Vehicle winner = leftRank < rightRank ? left : right;
                    sinkShipByRam(winner == left ? right : left, winner);
                    stopAfterRamImpact(winner);
                    continue;
                }

                boolean headOnCollision = isCleanHeadOnCollision(left, right, leftImpact, rightImpact);
                boolean rearEndCollision = isRearEndCollision(left, right, leftImpact, rightImpact);
                boolean glancingCollision = isGlancingCollision(left, right);
                if (headOnCollision || rearEndCollision) {
                    sinkShipByRam(left, right);
                    sinkShipByRam(right, left);
                } else if (glancingCollision) {
                    resolveGlancingRam(left, right);
                } else if (leftImpact.hits() || rightImpact.hits()) {
                    resolveSideRamBySpeed(left, right);
                } else {
                    resolveSideRamBySpeed(left, right);
                }
            }
        }
    }

    private RamDepthMode ramDepthMode(Vehicle left, Vehicle right) {
        if (ramBelowSurface(left) || ramBelowSurface(right)) {
            return ramBelowSurface(left) && ramBelowSurface(right)
                    && Math.abs(left.y() - right.y()) <= .89 * TORPEDO_BOAT_MODEL_SCALE
                    ? RamDepthMode.SUBMERGED_SUBMARINES
                    : RamDepthMode.NONE;
        }
        if (ramAtPeriscopeDepth(left) || ramAtPeriscopeDepth(right)) {
            return RamDepthMode.PERISCOPE;
        }
        return RamDepthMode.HULL;
    }

    // Compare actual model heights with the surface hull's keel, never the dive command.
    private boolean ramBelowSurface(Vehicle ship) {
        return ship.isSubmarine() && ship.y() + SubmarinePeriscopeGeometry.topAboveRoot(ship.y()) < RAM_SURFACE_KEEL_Y;
    }

    private boolean ramAtPeriscopeDepth(Vehicle ship) {
        return ship.isSubmarine() && !ramBelowSurface(ship)
                && ship.y() + RAM_SUBMARINE_HULL_TOP < RAM_SURFACE_KEEL_Y;
    }

    private boolean ramOnSurface(Vehicle ship) {
        return !ramBelowSurface(ship) && !ramAtPeriscopeDepth(ship);
    }

    private void resolveSubmergedSubmarineRamCollision(Vehicle left, Vehicle right) {
        if (left.isBotControlled() && right.isBotControlled()) {
            return;
        }
        boolean leftHits = submergedSubmarineRamHit(left, right);
        boolean rightHits = submergedSubmarineRamHit(right, left);
        if (!leftHits && !rightHits) {
            return;
        }
        if (ramCollisionSpeed(left, right) < SUBMARINE_RAM_DAMAGE_MIN_CLOSING_SPEED) {
            stopAfterRamImpact(left);
            stopAfterRamImpact(right);
            return;
        }
        sinkShipByRam(left, right);
        sinkShipByRam(right, left);
    }

    private void resolvePeriscopeRamCollision(Vehicle left, Vehicle right) {
        if (left.isBotControlled() && right.isBotControlled()) {
            return;
        }
        // Two boats at periscope depth: whoever rams, both go down.
        if (ramAtPeriscopeDepth(left) && ramAtPeriscopeDepth(right)) {
            if (!submarineBowHit(left, right) && !submarineBowHit(right, left)) return;
            if (ramCollisionSpeed(left, right) < SUBMARINE_RAM_DAMAGE_MIN_CLOSING_SPEED) {
                stopAfterRamImpact(left);
                stopAfterRamImpact(right);
                return;
            }
            sinkShipByRam(left, right);
            sinkShipByRam(right, left);
            return;
        }
        boolean leftSubmarineSinks = ramAtPeriscopeDepth(left)
                && (periscopeRamHit(right, left) || periscopeHitsSurfaceHull(left, right));
        boolean rightSubmarineSinks = ramAtPeriscopeDepth(right)
                && (periscopeRamHit(left, right) || periscopeHitsSurfaceHull(right, left));
        if (!leftSubmarineSinks && !rightSubmarineSinks) {
            return;
        }
        if (leftSubmarineSinks) {
            sinkShipByRam(left, right);
            stopAfterRamImpact(right);
        }
        if (rightSubmarineSinks) {
            sinkShipByRam(right, left);
            stopAfterRamImpact(left);
        }
    }

    private boolean periscopeRamHit(Vehicle attacker, Vehicle target) {
        if (!ramAtPeriscopeDepth(target) || !ramOnSurface(attacker)) {
            return false;
        }
        double attackerBowZ = HullProfile.of(attacker).bowZ();
        for (double bowOffset : List.of(attackerBowZ, attackerBowZ - 1.15, attackerBowZ - 2.3)) {
            Vector2 attackerBow = attacker.position()
                    .add(Vector2.fromHeading(attacker.heading()).scale(bowOffset * TORPEDO_BOAT_MODEL_SCALE));
            if (attackerBow.distanceTo(target.position()) <= SUBMARINE_PERISCOPE_RAM_RADIUS) {
                return true;
            }
        }
        return false;
    }

    private boolean periscopeHitsSurfaceHull(Vehicle submarine, Vehicle surfaceShip) {
        if (!ramAtPeriscopeDepth(submarine)
                || !ramOnSurface(surfaceShip)) {
            return false;
        }
        return pointInsideShipHull(
                submarine.position(),
                surfaceShip,
                SUBMARINE_PERISCOPE_RAM_RADIUS / TORPEDO_BOAT_MODEL_SCALE
        );
    }

    private boolean submergedSubmarineRamHit(Vehicle attacker, Vehicle target) {
        if (!ramBelowSurface(attacker) || !ramBelowSurface(target)) {
            return false;
        }
        return submarineBowHit(attacker, target);
    }

    private boolean submarineBowHit(Vehicle attacker, Vehicle target) {
        for (double bowOffset : List.of(RAM_BOW_OFFSET, RAM_BOW_OFFSET - 1.15, RAM_BOW_OFFSET - 2.3)) {
            Vector2 attackerBow = attacker.position()
                    .add(Vector2.fromHeading(attacker.heading()).scale(bowOffset * TORPEDO_BOAT_MODEL_SCALE));
            if (attackerBow.distanceTo(target.position()) <= SUBMERGED_SUBMARINE_RAM_RADIUS) {
                return true;
            }
        }
        return false;
    }

    /**
     * Ramming rank on the surface: freighter and destroyer, then torpedo boat, then a surfaced submarine.
     * (A submarine at periscope depth always loses to a surface hull; that is handled before.)
     */
    static int hullRamRank(Vehicle ship) {
        if (ship instanceof Freighter || ship instanceof Destroyer) return 1;
        if (ship.isSubmarine()) return 3;
        return 2;
    }

    private void preventNewBotHullOverlap(SurfaceVehicle left, SurfaceVehicle right, NavigationService navigation) {
        // A setup already containing overlapping hulls must still be able to move apart.
        if (hullsOverlapAt(left.motionStartPosition, left.motionStartHeading, HullProfile.of(left),
                right.motionStartPosition, right.motionStartHeading, HullProfile.of(right))) return;
        Vector2 leftPosition = left.position(), rightPosition = right.position();
        Vector2 normal = leftPosition.subtract(rightPosition).normalized();
        double leftTravel = leftPosition.distanceTo(left.motionStartPosition);
        double rightTravel = rightPosition.distanceTo(right.motionStartPosition);
        // Only bodies moving into the contact are corrected; stationary or escaping boats stay put.
        double leftInward = Math.max(0, -dot(leftPosition.subtract(left.motionStartPosition), normal));
        double rightInward = Math.max(0, dot(rightPosition.subtract(right.motionStartPosition), normal));
        double sum = leftInward + rightInward;
        double leftShare = sum > .000001 ? leftInward / sum : .5;
        double rightShare = 1 - leftShare;
        double rotationTravel = (Math.abs(MathSupport.normalizeAngle(left.heading() - left.motionStartHeading))
                + Math.abs(MathSupport.normalizeAngle(right.heading() - right.motionStartHeading))) * BotNavigation.SHIP_LENGTH;
        double high = Math.min(BotNavigation.SHIP_LENGTH * .25, Math.max(BotNavigation.SHIP_LENGTH * .05, leftTravel + rightTravel + rotationTravel + .1));
        placeContactBodies(left, right, leftPosition, rightPosition, normal, high, leftShare, rightShare);
        if (!hullsOverlap(left, right)) {
            double low = 0;
            // Rare contact correction only: bounded search, no additional fleet loop.
            for (int step = 0; step < 5; step++) {
                double middle = (low + high) * .5;
                placeContactBodies(left, right, leftPosition, rightPosition, normal, middle, leftShare, rightShare);
                if (hullsOverlap(left, right)) low = middle;
                else high = middle;
            }
            placeContactBodies(left, right, leftPosition, rightPosition, normal, high, leftShare, rightShare);
            if (!navigation.isShipBlocked(left, left.position(), left.heading(), worldMap)
                    && !navigation.isShipBlocked(right, right.position(), right.heading(), worldMap)) return;
        }
        left.position = leftPosition;
        right.position = rightPosition;
        if (restoreMotionIfClear(left, right) || restoreMotionIfClear(right, left)) return;
        left.position = left.motionStartPosition;
        left.heading = left.motionStartHeading;
        right.position = right.motionStartPosition;
        right.heading = right.motionStartHeading;
        stopPenetratingMotion(left);
        stopPenetratingMotion(right);
    }

    private static double dot(Vector2 a, Vector2 b) { return a.x() * b.x() + a.z() * b.z(); }

    private void placeContactBodies(SurfaceVehicle left, SurfaceVehicle right, Vector2 leftPosition,
                                    Vector2 rightPosition, Vector2 normal, double distance, double leftShare, double rightShare) {
        left.position = leftShare == 0 ? leftPosition : leftPosition.add(normal.scale(distance * leftShare));
        right.position = rightShare == 0 ? rightPosition : rightPosition.subtract(normal.scale(distance * rightShare));
    }

    private void stopPenetratingMotion(SurfaceVehicle vehicle) {
        vehicle.speed = 0;
        vehicle.applyCommand(ENGINE_STOP, vehicle.rudderDegrees());
        // Retain angular momentum: a glancing hull can keep turning along its neighbour.
    }

    private boolean restoreMotionIfClear(SurfaceVehicle vehicle, SurfaceVehicle other) {
        if (vehicle.position().equals(vehicle.motionStartPosition) && vehicle.heading() == vehicle.motionStartHeading) return false;
        Vector2 currentPosition = vehicle.position();
        double currentHeading = vehicle.heading();
        vehicle.position = vehicle.motionStartPosition;
        if (!hullsOverlap(vehicle, other)) {
            stopPenetratingMotion(vehicle);
            return true;
        }
        vehicle.heading = vehicle.motionStartHeading;
        if (!hullsOverlap(vehicle, other)) {
            stopPenetratingMotion(vehicle);
            return true;
        }
        vehicle.position = currentPosition;
        vehicle.heading = currentHeading;
        return false;
    }

    private void backOffYieldingFriend(Vehicle vehicle, Vehicle other) {
        if (!vehicle.isBotControlled() || !BotNavigation.mustYieldTo(vehicle, other)) return;
        Vector2 offset = other.position().subtract(vehicle.position());
        Vector2 motion = Vector2.fromHeading(vehicle.heading()).scale(vehicle.speed());
        // A boat already leaving a close group must not be pinned by the contact response.
        if (offset.x() * motion.x() + offset.z() * motion.z() < 0) return;
        vehicle.backOffAfterGlancingRam(nowSeconds, BOT_GLANCING_RAM_BACKOFF_SECONDS, other);
    }

    private void resolveGlancingRam(Vehicle left, Vehicle right) {
        double side = Math.signum(MathSupport.normalizeAngle(right.heading() - left.heading()));
        if (side == 0) {
            side = 1;
        }
        resolveGlancingShip(left, right, -side * RAM_GLANCING_HEADING_IMPULSE);
        resolveGlancingShip(right, left, side * RAM_GLANCING_HEADING_IMPULSE);
    }

    private void resolveGlancingShip(Vehicle ship, Vehicle other, double headingImpulse) {
        if (ship.isBotControlled()) {
            ship.backOffAfterGlancingRam(nowSeconds, BOT_GLANCING_RAM_BACKOFF_SECONDS, other);
        } else {
            ship.glanceOff(headingImpulse, 0.55);
        }
    }

    private void resolveSideRamBySpeed(Vehicle left, Vehicle right) {
        double leftSpeed = Math.max(0, left.speed());
        double rightSpeed = Math.max(0, right.speed());
        if (leftSpeed >= rightSpeed) {
            sinkShipByRam(right, left);
            stopAfterRamImpact(left);
        } else {
            sinkShipByRam(left, right);
            stopAfterRamImpact(right);
        }
    }

    private void stopAfterRamImpact(Vehicle ship) {
        ship.stopAfterRamImpact();
        if ("active".equals(ship.state())) {
            ramImpactStopUntilSecondsByShipId.put(ship.id(), nowSeconds + RAM_IMPACT_STOP_HOLD_SECONDS);
        } else {
            ramImpactStopUntilSecondsByShipId.remove(ship.id());
        }
    }

    private void applyPendingRamImpactStop(Vehicle ship) {
        Double stopUntilSeconds = ramImpactStopUntilSecondsByShipId.get(ship.id());
        if (stopUntilSeconds == null) {
            return;
        }
        if (!"active".equals(ship.state()) || nowSeconds > stopUntilSeconds) {
            ramImpactStopUntilSecondsByShipId.remove(ship.id());
            return;
        }
        ship.stopAfterRamImpact();
    }

    private void sinkShipByRam(Vehicle target, Vehicle attacker) {
        boolean sunk = sinkShip(target, attacker.controlledBy(), new LossCause(attacker.id(), "ram"));
        if (sunk) {
            recordRamHit(attacker, target);
        }
    }

    private boolean isGlancingCollision(Vehicle left, Vehicle right) {
        double relativeHeading = angularDistance(left.heading(), right.heading());
        return relativeHeading < RAM_GLANCING_COLLISION_ANGLE;
    }

    private boolean isCleanHeadOnCollision(Vehicle left, Vehicle right, RamImpact leftImpact, RamImpact rightImpact) {
        if (angularDistance(left.heading(), right.heading()) <= Math.toRadians(135)) {
            return false;
        }
        if (leftImpact.isCleanBowHit() && rightImpact.isCleanBowHit()) {
            return true;
        }

        LocalHullPoint rightCenterFromLeft = localHullPoint(right.position(), left);
        LocalHullPoint leftCenterFromRight = localHullPoint(left.position(), right);
        return rightCenterFromLeft.forward() > 0
                && leftCenterFromRight.forward() > 0
                && Math.abs(rightCenterFromLeft.right()) <= 0.55
                && Math.abs(leftCenterFromRight.right()) <= 0.55;
    }

    private boolean isRearEndCollision(Vehicle left, Vehicle right, RamImpact leftImpact, RamImpact rightImpact) {
        return angularDistance(left.heading(), right.heading()) < RAM_GLANCING_COLLISION_ANGLE
                && (leftImpact.isSternHit() || rightImpact.isSternHit());
    }

    private double ramCollisionSpeed(Vehicle left, Vehicle right) {
        Vector2 separation = right.position().subtract(left.position()).normalized();
        Vector2 leftVelocity = Vector2.fromHeading(left.heading()).scale(left.speed());
        Vector2 rightVelocity = Vector2.fromHeading(right.heading()).scale(right.speed());
        Vector2 relativeVelocity = leftVelocity.subtract(rightVelocity);
        return Math.max(0, relativeVelocity.x() * separation.x() + relativeVelocity.z() * separation.z());
    }

    private double ramDamageMinClosingSpeed(Vehicle left, Vehicle right) {
        return left.isSubmarine() || right.isSubmarine()
                ? SUBMARINE_RAM_DAMAGE_MIN_CLOSING_SPEED
                : RAM_DAMAGE_MIN_CLOSING_SPEED;
    }

    /** Two torpedo boats keep the former fixed radius; a longer hull reaches further. */
    private static double broadPhaseRadius(Vehicle left, Vehicle right) {
        return (HullProfile.of(left).broadPhaseHalfLength() + HullProfile.of(right).broadPhaseHalfLength())
                * TORPEDO_BOAT_MODEL_SCALE;
    }

    private RamImpact ramImpact(Vehicle attacker, Vehicle target) {
        if (attacker.speed() < 1.8) {
            return RamImpact.miss();
        }

        RamImpact bestImpact = RamImpact.miss();
        double attackerBow = HullProfile.of(attacker).bowZ();
        for (double bowOffset : List.of(attackerBow, attackerBow - 1.15, attackerBow - 2.3)) {
            RamImpact impact = ramImpactAt(attacker, target, bowOffset);
            if (impact.sideScore() > bestImpact.sideScore() || (impact.hits() && !bestImpact.hits())) {
                bestImpact = impact;
            }
        }
        return bestImpact;
    }

    private RamImpact ramImpactAt(Vehicle attacker, Vehicle target, double bowOffset) {
        Vector2 attackerBow = attacker.position()
                .add(Vector2.fromHeading(attacker.heading()).scale(bowOffset * TORPEDO_BOAT_MODEL_SCALE));
        LocalHullPoint hit = localHullPoint(attackerBow, target);
        HullProfile hull = HullProfile.of(target);
        if (!hull.forwardInside(hit.forward(), RAM_SIDE_MARGIN)) {
            return RamImpact.miss();
        }

        double halfWidth = hull.halfWidthAt(hit.forward());
        if (Math.abs(hit.right()) > halfWidth + RAM_SIDE_MARGIN) {
            return RamImpact.miss();
        }

        double relativeHeading = angularDistance(attacker.heading(), target.heading());
        double sideAngleError = Math.abs((Math.PI / 2) - Math.min(relativeHeading, Math.PI - relativeHeading));
        boolean sideAngle = sideAngleError <= RAM_SIDE_ANGLE_TOLERANCE;
        boolean sideHit = hit.forward() >= hull.ramSideForwardMin()
                && hit.forward() <= hull.ramSideForwardMax()
                && sideAngle;
        boolean bowHit = hit.forward() > hull.bowZ() - 1.15;
        boolean cleanBowHit = hit.forward() > hull.bowZ() - 0.78
                && Math.abs(hit.right()) <= Math.max(0.16, halfWidth + RAM_SIDE_MARGIN * 0.22);
        boolean sternHit = hit.forward() < hull.sternZ() + 1.15
                && Math.abs(hit.right()) <= Math.max(0.18, halfWidth * 0.65);
        double sideScore = sideHit
                ? (1 - sideAngleError / RAM_SIDE_ANGLE_TOLERANCE)
                + MathSupport.clamp((halfWidth + RAM_SIDE_MARGIN - Math.abs(hit.right())) / (halfWidth + RAM_SIDE_MARGIN), 0, 1) * 0.35
                + MathSupport.clamp(attacker.speed() / 8.0, 0, 1) * 0.25
                : 0;
        return new RamImpact(true, sideHit, bowHit, cleanBowHit, sternHit, sideScore);
    }

    private boolean hullsOverlap(Vehicle left, Vehicle right) {
        return hullSamplePoints(left).stream().anyMatch(point -> pointInsideShipHull(point, right, RAM_SIDE_MARGIN))
                || hullSamplePoints(right).stream().anyMatch(point -> pointInsideShipHull(point, left, RAM_SIDE_MARGIN));
    }

    private boolean hullsOverlapAt(Vector2 left, double leftHeading, HullProfile leftHull,
                                   Vector2 right, double rightHeading, HullProfile rightHull) {
        return hullSamplePoints(left, leftHeading, leftHull).stream().anyMatch(point -> pointInsideShipHull(point, right, rightHeading, rightHull, RAM_SIDE_MARGIN))
                || hullSamplePoints(right, rightHeading, rightHull).stream().anyMatch(point -> pointInsideShipHull(point, left, leftHeading, leftHull, RAM_SIDE_MARGIN));
    }

    private List<Vector2> hullSamplePoints(Vehicle ship) {
        return hullSamplePoints(ship.position(), ship.heading(), HullProfile.of(ship));
    }

    private List<Vector2> hullSamplePoints(Vector2 position, double heading, HullProfile hull) {
        double[] forwards = hull.sampleForwards();
        List<Vector2> points = new ArrayList<>(forwards.length * 3);
        Vector2 forwardVector = Vector2.fromHeading(heading);
        Vector2 rightVector = new Vector2(Math.cos(heading), -Math.sin(heading));
        for (double forward : forwards) {
            double halfWidth = hull.halfWidthAt(forward);
            points.add(position
                    .add(forwardVector.scale(forward * TORPEDO_BOAT_MODEL_SCALE)));
            points.add(position
                    .add(forwardVector.scale(forward * TORPEDO_BOAT_MODEL_SCALE))
                    .add(rightVector.scale(halfWidth * TORPEDO_BOAT_MODEL_SCALE)));
            points.add(position
                    .add(forwardVector.scale(forward * TORPEDO_BOAT_MODEL_SCALE))
                    .add(rightVector.scale(-halfWidth * TORPEDO_BOAT_MODEL_SCALE)));
        }
        return points;
    }

    private boolean pointInsideShipHull(Vector2 point, Vehicle ship, double margin) {
        return pointInsideShipHull(point, ship.position(), ship.heading(), HullProfile.of(ship), margin);
    }

    private boolean pointInsideShipHull(Vector2 point, Vector2 position, double heading, HullProfile hull, double margin) {
        LocalHullPoint hit = localHullPoint(point, position, heading);
        return hull.forwardInside(hit.forward(), margin)
                && Math.abs(hit.right()) <= hull.halfWidthAt(hit.forward()) + margin;
    }

    private LocalHullPoint localHullPoint(Vector2 point, Vehicle ship) {
        return localHullPoint(point, ship.position(), ship.heading());
    }

    private LocalHullPoint localHullPoint(Vector2 point, Vector2 position, double heading) {
        double dx = point.x() - position.x();
        double dz = point.z() - position.z();
        return new LocalHullPoint(
                (dx * Math.cos(heading) - dz * Math.sin(heading)) / TORPEDO_BOAT_MODEL_SCALE,
                (dx * Math.sin(heading) + dz * Math.cos(heading)) / TORPEDO_BOAT_MODEL_SCALE
        );
    }

    private double localShipY(double y, Vehicle ship, double scale) {
        return (y - ship.y()) / scale - TORPEDO_BOAT_MODEL_WATERLINE_Y;
    }

    private record LocalHullPoint(double right, double forward) {
    }

    private record RamImpact(boolean hits, boolean isCleanSideHit, boolean isBowHit, boolean isCleanBowHit,
                             boolean isSternHit, double sideScore) {
        static RamImpact miss() {
            return new RamImpact(false, false, false, false, false, 0);
        }
    }

    private enum RamDepthMode {
        NONE,
        HULL,
        PERISCOPE,
        SUBMERGED_SUBMARINES
    }

    private void updateTorpedoes(double deltaSeconds, NavigationService navigationService, WorldMap worldMap) {
        for (Torpedo torpedo : torpedoes) {
            torpedo.update(deltaSeconds);
            if ("expired".equals(torpedo.state())) {
                recordTorpedoImpact(torpedo, "expired", null);
                continue;
            }
            if ("airborne".equals(torpedo.state())) {
                airborneTorpedoHitsScoutPlane(torpedo)
                        .ifPresent(plane -> {
                            sinkShip(plane, shooterController(torpedo.shipId()), new LossCause(torpedo.shipId(), "torpedo"));
                            torpedo.hit();
                            recordTorpedoImpact(torpedo, "plane-hit", plane.id());
                        });
                continue;
            }
            if (!"running".equals(torpedo.state())) {
                continue;
            }

            Vector2 landImpact = torpedoLandImpact(torpedo, navigationService, worldMap);
            if (landImpact != null) {
                torpedo.hit();
                sinkPointBlankSubmarineShooter(torpedo);
                recordTorpedoImpact(torpedo, "land-hit", null, landImpact);
                continue;
            }

            allShips().stream()
                    .filter(ship -> "active".equals(ship.state()))
                    .filter(ship -> !ship.isScoutPlane())
                    .filter(ship -> !ship.id().equals(torpedo.shipId()))
                    .filter(ship -> torpedoCanDamageShip(torpedo, ship))
                    .filter(ship -> torpedoHitsShip(torpedo, ship))
                    .findFirst()
                    .ifPresent(ship -> {
                        sinkShip(ship, shooterController(torpedo.shipId()), new LossCause(torpedo.shipId(), "torpedo"));
                        sinkPointBlankSubmarineShooter(torpedo);
                        torpedo.hit();
                        recordTorpedoImpact(torpedo, "ship-hit", ship.id());
                    });
            if (!"running".equals(torpedo.state()) || torpedo.y() < -1) continue;
            // A submarine at periscope depth can only be hit at its tower: a flat torpedo running over the
            // tower detonates there, one passing over bow or stern does not. Only active submarines near the
            // track are looked at, so ordinary rounds pay almost nothing.
            allShips().stream()
                    .filter(Vehicle::isSubmarine)
                    .filter(ship -> "active".equals(ship.state()))
                    .filter(ship -> !ship.id().equals(torpedo.shipId()))
                    .filter(ship -> magneticPistolFires(torpedo, ship))
                    .findFirst()
                    .ifPresent(ship -> {
                        sinkShip(ship, shooterController(torpedo.shipId()), new LossCause(torpedo.shipId(), "torpedo"));
                        sinkPointBlankSubmarineShooter(torpedo);
                        torpedo.hit();
                        recordTorpedoImpact(torpedo, "ship-hit", ship.id());
                    });
        }
    }

    /** A flat torpedo over a boat at periscope depth; deep boats are out of reach, surfaced ones take hull hits. */
    private boolean magneticPistolCanReach(double torpedoY, Vehicle submarine) {
        // The actual depth decides, not the selected dive order: an ascending boat is still down there.
        return torpedoY >= -1 && submarine.isSubmarine() && submarine.y() < -1
                && submarine.y() >= -1.87 * TORPEDO_BOAT_MODEL_SCALE
                && runtimeConfig.submarineBot().magneticPistolProbability() > 0;
    }

    /** Whether the segment a-b crosses the tower's footprint (a rectangle in the boat's frame). */
    private boolean segmentCrossesMagneticField(Vector2 a, Vector2 b, Vehicle submarine) {
        LocalHullPoint p = localHullPoint(a, submarine), q = localHullPoint(b, submarine);
        double t0 = 0, t1 = 1;
        double[] delta = {q.right() - p.right(), q.forward() - p.forward()};
        double[] start = {p.right(), p.forward() - TOWER_HIT_CENTER_Z};
        double[] half = {TOWER_HIT_HALF_WIDTH, TOWER_HIT_HALF_LENGTH};
        for (int axis = 0; axis < 2; axis++) {
            if (Math.abs(delta[axis]) < 1e-12) {
                if (Math.abs(start[axis]) > half[axis]) return false;
                continue;
            }
            double enter = (-half[axis] - start[axis]) / delta[axis], exit = (half[axis] - start[axis]) / delta[axis];
            if (enter > exit) { double swap = enter; enter = exit; exit = swap; }
            t0 = Math.max(t0, enter);
            t1 = Math.min(t1, exit);
            if (t0 > t1) return false;
        }
        return true;
    }

    /**
     * Bots know that a boat at periscope depth is a target for a flat shot only at its tower: the intercept
     * test before firing uses the same tower footprint.
     */
    boolean botMayTorpedo(Vehicle shooter, Vehicle target) {
        if (!target.isAtPeriscopeDepth()) return true;
        double launchY = shooter.isSubmarine() && shooter.y() < -1.87 * TORPEDO_BOAT_MODEL_SCALE ? -2 : .05;
        return magneticPistolCanReach(launchY, target);
    }

    /**
     * The tower's footprint in model units (SubmarineProjectileGeometry: from -0.86 to 0.80 along the boat,
     * 0.61 wide) plus the torpedo's own reach of 0.15.
     */
    private static final double TOWER_HIT_CENTER_Z = -.03;
    private static final double TOWER_HIT_HALF_LENGTH = .83 + .15;
    private static final double TOWER_HIT_HALF_WIDTH = .9 * .61 / 2 + .028 + .15;

    boolean magneticPistolFires(Torpedo torpedo, Vehicle submarine) {
        if (!magneticPistolCanReach(torpedo.y(), submarine)) return false;
        if (submarine.position().distanceTo(torpedo.position()) > TORPEDO_BROAD_PHASE_RADIUS * TORPEDO_BOAT_MODEL_SCALE
                && submarine.position().distanceTo(torpedo.previousPosition()) > TORPEDO_BROAD_PHASE_RADIUS * TORPEDO_BOAT_MODEL_SCALE) {
            return false;
        }
        if (!segmentCrossesMagneticField(torpedo.previousPosition(), torpedo.position(), submarine)) return false;
        double probability = runtimeConfig.submarineBot().magneticPistolProbability();
        if (probability >= 1) return true;
        if (probability <= 0) return false;
        // One fixed outcome per torpedo and boat: a dud stays a dud for the rest of the pass.
        return new SplittableRandom(31L * torpedo.id().hashCode() + submarine.id().hashCode()).nextDouble() < probability;
    }

    boolean torpedoCanDamageShip(Torpedo torpedo, Vehicle target) {
        return torpedoDepthCanDamageShip(torpedo.y(), target);
    }

    private boolean torpedoDepthCanDamageShip(double y, Vehicle target) {
        if (y < -1) {
            return target.isSubmarine()
                    && target.y() < -1.87 * TORPEDO_BOAT_MODEL_SCALE
                    && Math.abs(y - (target.y() + .2 * TORPEDO_BOAT_MODEL_SCALE)) <= .5 * TORPEDO_BOAT_MODEL_SCALE;
        }
        if (!target.isSubmarine()) return true;
        // Broad vertical envelope only. The exact hull/mast intersection below decides the hit.
        // A selected dive state must neither expose an underwater hull nor hide an emerging one.
        return y >= target.y() - .27 * TORPEDO_BOAT_MODEL_SCALE
                && y <= target.y() + SubmarinePeriscopeGeometry.topAboveRoot(target.y());
    }

    private void sinkPointBlankSubmarineShooter(Torpedo torpedo) {
        shooterShip(torpedo.shipId())
                .filter(Vehicle::isSubmarine)
                .filter(ship -> "active".equals(ship.state()))
                .filter(ship -> distanceFromTorpedoToSubmarineHull(torpedo, ship) <= SUBMARINE_POINT_BLANK_TORPEDO_DANGER_RANGE)
                // Its own torpedo, fired at point-blank range.
                .ifPresent(ship -> sinkShip(ship, null, new LossCause(ship.id(), "torpedo")));
    }

    private double distanceFromTorpedoToSubmarineHull(Torpedo torpedo, Vehicle ship) {
        LocalHullPoint p=localHullPoint(torpedo.position(),ship);
        double dx=Math.max(0,Math.abs(p.right())-.62)*TORPEDO_BOAT_MODEL_SCALE;
        double dz=Math.max(0,Math.abs(p.forward())-5.02)*TORPEDO_BOAT_MODEL_SCALE;
        double dy=Math.max(ship.y()-.3*TORPEDO_BOAT_MODEL_SCALE-torpedo.y(),
                torpedo.y()-(ship.y()+.51*TORPEDO_BOAT_MODEL_SCALE));
        return Math.sqrt(dx*dx+dz*dz+Math.max(0,dy)*Math.max(0,dy));
    }

    private Optional<Vehicle> shooterShip(String shipId) {
        return allShips().stream()
                .filter(ship -> ship.id().equals(shipId))
                .findFirst();
    }

    private Optional<Vehicle> airborneTorpedoHitsScoutPlane(Torpedo torpedo) {
        return allShips().stream()
                .filter(ship -> "active".equals(ship.state()))
                .filter(Vehicle::isScoutPlane)
                .filter(ship -> !ship.id().equals(torpedo.shipId()))
                .filter(ship -> torpedoAirSegmentHitsScoutPlane(torpedo, ship))
                .findFirst();
    }

    private boolean torpedoAirSegmentHitsScoutPlane(Torpedo torpedo, Vehicle plane) {
        double dx = torpedo.position().x() - torpedo.previousPosition().x();
        double dy = torpedo.y() - torpedo.previousY();
        double dz = torpedo.position().z() - torpedo.previousPosition().z();
        double segmentLength = Math.sqrt(dx * dx + dy * dy + dz * dz);
        int samples = Math.max(1, (int) Math.ceil(segmentLength / AIRBORNE_TORPEDO_SWEEP_STEP));
        for (int index = 0; index <= samples; index += 1) {
            double t = (double) index / samples;
            double x = torpedo.previousPosition().x() + dx * t;
            double y = torpedo.previousY() + dy * t;
            double z = torpedo.previousPosition().z() + dz * t;
            if (pointHitsScoutPlane(x, y, z, plane)) {
                return true;
            }
        }
        return false;
    }

    private boolean torpedoVisibleInWorld(Torpedo torpedo) {
        return "running".equals(torpedo.state()) || "airborne".equals(torpedo.state());
    }

    private void recordTorpedoImpact(Torpedo torpedo, String reason, String targetShipId) {
        recordTorpedoImpact(torpedo, reason, targetShipId, torpedo.position());
    }

    private void recordTorpedoImpact(Torpedo torpedo, String reason, String targetShipId, Vector2 position) {
        torpedoImpacts.add(new TorpedoImpactSnapshot(
                torpedo.id(),
                torpedo.teamId(),
                torpedo.shipId(),
                targetShipId,
                reason,
                MathSupport.round(position.x()),
                MathSupport.round(position.z()),
                MathSupport.round(torpedo.heading()),
                MathSupport.round(nowSeconds),
                MathSupport.round(torpedo.y())
        ));
    }

    private Set<String> releasePendingBombs() {
        List<PendingBombRelease> dueReleases = pendingBombReleases.stream()
                .filter(release -> release.releaseAtSeconds() <= nowSeconds)
                .toList();
        if (dueReleases.isEmpty()) {
            return Set.of();
        }
        Set<String> releasedBombIds = new HashSet<>();
        pendingBombReleases.removeAll(dueReleases);
        dueReleases.forEach(release ->
                findShipById(release.shipId()).ifPresent(ship -> {
                    if (!"active".equals(ship.state()) || !ship.isScoutPlane()) {
                        return;
                    }
                    double planeHeading = ship.heading();
                    double planeSpeed = Math.min(SCOUT_PLANE_MAX_BOMB_HORIZONTAL_SPEED, Math.max(4, ship.speed() * 0.92));
                    double initialBombVerticalSpeed = MathSupport.clamp(
                            -ship.verticalSpeed(),
                            -SCOUT_PLANE_MAX_BOMB_INITIAL_UP_SPEED,
                            SCOUT_PLANE_MAX_BOMB_INITIAL_DOWN_SPEED
                    );
                    double heading = MathSupport.normalizeAngle(planeHeading + bombPatternHeadingJitter(release.index()));
                    double horizontalSpeed = Math.max(0, planeSpeed + bombPatternSpeedJitter(release.index()));
                    Vector2 forward = Vector2.fromHeading(planeHeading);
                    Vector2 right = rightFromHeading(planeHeading);
                    Vector2 position = ship.position()
                            .add(forward.scale(BOMB_DROP_FORWARD_OFFSET))
                            .add(right.scale(bombPatternOffset(release.index())));
                    double altitude = Math.max(0, ship.y() - BOMB_DROP_VERTICAL_OFFSET);
                    String bombId = "bomb-" + nextBombId++;
                    bombs.add(new Bomb(
                            bombId,
                            ship.teamId(),
                            ship.id(),
                            position,
                            altitude,
                            heading,
                            horizontalSpeed,
                            initialBombVerticalSpeed,
                            nowSeconds,
                            0
                    ));
                    releasedBombIds.add(bombId);
                })
        );
        return releasedBombIds;
    }

    private void updateBombs(double deltaSeconds) {
        updateBombs(deltaSeconds, Set.of());
    }

    private void updateBombs(double deltaSeconds, Set<String> releasedBombIds) {
        for (Bomb bomb : bombs) {
            if (releasedBombIds.contains(bomb.id())) {
                continue;
            }
            bomb.update(deltaSeconds);
            if (!"detonated".equals(bomb.state())) {
                continue;
            }

            Vehicle struck = null;
            Vector2 strike = null;
            for (Vehicle ship : allShips()) {
                if (!"active".equals(ship.state()) || ship.isScoutPlane() || ship.id().equals(bomb.shipId())) continue;
                strike = bombStrike(bomb, ship);
                if (strike != null) { struck = ship; break; }
            }
            if (struck != null) {
                sinkShip(struck, shooterController(bomb.shipId()), new LossCause(bomb.shipId(), "bomb"));
                recordBombImpact(bomb, "ship-hit", struck.id(), strike);
            } else {
                recordBombImpact(bomb, "sea-hit", null, bomb.position());
            }
        }
    }

    private void updateFlakProjectiles(double deltaSeconds) {
        flakProjectiles.forEach(projectile -> {
            projectile.update(deltaSeconds);
        });
    }

    private void updateFlakTerrainImpacts(WorldMap worldMap) {
        double maxTerrainHeight = LandGeometry.maxTerrainHeight(worldMap);
        flakProjectiles.stream()
                .filter(projectile -> !projectile.hitResolved())
                .filter(FlakProjectile::hasCollisionSegment)
                .forEach(projectile -> recordFlakTerrainImpact(projectile, worldMap, maxTerrainHeight)
                        .ifPresent(impact -> {
                            if (!"water-hit".equals(impact.reason())) {
                                projectile.hit();
                            }
                        }));
    }

    private Optional<FlakImpactSnapshot> recordFlakTerrainImpact(FlakProjectile projectile, WorldMap worldMap, double maxTerrainHeight) {
        double dx = projectile.x() - projectile.previousX();
        double dy = projectile.y() - projectile.previousY();
        double dz = projectile.z() - projectile.previousZ();
        // Below the surface a shell runs on at full speed until its lifetime ends: sampling that whole
        // path every 1.5 units cost hundreds of terrain lookups per cannon shell and tick. Under water
        // only the end of each step is tested against land.
        if (maxTerrainHeight > 0.02 && projectile.previousY() < 0 && projectile.y() < 0) {
            Vector2 end = new Vector2(projectile.x(), projectile.z());
            double terrainHeight = LandGeometry.terrainHeightAt(end, worldMap);
            return terrainHeight > 0.02
                    ? Optional.of(recordFlakImpact(projectile, "land-hit", end.x(), terrainHeight, end.z()))
                    : Optional.empty();
        }
        if (maxTerrainHeight > 0.02 && Math.min(projectile.previousY(), projectile.y()) <= maxTerrainHeight + 1.5) {
            double segmentLength = Math.sqrt(dx * dx + dy * dy + dz * dz);
            int samples = Math.max(1, (int) Math.ceil(segmentLength / FLAK_SWEEP_STEP));
            for (int index = 1; index <= samples; index += 1) {
                double t = (double) index / samples;
                double x = projectile.previousX() + dx * t;
                double y = projectile.previousY() + dy * t;
                double z = projectile.previousZ() + dz * t;
                double terrainHeight = LandGeometry.terrainHeightAt(new Vector2(x, z), worldMap);
                if (terrainHeight > 0.02 && y <= terrainHeight) {
                    return Optional.of(recordFlakImpact(projectile, "land-hit", x, terrainHeight, z));
                }
            }
        }

        if (projectile.previousY() > 0 && projectile.y() <= 0) {
            double t = projectile.previousY() / (projectile.previousY() - projectile.y());
            double x = projectile.previousX() + dx * t;
            double z = projectile.previousZ() + dz * t;
            return Optional.of(recordFlakImpact(projectile, "water-hit", x, 0, z));
        }
        return Optional.empty();
    }

    private void updateFlakHits() {
        List<Vehicle> activeTargets = allShips().stream()
                .filter(ship -> "active".equals(ship.state()))
                .toList();

        // Conservative vertical bounds avoid searching the fleet for deep, spent trajectories.
        double lowestTargetY = activeTargets.stream()
                .mapToDouble(ship -> ship.y() - (ship.isScoutPlane() ? 9.0 * SCOUT_PLANE_MODEL_SCALE : 7.2 * TORPEDO_BOAT_MODEL_SCALE))
                .min().orElse(Double.POSITIVE_INFINITY);

        flakProjectiles.stream()
                .filter(projectile -> !projectile.hitResolved())
                .filter(this::hasActiveFlakCollisionSegment)
                .filter(projectile -> Math.max(projectile.previousY(), projectile.y()) >= lowestTargetY)
                .forEach(projectile -> activeTargets.stream()
                        .filter(ship -> !ship.id().equals(projectile.shipId()))
                        .map(ship -> flakProjectileHitsTarget(projectile, ship))
                        .filter(Optional::isPresent)
                        .map(Optional::get)
                        .min(java.util.Comparator.comparingDouble(hit -> {
                            double dx = hit.x() - projectile.previousX();
                            double dy = hit.y() - projectile.previousY();
                            double dz = hit.z() - projectile.previousZ();
                            return dx * dx + dy * dy + dz * dz;
                        }))
                        .ifPresent(hit -> {
                            if (hit.ship() instanceof Freighter freighter && FREIGHTER_HULL_HIT.equals(hit.reason())) {
                                LocalHullPoint point = localHullPoint(new Vector2(hit.x(), hit.z()), freighter);
                                freighter.underFireUntil = nowSeconds + FREIGHTER_UNDER_FIRE_SECONDS;
                                if (freighter.takeHullHit(point.forward(), point.right())) {
                                    sinkShip(freighter, creditFor(projectile.shipId(), projectile.shooterPlayerId()), shellCause(projectile));
                                    recordProjectileHit(projectile, hit);
                                }
                            } else if (hit.sinks()) {
                                sinkShip(hit.ship(), creditFor(projectile.shipId(), projectile.shooterPlayerId()), shellCause(projectile));
                                recordProjectileHit(projectile, hit);
                            }
                            projectile.hit();
                            if (!hit.ship().isScoutPlane()) {
                                // The client shows a freighter's hull hit as any other ship hit.
                                String reason = FREIGHTER_HULL_HIT.equals(hit.reason()) ? FlakShipHitArea.SURFACE.reason() : hit.reason();
                                recordFlakImpact(projectile, reason, hit.x(), hit.y(), hit.z());
                            }
                        }));
    }

    private boolean hasActiveFlakCollisionSegment(FlakProjectile projectile) {
        return projectile.hasCollisionSegment();
    }

    private Optional<FlakTargetHit> flakProjectileHitsTarget(FlakProjectile projectile, Vehicle ship) {
        double reach = ship.isScoutPlane() ? 9.0 * SCOUT_PLANE_MODEL_SCALE
                : ship instanceof Freighter ? 9.6 * TORPEDO_BOAT_MODEL_SCALE : 7.2 * TORPEDO_BOAT_MODEL_SCALE;
        if (distanceToFlakSegment2D(projectile, ship.position()) > reach) {
            return Optional.empty();
        }
        if (ship.isSubmarine()) {
            double t = SubmarineProjectileGeometry.hitFraction(projectile.previousX(), projectile.previousY(), projectile.previousZ(),
                    projectile.x(), projectile.y(), projectile.z(), ship);
            if (!Double.isFinite(t)) {
                return Optional.empty();
            }
            return Optional.of(new FlakTargetHit(ship, FlakShipHitArea.CRITICAL.reason(), true,
                    projectile.previousX() + (projectile.x()-projectile.previousX())*t,
                    projectile.previousY() + (projectile.y()-projectile.previousY())*t,
                    projectile.previousZ() + (projectile.z()-projectile.previousZ())*t));
        }
        return ship.isScoutPlane()
                ? flakProjectileHitsScoutPlane(projectile, ship)
                : flakProjectileHitsShip(projectile, ship);
    }

    private double distanceToFlakSegment2D(FlakProjectile projectile, Vector2 point) {
        double ax = projectile.previousX();
        double az = projectile.previousZ();
        double bx = projectile.x();
        double bz = projectile.z();
        double dx = bx - ax;
        double dz = bz - az;
        double lengthSquared = dx * dx + dz * dz;
        double t = lengthSquared <= 0.0001
                ? 0
                : MathSupport.clamp(((point.x() - ax) * dx + (point.z() - az) * dz) / lengthSquared, 0, 1);
        double nearestX = ax + dx * t;
        double nearestZ = az + dz * t;
        double ox = point.x() - nearestX;
        double oz = point.z() - nearestZ;
        return Math.sqrt(ox * ox + oz * oz);
    }

    private Optional<FlakTargetHit> flakProjectileHitsScoutPlane(FlakProjectile projectile, Vehicle plane) {
        double dx = projectile.x() - projectile.previousX();
        double dy = projectile.y() - projectile.previousY();
        double dz = projectile.z() - projectile.previousZ();
        double segmentLength = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double sweepStep = isCannonProjectile(projectile) ? CANNON_SWEEP_STEP : FLAK_SWEEP_STEP;
        int samples = Math.max(1, (int) Math.ceil(segmentLength / sweepStep));
        for (int index = 0; index <= samples; index += 1) {
            double t = samples == 0 ? 1 : (double) index / samples;
            double x = projectile.previousX() + dx * t;
            double y = projectile.previousY() + dy * t;
            double z = projectile.previousZ() + dz * t;
            if (pointHitsScoutPlane(x, y, z, plane)) {
                return Optional.of(new FlakTargetHit(plane, "plane-hit", true, x, y, z));
            }
        }
        return Optional.empty();
    }

    private Optional<FlakTargetHit> flakProjectileHitsShip(FlakProjectile projectile, Vehicle ship) {
        if (ship.isSubmarine()) {
            double t = SubmarinePeriscopeGeometry.hitParameter(ship, projectile.previousX(), projectile.previousY(),
                    projectile.previousZ(), projectile.x(), projectile.y(), projectile.z());
            if (Double.isFinite(t)) return Optional.of(new FlakTargetHit(ship, FlakShipHitArea.CRITICAL.reason(), true,
                    projectile.previousX() + (projectile.x() - projectile.previousX()) * t,
                    projectile.previousY() + (projectile.y() - projectile.previousY()) * t,
                    projectile.previousZ() + (projectile.z() - projectile.previousZ()) * t));
        }
        double dx = projectile.x() - projectile.previousX();
        double dy = projectile.y() - projectile.previousY();
        double dz = projectile.z() - projectile.previousZ();
        double segmentLength = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double sweepStep = isCannonProjectile(projectile) ? CANNON_SWEEP_STEP : FLAK_SWEEP_STEP;
        int samples = Math.max(1, (int) Math.ceil(segmentLength / sweepStep));
        for (int index = 0; index <= samples; index += 1) {
            double t = samples == 0 ? 1 : (double) index / samples;
            double x = projectile.previousX() + dx * t;
            double y = projectile.previousY() + dy * t;
            double z = projectile.previousZ() + dz * t;
            if (isCannonProjectile(projectile) && pointHitsShipHullAtCannonHeight(x, y, z, ship)) {
                // A freighter's hull takes several shells: each one makes it list (see Freighter).
                if (ship instanceof Freighter) return Optional.of(new FlakTargetHit(ship, FREIGHTER_HULL_HIT, false, x, y, z));
                return Optional.of(new FlakTargetHit(ship, FlakShipHitArea.CRITICAL.reason(), true, x, y, z));
            }
            FlakShipHitArea area = shipFlakHitArea(x, y, z, ship);
            if (area != FlakShipHitArea.MISS) {
                // Shells and flak in a freighter's superstructure have no effect for now.
                if (ship instanceof Freighter) return Optional.of(new FlakTargetHit(ship, FlakShipHitArea.SURFACE.reason(), false, x, y, z));
                if (isCannonProjectile(projectile)) {
                    return Optional.of(new FlakTargetHit(ship, FlakShipHitArea.CRITICAL.reason(), true, x, y, z));
                }
                return Optional.of(new FlakTargetHit(ship, area.reason(), area.sinks(), x, y, z));
            }
        }
        return Optional.empty();
    }

    private boolean isCannonProjectile(FlakProjectile projectile) {
        return projectile.id().startsWith("cannon-");
    }

    private boolean pointHitsShipHullAtCannonHeight(double x, double y, double z, Vehicle ship) {
        LocalHullPoint hit = localHullPoint(new Vector2(x, z), ship);
        HullProfile hull = HullProfile.of(ship);
        if (!hull.forwardInside(hit.forward(), CANNON_HULL_MARGIN)) {
            return false;
        }
        double localY = localShipY(y, ship, TORPEDO_BOAT_MODEL_SCALE);
        double deckHeight = hull.deckYAt(hit.forward()) + CANNON_HULL_DECK_MARGIN;
        return localY >= CANNON_HULL_MIN_Y
                && localY <= deckHeight
                && Math.abs(hit.right()) <= hull.halfWidthAt(hit.forward()) + CANNON_HULL_MARGIN;
    }

    private FlakShipHitArea shipFlakHitArea(double x, double y, double z, Vehicle ship) {
        LocalHullPoint hit = localHullPoint(new Vector2(x, z), ship);
        double localY = localShipY(y, ship, TORPEDO_BOAT_MODEL_SCALE);
        double absRight = Math.abs(hit.right());
        HullProfile hull = HullProfile.of(ship);
        for (HullProfile.CriticalBox box : hull.flakCriticalBoxes()) {
            if (box.contains(hit.forward(), localY, absRight)) return FlakShipHitArea.CRITICAL;
        }
        double deckClearance = hull.deckYAt(hit.forward()) + 0.025;
        if (localY >= 0.1 && localY <= deckClearance
                && hull.forwardInside(hit.forward(), FLAK_SHIP_HIT_MARGIN)
                && absRight <= hull.halfWidthAt(hit.forward()) + FLAK_SHIP_HIT_MARGIN) {
            return FlakShipHitArea.SURFACE;
        }
        return FlakShipHitArea.MISS;
    }

    private double interpolateSectionValue(double[][] sections, double forward) {
        if (forward <= sections[0][0]) {
            return sections[0][1];
        }
        for (int i = 0; i < sections.length - 1; i += 1) {
            double currentForward = sections[i][0];
            double nextForward = sections[i + 1][0];
            if (forward <= nextForward) {
                double t = (forward - currentForward) / (nextForward - currentForward);
                return sections[i][1] + (sections[i + 1][1] - sections[i][1]) * t;
            }
        }
        return sections[sections.length - 1][1];
    }

    private boolean pointHitsScoutPlane(double x, double y, double z, Vehicle plane) {
        double dx = x - plane.position().x();
        double dz = z - plane.position().z();
        double right = (dx * Math.cos(plane.heading()) - dz * Math.sin(plane.heading())) / SCOUT_PLANE_MODEL_SCALE;
        double forward = (dx * Math.sin(plane.heading()) + dz * Math.cos(plane.heading())) / SCOUT_PLANE_MODEL_SCALE;
        double vertical = (y - plane.y()) / SCOUT_PLANE_MODEL_SCALE;
        double bank = MathSupport.clamp(
                -plane.turnVelocity() * SCOUT_PLANE_VISUAL_BANK_PER_TURN_RATE,
                -SCOUT_PLANE_MAX_VISUAL_BANK,
                SCOUT_PLANE_MAX_VISUAL_BANK
        );
        double cosBank = Math.cos(bank);
        double sinBank = Math.sin(bank);
        double modelRight = right * cosBank + vertical * sinBank;
        double modelVertical = -right * sinBank + vertical * cosBank;
        if (pointHitsScoutPlanePart(
                forward,
                modelRight,
                modelVertical,
                -SCOUT_PLANE_HALF_LENGTH,
                SCOUT_PLANE_HALF_LENGTH,
                SCOUT_PLANE_FUSELAGE_HALF_WIDTH
        )) {
            return true;
        }
        if (pointHitsScoutPlanePart(
                forward,
                modelRight,
                modelVertical,
                SCOUT_PLANE_WING_FORWARD_MIN,
                SCOUT_PLANE_WING_FORWARD_MAX,
                SCOUT_PLANE_WING_HALF_WIDTH
        )) {
            return true;
        }
        return pointHitsScoutPlanePart(
                forward,
                modelRight,
                modelVertical,
                SCOUT_PLANE_TAIL_FORWARD_MIN,
                SCOUT_PLANE_TAIL_FORWARD_MAX,
                SCOUT_PLANE_TAIL_HALF_WIDTH
        );
    }

    private boolean pointHitsScoutPlanePart(double forward, double right, double vertical,
                                            double forwardMin, double forwardMax, double halfWidth) {
        return forward >= forwardMin - SCOUT_PLANE_HIT_MARGIN
                && forward <= forwardMax + SCOUT_PLANE_HIT_MARGIN
                && Math.abs(right) <= halfWidth + SCOUT_PLANE_HIT_MARGIN
                && Math.abs(vertical) <= SCOUT_PLANE_VERTICAL_HALF_HEIGHT + SCOUT_PLANE_HIT_MARGIN;
    }

    private void recordProjectileHit(FlakProjectile projectile, FlakTargetHit hit) {
        projectileHits.add(new ProjectileHitSnapshot(
                projectile.id(),
                projectile.teamId(),
                projectile.shipId(),
                hit.ship().id(),
                MathSupport.round(hit.x()),
                MathSupport.round(hit.y()),
                MathSupport.round(hit.z()),
                MathSupport.round(nowSeconds),
                MathSupport.round(hit.ship().y())
        ));
    }

    private void recordClientPlaneHit(ClientPlaneHitRequest request, Vehicle shooter, Vehicle target) {
        String weaponPrefix = "cannon".equals(request.weaponType()) ? "cannon" : "flak";
        projectileHits.add(new ProjectileHitSnapshot(
                weaponPrefix + "-client-" + nextFlakProjectileId++,
                shooter.teamId(),
                shooter.id(),
                target.id(),
                MathSupport.round(request.x()),
                MathSupport.round(request.y()),
                MathSupport.round(request.z()),
                MathSupport.round(nowSeconds),
                MathSupport.round(target.y())
        ));
    }

    private FlakImpactSnapshot recordFlakImpact(FlakProjectile projectile, String reason, double x, double y, double z) {
        FlakImpactSnapshot impact = new FlakImpactSnapshot(
                projectile.id(),
                projectile.teamId(),
                projectile.shipId(),
                reason,
                MathSupport.round(x),
                MathSupport.round(y),
                MathSupport.round(z),
                MathSupport.round(nowSeconds)
        );
        flakImpacts.add(impact);
        return impact;
    }

    private record FlakTargetHit(Vehicle ship, String reason, boolean sinks, double x, double y, double z) {
    }

    private static final String FREIGHTER_HULL_HIT = "freighter-hull";
    /** A freighter under fire runs at full speed for this long. */
    static final double FREIGHTER_UNDER_FIRE_SECONDS = 30;

    private enum FlakShipHitArea {
        MISS("miss", false),
        SURFACE("ship-hit", false),
        CRITICAL("ship-critical-hit", true);

        private final String reason;
        private final boolean sinks;

        FlakShipHitArea(String reason, boolean sinks) {
            this.reason = reason;
            this.sinks = sinks;
        }

        String reason() {
            return reason;
        }

        boolean sinks() {
            return sinks;
        }
    }

    /**
     * Where a bomb strikes this ship, or null. The hull is the whole outline of the ship type (a destroyer
     * and a freighter are longer than a torpedo boat). Along its last piece of path the bomb first meets
     * the deck: seen from the ship, that is where it lands, even if the sea below lies beside the hull.
     */
    private Vector2 bombStrike(Bomb bomb, Vehicle ship) {
        HullProfile hull = HullProfile.of(ship);
        Vector2 sea = bomb.position();
        double reach = (hull.broadPhaseHalfLength() + BOMB_HULL_MARGIN) * TORPEDO_BOAT_MODEL_SCALE
                + bomb.pointAtAltitude(bomb.previousAltitude()).distanceTo(sea);
        if (ship.position().distanceTo(sea) > reach) return null;
        final int steps = 8;
        for (int step = 0; step < steps; step++) {
            double altitude = bomb.previousAltitude() * (1 - (double) step / steps);
            Vector2 point = bomb.pointAtAltitude(altitude);
            if (!pointHitsShipHull(point, ship, BOMB_HULL_MARGIN)) continue;
            LocalHullPoint local = localHullPoint(point, ship);
            if (localShipY(altitude, ship, TORPEDO_BOAT_MODEL_SCALE) <= hull.deckYAt(local.forward())) return point;
        }
        // At the sea surface over the hull, as before (this also covers a submarine below).
        return pointHitsShipHull(sea, ship, BOMB_HULL_MARGIN) ? sea : null;
    }

    private void recordBombImpact(Bomb bomb, String reason, String targetShipId, Vector2 point) {
        bombImpacts.add(new BombImpactSnapshot(
                bomb.id(),
                bomb.teamId(),
                bomb.shipId(),
                targetShipId,
                reason,
                MathSupport.round(point.x()),
                MathSupport.round(point.z()),
                MathSupport.round(nowSeconds)
        ));
    }

    private Vector2 torpedoLandImpact(Torpedo torpedo, NavigationService navigationService, WorldMap worldMap) {
        double segmentLength = torpedo.previousPosition().distanceTo(torpedo.position());
        int samples = Math.max(1, (int) Math.ceil(segmentLength / TORPEDO_SWEEP_STEP));
        Vector2 waterSide = torpedo.previousPosition();
        for (int index = 0; index <= samples; index += 1) {
            double t = samples == 0 ? 1 : (double) index / samples;
            Vector2 sample = new Vector2(
                    torpedo.previousPosition().x() + (torpedo.position().x() - torpedo.previousPosition().x()) * t,
                    torpedo.previousPosition().z() + (torpedo.position().z() - torpedo.previousPosition().z()) * t
            );
            if (navigationService.isTorpedoBlocked(sample, worldMap)) {
                // Refine only actual hits; keep the explosion on the water side of the wall.
                Vector2 landSide = sample;
                for (int refinement = 0; refinement < 8 && index > 0; refinement++) {
                    Vector2 middle = waterSide.add(landSide).scale(0.5);
                    if (navigationService.isTorpedoBlocked(middle, worldMap)) {
                        landSide = middle;
                    } else {
                        waterSide = middle;
                    }
                }
                return waterSide;
            }
            waterSide = sample;
        }
        return null;
    }

    private boolean torpedoHitsShip(Torpedo torpedo, Vehicle ship) {
        // The freighter is longer than the broad phase assumes for warships.
        double reach = (ship instanceof Freighter ? Math.max(TORPEDO_BROAD_PHASE_RADIUS, HullProfile.FREIGHTER.bowZ() + 1)
                : TORPEDO_BROAD_PHASE_RADIUS) * TORPEDO_BOAT_MODEL_SCALE;
        if (ship.position().distanceTo(torpedo.position()) > reach
                && ship.position().distanceTo(torpedo.previousPosition()) > reach) {
            return false;
        }
        if (ship.isSubmarine()) {
            return Double.isFinite(SubmarineProjectileGeometry.hitFraction(
                    torpedo.previousPosition().x(), torpedo.y(), torpedo.previousPosition().z(),
                    torpedo.position().x(), torpedo.y(), torpedo.position().z(), ship));
        }

        double segmentLength = torpedo.previousPosition().distanceTo(torpedo.position());
        int samples = Math.max(1, (int) Math.ceil(segmentLength / TORPEDO_SWEEP_STEP));
        for (int index = 0; index <= samples; index += 1) {
            double t = samples == 0 ? 1 : (double) index / samples;
            Vector2 sample = new Vector2(
                    torpedo.previousPosition().x() + (torpedo.position().x() - torpedo.previousPosition().x()) * t,
                    torpedo.previousPosition().z() + (torpedo.position().z() - torpedo.previousPosition().z()) * t
            );
            if (pointHitsShipHull(sample, ship, TORPEDO_HULL_MARGIN)) {
                return true;
            }
        }
        return false;
    }

    private boolean pointHitsShipHull(Vector2 point, Vehicle ship, double margin) {
        return pointInsideShipHull(point, ship, margin);
    }

    private void sinkShip(Vehicle ship) {
        sinkShip(ship, null);
    }

    private boolean sinkShip(Vehicle ship, String creditedPlayerId) {
        return sinkShip(ship, creditedPlayerId, null);
    }

    private static LossCause shellCause(FlakProjectile projectile) {
        return new LossCause(projectile.shipId(), projectile.id().startsWith("cannon-") ? "cannon" : "flak");
    }

    private boolean sinkShip(Vehicle ship, String creditedPlayerId, LossCause cause) {
        String sunkController = ship.controlledBy();
        designations.assign(ship); // the wreck keeps the name it sank under
        Vehicle wreckShip = ship.copyForWreck();
        // Worth by ship, sunk by friend or foe: torpedo boat 1, freighter 2, destroyer and submarine 3.
        int value = shipValue(ship);
        Integer scoreDelta = isHumanController(creditedPlayerId)
                ? scoreDeltaFor(creditedPlayerId, ship.teamId()) * value
                : null;
        Set<String> crew = ship instanceof Destroyer ? botCrewPlayersByShipId.getOrDefault(ship.id(), Set.of()) : Set.of();
        if (!ship.sink(nowSeconds + (ship.isBotControlled() ? 0 : RESPAWN_DELAY_SECONDS))) {
            return false;
        }
        wrecks.add(new Wreck("wreck-" + nextWreckId++, nowSeconds, wreckShip));
        // A hard bound also covers unusual mass-destruction scenarios.
        if (wrecks.size() > 256) wrecks.remove(0);
        if (ship.isScoutPlane()) {
            clearBotScoutPlaneAttackState(ship);
        }
        // The fleet bar counts warships; a lost freighter shows in the kill feed and the score.
        if (!(ship instanceof Freighter)) destroyedShipsByTeam.merge(ship.teamId(), 1, Integer::sum);
        lossPointsByTeam.merge(ship.teamId(), value, Integer::sum);
        if (scoreDelta != null) {
            killsByPlayer.merge(creditedPlayerId, scoreDelta, Integer::sum);
        }
        if (isHumanController(sunkController)) {
            killsByPlayer.merge(sunkController, SCORE_PLAYER_SUNK, Integer::sum);
            playersAwaitingRespawn.add(sunkController);
        }
        // Everyone else aboard a lost destroyer shares the blame with one point.
        for (String member : crew)
            if (!member.equals(sunkController) && isHumanController(member)) killsByPlayer.merge(member, SCORE_CREW_SUNK, Integer::sum);
        recordShipLoss(wreckShip, sunkController, crew, creditedPlayerId, cause);
        Optional.ofNullable(fleets.get(ship.teamId())).ifPresent(fleet -> fleet.releaseShip(ship.id()));
        return true;
    }

    /** The lost ship as it was when it went down (the fleet hands it back to the bots right after). */
    private void recordShipLoss(Vehicle lost, String captain, Set<String> crew, String creditedPlayerId, LossCause cause) {
        var aboard = new ArrayList<String>();
        if (isHumanController(captain)) aboard.add(captain);
        for (String member : crew) if (isHumanController(member) && !aboard.contains(member)) aboard.add(member);
        Vehicle source = cause == null ? null : findShipById(cause.shipId())
                .or(() -> wrecks.stream().map(Wreck::ship).filter(w -> w.id().equals(cause.shipId())).reduce((a, b) -> b))
                .orElse(null);
        // A ship that sank itself, or the wreck it went down beside, is no one's success.
        boolean self = source != null && source.id().equals(lost.id());
        String sourceCaptain = source == null || self || !isHumanController(source.controlledBy()) ? null : source.controlledBy();
        if (cause != null && "wreck".equals(cause.weapon())) sourceCaptain = null;
        shipLosses.add(new ShipLossSnapshot(
                "loss-" + nextShipLossId++,
                MathSupport.round(nowSeconds),
                lost.id(), lost.teamId(), designations.assign(lost), lost.vehicleType(),
                isHumanController(captain) ? captain : null, List.copyOf(aboard),
                cause == null ? null : cause.weapon(),
                source == null ? null : source.id(),
                source == null ? null : source.teamId(),
                source == null ? null : designations.assign(source),
                source == null ? null : source.vehicleType(),
                sourceCaptain,
                isHumanController(creditedPlayerId) && !self ? creditedPlayerId : null,
                MathSupport.round(lost.position().x()), MathSupport.round(lost.position().z())));
    }

    List<BotWreckObstacle> botWreckObstacles() {
        if (wrecks.isEmpty()) return List.of();
        List<BotWreckObstacle> obstacles = new ArrayList<>();
        for (Wreck wreck : wrecks) {
            double age = nowSeconds - wreck.sunkAt();
            if (wreck.ship().isScoutPlane() || age < 0 || age >= wreck.sinkSeconds()) continue;
            obstacles.add(BotWreckObstacle.of(wreck, age));
        }
        return obstacles;
    }

    private void updateWreckCollisions() {
        List<Vehicle> targets = allShips().stream().filter(ship -> "active".equals(ship.state()))
                .filter(ship -> !ship.isScoutPlane()).toList();
        List<Wreck> hazards = List.copyOf(wrecks);
        double elapsed = Math.max(0, nowSeconds - previousWreckCheckTime);
        for (Vehicle target : targets) {
            HullPose current = new HullPose(target);
            HullPose previous = previousWreckTargets.get(target.id());
            if (previous == null || previous.lifeId() != current.lifeId()) previous = current;
            for (Wreck wreck : hazards) {
                if (!"active".equals(target.state())) break;
                if (wreck.ship().isScoutPlane() || wreck.ship().id().equals(target.id())) continue;
                double age = nowSeconds - wreck.sunkAt();
                if (age < 0 || age-elapsed >= wreck.sinkSeconds()) continue;
                double startAge=Math.max(0,age-elapsed);
                double endAge=Math.min(age,wreck.sinkSeconds());
                double span=endAge-startAge;
                double travel = Math.hypot(current.x()-previous.x(),current.z()-previous.z())
                        + Math.abs(current.y()-previous.y()) + 12*span
                        + Math.abs(MathSupport.normalizeAngle(current.heading()-previous.heading()))*16;
                int steps = Math.max(1, (int)Math.ceil(travel/.6));
                // Cheap swept broad phase before any hull samples.
                WreckPhysics.Pose end = WreckPhysics.pose(wreck, endAge);
                if (Math.hypot(end.x()-current.x(),end.z()-current.z()) > 38+travel) continue;
                for (int i=0;i<=steps;i++) {
                    double f=i/(double)steps;
                    double sampleAge=startAge+span*f;
                    double targetF=elapsed>0 ? MathSupport.clamp((wreck.sunkAt()+sampleAge-previousWreckCheckTime)/elapsed,0,1) : 1;
                    HullPose sample = previous.interpolate(current, targetF);
                    if (!WreckPhysics.hits(wreck,sampleAge,sample)) continue;
                    // Any sinking hull drags a submarine down; every other ship is only stopped by it.
                    if (target.isSubmarine()) {
                        if (sinkShip(target, null, new LossCause(wreck.ship().id(), "wreck"))) {
                            ramHits.add(new RamHitSnapshot("wreck-hit-"+wreck.id()+"-"+target.id()+"-"+current.lifeId(),
                                    wreck.ship().teamId(),wreck.ship().id(),target.id(),sample.x(),sample.z(),nowSeconds,"wreck-collision"));
                        }
                    } else {
                        stopAtWreck(target, wreck, endAge);
                    }
                    break;
                }
            }
        }
        if (!wreckStopUntil.isEmpty()) wreckStopUntil.values().removeIf(until -> until < nowSeconds);
        previousWreckTargets.clear();
        allShips().stream().filter(ship -> "active".equals(ship.state()))
                .forEach(ship -> previousWreckTargets.put(ship.id(), new HullPose(ship)));
        previousWreckCheckTime=nowSeconds;
    }



    /**
     * A surface ship running into a sinking hull stops, like at the coast: only while it moves toward the
     * hull, so it can always back off or turn away, and at most once a second per hull. The client stops
     * its own ship on the "wreck-stop" hit.
     */
    private void stopAtWreck(Vehicle ship, Wreck wreck, double age) {
        WreckPhysics.Pose pose = WreckPhysics.pose(wreck, age);
        double toX = pose.x() - ship.position().x(), toZ = pose.z() - ship.position().z();
        Vector2 velocity = Vector2.fromHeading(ship.heading()).scale(ship.speed());
        if (Math.abs(ship.speed()) < .3 || toX * velocity.x() + toZ * velocity.z() <= 0) return;
        String key = ship.id() + "|" + wreck.id();
        if (wreckStopUntil.getOrDefault(key, Double.NEGATIVE_INFINITY) > nowSeconds) return;
        wreckStopUntil.put(key, nowSeconds + 1);
        ship.stopAfterRamImpact();
        ramHits.add(new RamHitSnapshot("wreck-stop-" + wreck.id() + "-" + ship.id() + "-" + Math.round(nowSeconds * 1000),
                ship.teamId(), ship.id(), wreck.ship().id(), MathSupport.round(ship.position().x()),
                MathSupport.round(ship.position().z()), MathSupport.round(nowSeconds), "wreck-stop"));
    }

    private void recordRamHit(Vehicle attacker, Vehicle target) {
        ramHits.add(new RamHitSnapshot(
                "ram-" + attacker.id() + "-" + target.id() + "-" + Math.round(nowSeconds * 1000),
                attacker.teamId(),
                attacker.id(),
                target.id(),
                MathSupport.round(target.position().x()),
                MathSupport.round(target.position().z()),
                MathSupport.round(nowSeconds)
        ));
    }

    private void clearBotScoutPlaneAttackState(Vehicle ship) {
        botScoutPlaneFlyThroughTargets.remove(ship.id());
        botScoutPlaneFlyThroughUntil.remove(ship.id());
        Map<String, Integer> countedAttacks = botScoutPlaneNonHumanAttackStreakByPlane.remove(ship.id());
        if (countedAttacks == null) {
            return;
        }
        countedAttacks.forEach((key, count) ->
                botScoutPlaneNonHumanAttackStreakByHumanTarget.computeIfPresent(key, (ignored, value) -> {
                    int nextValue = value - count;
                    return nextValue > 0 ? nextValue : null;
                })
        );
    }

    static int shipValue(Vehicle ship) {
        if (ship instanceof Freighter) return SCORE_VALUE_FREIGHTER;
        if (ship instanceof Destroyer || ship instanceof Submarine) return SCORE_VALUE_WARSHIP;
        return 1;
    }

    private int scoreDeltaFor(String creditedPlayerId, String sunkTeamId) {
        return teamIdForController(creditedPlayerId)
                .or(() -> teamIdForCrewMember(creditedPlayerId))
                .map(teamId -> teamId.equals(sunkTeamId) ? SCORE_FRIENDLY_SUNK : SCORE_ENEMY_SUNK)
                .orElse(SCORE_ENEMY_SUNK);
    }

    /** A gunner aboard a destroyer controls no ship; his colour is the destroyer's. */
    private Optional<String> teamIdForCrewMember(String player) {
        return botCrewPlayersByShipId.entrySet().stream().filter(e -> e.getValue().contains(player)).map(Map.Entry::getKey)
                .flatMap(id -> allShips().stream().filter(s -> s.id().equals(id))).map(Vehicle::teamId).findFirst();
    }

    private Optional<String> teamIdForController(String controller) {
        return allShips().stream()
                .filter(ship -> controller.equals(ship.controlledBy()))
                .map(Vehicle::teamId)
                .findFirst();
    }

    /**
     * Only the person who fired earns the hit: a gunner, or the captain at his own gun. A bot gunner's hit
     * counts for the ship and its colour, never personally for the player on the bridge.
     */
    private String creditFor(String shipId, String shooterPlayerId) {
        if ("bot".equals(shooterPlayerId)) return "bot";
        return isHumanController(shooterPlayerId) ? shooterPlayerId : shooterController(shipId);
    }

    private String shooterController(String shipId) {
        return allShips().stream()
                .filter(ship -> ship.id().equals(shipId))
                .map(Vehicle::controlledBy)
                .findFirst()
                .orElse(null);
    }

    private boolean isHumanController(String controller) {
        return controller != null && !controller.isBlank() && !"bot".equals(controller) && !"scenario".equals(controller);
    }

    private void respawnSunkShips(NavigationService navigationService, WorldMap worldMap, RadarService radarService) {
        if (!mode.replacesLosses()) return;
        Set<Vector2> reservedRespawnPositions = new HashSet<>();
        allShips().stream()
                // Freighters on sea lanes come back on a lane; elsewhere (duel) they respawn like any ship.
                .filter(ship -> !(ship instanceof Freighter && freighterTraffic != null))
                .filter(ship -> ship.isReadyToRespawn(nowSeconds))
                .forEach(ship -> {
                    Fleet fleet = fleets.get(ship.teamId());
                    if (!fleetPopulation.mayReplace(ship, fleet)) return;
                    HullStart home = freighterHomes.get(ship.id());
                    if (home != null) {
                        // Wait until its own wreck has gone under, so the new hull never hides the sinking.
                        boolean wreckAtHome = wrecks.stream().anyMatch(w -> nowSeconds - w.sunkAt() < w.sinkSeconds() + 1
                                && w.ship().position().distanceTo(home.position()) < 150);
                        if (!wreckAtHome && !activeShipsTooClose(home.position(), reservedRespawnPositions)) {
                            reservedRespawnPositions.add(home.position());
                            ship.respawn(home.position(), home.heading(), nowSeconds);
                            ship.applyCommand(home.engineOrder(), 0);
                        }
                        return;
                    }
                    Vector2 position = findRespawnPosition(ship, navigationService, worldMap, radarService, reservedRespawnPositions);
                    if (navigationService.isShipBlocked(ship, position, ship.heading(), worldMap)
                            || activeShipsTooClose(position, reservedRespawnPositions)
                            || spawnOverlapsWreck(ship, position, worldMap)) {
                        return;
                    }
                    ship = prepareBotVehicleTypeForRespawn(ship);
                    reservedRespawnPositions.add(position);
                    double heading = respawnHeading(ship, position, worldMap);
                    ship.respawn(position, heading, nowSeconds);
                });
    }

    private boolean spawnOverlapsWreck(Vehicle ship, Vector2 position, WorldMap worldMap) {
        HullPose spawn = new HullPose(ship, ship.lifeId() + 1, position.x(), 0, position.z(),
                respawnHeading(ship, position, worldMap));
        return wrecks.stream().filter(w -> w.ship() instanceof TorpedoBoat)
                .anyMatch(w -> WreckPhysics.hits(w,nowSeconds-w.sunkAt(),spawn));
    }

    private Optional<Vector2> nearestLandCenter(Vector2 position, WorldMap worldMap) {
        return worldMap.landmasses().stream()
                .map(landmass -> new Vector2(landmass.x(), landmass.z()))
                .min((left, right) -> Double.compare(
                        position.distanceTo(left),
                        position.distanceTo(right)
                ));
    }

    private double respawnHeading(Vehicle ship, Vector2 position, WorldMap worldMap) {
        double heading = MathSupport.normalizeAngle(angleTo(nearestLandCenter(position, worldMap).orElse(new Vector2(0, 0)), position) + Math.PI);
        double headingVariation = Math.sin(stablePhase(ship.id())) * Math.toRadians(8);
        return MathSupport.normalizeAngle(heading + headingVariation);
    }

    private Vehicle prepareBotVehicleTypeForRespawn(Vehicle ship) {
        if (!ship.isBotControlled()) return ship;
        Fleet managedFleet = fleets.get(ship.teamId());
        if (fleetPopulation.manages(managedFleet))
            return managedFleet.changeVehicleType(ship, managedFleet.intendedVehicleType(ship));
        // Count every fleet slot, including destroyed boats awaiting their replacement.
        // Otherwise overlapping deaths can refill the same submarine quota repeatedly.
        Fleet fleet = fleets.get(ship.teamId());
        if (fleet.isBotDestroyerSlot(ship)) return fleet.changeVehicleType(ship, Destroyer.TYPE);
        long otherSubmarines = teamShips(ship.teamId()).stream()
                .filter(other -> other != ship).filter(Vehicle::isSubmarine).count();
        if (otherSubmarines < fleet.intendedSubmarineCount()) {
            return fleet.changeVehicleType(ship, "submarine");
        }
        if (!allowsDynamicScoutPlanes()) {
            return fleet.changeVehicleType(ship, VEHICLE_TORPEDO_BOAT);
        }
        int desiredScoutPlanes = desiredBotScoutPlaneCount(ship.teamId());
        long currentScoutPlanesWithoutRespawningShip = teamShips(ship.teamId()).stream()
                .filter(candidate -> !candidate.id().equals(ship.id()))
                .filter(Vehicle::isScoutPlane)
                .filter(Vehicle::isBotControlled)
                .count();
        return fleet.changeVehicleType(ship, currentScoutPlanesWithoutRespawningShip < desiredScoutPlanes
                ? VEHICLE_SCOUT_PLANE
                : VEHICLE_TORPEDO_BOAT);
    }

    private boolean allowsDynamicScoutPlanes() {
        return !"side-view-sandbox".equals(id) && !isTwoShipDuel();
    }

    private int desiredBotScoutPlaneCount(String teamId) {
        int humanTargets = activeHumanTargetsForScoutPlaneTeam(teamId).size();
        int desired = desiredBotScoutPlaneCountForHumanTargets(humanTargets);
        long humanControlledTeamShips = teamShips(teamId).stream()
                .filter(this::isHumanControlled)
                .count();
        int availableBotSlots = Math.max(0, teamShips(teamId).size() - (int) humanControlledTeamShips);
        return Math.min(desired, availableBotSlots);
    }

    private int desiredBotScoutPlaneCountForHumanTargets(int humanTargets) {
        if (humanTargets <= 0) {
            return BOT_SCOUT_PLANE_DESIRED_WITHOUT_HUMAN_TARGETS;
        }
        if (humanTargets <= 2) {
            return BOT_SCOUT_PLANE_DESIRED_WITH_ONE_OR_TWO_HUMAN_TARGETS;
        }
        return BOT_SCOUT_PLANE_DESIRED_WITH_MANY_HUMAN_TARGETS;
    }

    private List<Vehicle> teamShips(String teamId) {
        Fleet fleet = fleets.get(teamId);
        return fleet == null ? List.of() : fleet.ships();
    }

    Vector2 findRespawnPosition(Vehicle ship, NavigationService navigationService, WorldMap worldMap, RadarService radarService) {
        return findRespawnPosition(ship, navigationService, worldMap, radarService, Set.of());
    }

    private Vector2 findRespawnPosition(Vehicle ship, NavigationService navigationService, WorldMap worldMap, RadarService radarService,
                                        Set<Vector2> reservedRespawnPositions) {
        List<Vector2> candidates = respawnCandidates;
        if (candidates.isEmpty()) {
            return ship.position();
        }
        if (ship.isHumanControlled())
            return findHumanRespawnPosition(ship, navigationService, worldMap, reservedRespawnPositions);
        RespawnChoice firstDifferentCandidate = null;
        RespawnChoice firstNavigableCandidate = null;
        RespawnChoice bestFallbackCandidate = null;
        double bestFallbackScore = Double.NEGATIVE_INFINITY;
        RespawnChoice firstCandidate = null;
        int startIndex = nextRespawnCandidateIndex;
        for (int offset = 0; offset < candidates.size(); offset += 1) {
            int index = Math.floorMod(startIndex + offset, candidates.size());
            Vector2 candidate = candidates.get(index);
            RespawnChoice choice = new RespawnChoice(index, candidate);
            boolean sameAsLast = index == lastRespawnCandidateIndex;
            boolean blocked = navigationService.isShipBlocked(ship, candidate, ship.heading(), worldMap)
                    || spawnOverlapsWreck(ship,candidate,worldMap);
            boolean activeShipsTooClose = activeShipsTooClose(candidate, reservedRespawnPositions);
            double distanceToHumans = distanceToNearestHumanShip(candidate);
            boolean tooCloseToHuman = distanceToHumans <= radarService.range() + RESPAWN_HUMAN_RADAR_MARGIN;

            if (!sameAsLast && !blocked && !activeShipsTooClose && !tooCloseToHuman) {
                return selectRespawnChoice(choice, candidates.size());
            }
            if (!sameAsLast && !blocked && !activeShipsTooClose) {
                double fallbackScore = distanceToHumans;
                if (fallbackScore > bestFallbackScore) {
                    bestFallbackScore = fallbackScore;
                    bestFallbackCandidate = choice;
                }
            }
            if (!sameAsLast && !blocked && !activeShipsTooClose && firstNavigableCandidate == null) {
                firstNavigableCandidate = choice;
            }
            if (!sameAsLast && firstDifferentCandidate == null) {
                firstDifferentCandidate = choice;
            }
            if (firstCandidate == null) {
                firstCandidate = choice;
            }
        }
        RespawnChoice fallback = bestFallbackCandidate != null
                ? bestFallbackCandidate
                : firstNavigableCandidate != null
                ? firstNavigableCandidate
                : firstDifferentCandidate != null
                ? firstDifferentCandidate
                : firstCandidate;
        return selectRespawnChoice(fallback, candidates.size());
    }

    private Vector2 selectRespawnChoice(RespawnChoice choice, int candidateCount) {
        lastRespawnCandidateIndex = choice.index();
        nextRespawnCandidateIndex = Math.floorMod(choice.index() + 1, candidateCount);
        return choice.position();
    }

    private Vector2 findHumanRespawnPosition(Vehicle ship, NavigationService navigation, WorldMap world,
                                            Set<Vector2> reserved) {
        List<Vehicle> active = allShips().stream().filter(v -> "active".equals(v.state())).toList();
        int count = respawnCandidates.size();
        if (count == 0) return ship.position();
        double[] enemyDistanceSquared = new double[count];
        boolean[] available = new boolean[count];
        double spacingSquared = RESPAWN_MIN_SHIP_DISTANCE * RESPAWN_MIN_SHIP_DISTANCE;
        double clearanceSquared = HUMAN_RESPAWN_ENEMY_CLEARANCE * HUMAN_RESPAWN_ENEMY_CLEARANCE;
        // One inexpensive distance pass. Terrain/wreck checks are deferred to the chosen points.
        for (int i = 0; i < count; i++) {
            Vector2 point = respawnCandidates.get(i);
            double nearestEnemy = Double.POSITIVE_INFINITY;
            boolean free = true;
            for (Vehicle other : active) {
                if (other == ship) continue;
                double distance = squaredDistance(point, other.position());
                if (distance < spacingSquared || inFreighterPath(other, point)) free = false;
                if (!other.teamId().equals(ship.teamId())) nearestEnemy = Math.min(nearestEnemy, distance);
            }
            for (Vector2 other : reserved)
                if (squaredDistance(point, other) < spacingSquared) free = false;
            enemyDistanceSquared[i] = nearestEnemy;
            available[i] = free;
        }
        // Reproducible for simulation comparisons; different deaths/selections give varied choices.
        var random = new SplittableRandom((31L * ship.id().hashCode() + humanRespawnSelections++)
                ^ Double.doubleToLongBits(nowSeconds));
        for (int attempt = 0; attempt < count; attempt++) {
            int best = -1, bestPriority = -1, ties = 0;
            for (int i = 0; i < count; i++) {
                if (!available[i]) continue;
                boolean safe = enemyDistanceSquared[i] >= clearanceSquared;
                int priority = (safe ? 2 : 0) + (i != lastRespawnCandidateIndex ? 1 : 0);
                if (priority > bestPriority) {
                    best = i; bestPriority = priority; ties = 1;
                } else if (priority == bestPriority) {
                    if (safe ? random.nextInt(++ties) == 0
                            : enemyDistanceSquared[i] > enemyDistanceSquared[best]) best = i;
                }
            }
            if (best < 0) break;
            available[best] = false;
            Vector2 point = respawnCandidates.get(best);
            if (!navigation.isShipBlocked(ship, point, ship.heading(), world) && !spawnOverlapsWreck(ship, point, world))
                return selectRespawnChoice(new RespawnChoice(best, point), count);
        }
        // Preserve the existing physical-validation/retry behavior if every point is occupied.
        return selectRespawnChoice(new RespawnChoice(0, respawnCandidates.get(0)), count);
    }

    private static double squaredDistance(Vector2 a, Vector2 b) {
        double dx = a.x() - b.x(), dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }

    private boolean activeShipsTooClose(Vector2 candidate, Set<Vector2> reservedRespawnPositions) {
        boolean reservedTooClose = reservedRespawnPositions.stream()
                .anyMatch(position -> position.distanceTo(candidate) < RESPAWN_MIN_SHIP_DISTANCE);
        if (reservedTooClose) {
            return true;
        }
        return allShips().stream()
                .filter(ship -> "active".equals(ship.state()))
                .anyMatch(ship -> ship.position().distanceTo(candidate) < RESPAWN_MIN_SHIP_DISTANCE
                        || inFreighterPath(ship, candidate));
    }

    /** A freighter cannot be rammed and keeps its lane: a ship set down ahead of it has no time to get clear. */
    static final double RESPAWN_FREIGHTER_AHEAD = 600;
    static final double RESPAWN_FREIGHTER_ASTERN = 80;
    static final double RESPAWN_FREIGHTER_SIDE = 120;

    static boolean inFreighterPath(Vehicle ship, Vector2 candidate) {
        if (!(ship instanceof Freighter)) return false;
        double dx = candidate.x() - ship.position().x(), dz = candidate.z() - ship.position().z();
        double along = dx * Math.sin(ship.heading()) + dz * Math.cos(ship.heading());
        double side = dx * Math.cos(ship.heading()) - dz * Math.sin(ship.heading());
        return along > -RESPAWN_FREIGHTER_ASTERN && along < RESPAWN_FREIGHTER_AHEAD && Math.abs(side) < RESPAWN_FREIGHTER_SIDE;
    }

    private double distanceToNearestHumanShip(Vector2 candidate) {
        return allShips().stream()
                .filter(ship -> "active".equals(ship.state()))
                // Freighters are run by the scenario, not by a player: they must not push bots into a player's radar.
                .filter(Vehicle::isHumanControlled)
                .mapToDouble(ship -> ship.position().distanceTo(candidate))
                .min()
                .orElse(Double.POSITIVE_INFINITY);
    }

    private record RespawnChoice(int index, Vector2 position) {
    }





    private boolean fireTorpedo(Vehicle ship, double cooldownSeconds, double headingOffsetRadians) {
        return fireTorpedo(ship, cooldownSeconds, headingOffsetRadians, null);
    }

    boolean fireTorpedoAtTarget(Vehicle ship, Vehicle target, double cooldownSeconds, double headingOffsetRadians) {
        return fireTorpedo(ship, cooldownSeconds, headingOffsetRadians, null, target);
    }

    private boolean fireTorpedo(Vehicle ship, double cooldownSeconds, double headingOffsetRadians, Integer requestedTubeSide) {
        return fireTorpedo(ship, cooldownSeconds, headingOffsetRadians, requestedTubeSide, null);
    }

    private boolean fireTorpedo(Vehicle ship, double cooldownSeconds, double headingOffsetRadians, Integer requestedTubeSide, Vehicle target) {
        if (!ship.canFire(nowSeconds)) {
            return false;
        }

        double heading = MathSupport.normalizeAngle(ship.heading() + headingOffsetRadians);
        int tubeSide = normalizeTubeSide(requestedTubeSide);
        Vector2 forward = Vector2.fromHeading(heading);
        Vector2 muzzlePosition = torpedoMuzzlePosition(ship, heading, tubeSide);
        double launchY = ship.isSubmarine() && ship.y() < -1.87 * TORPEDO_BOAT_MODEL_SCALE
                ? ship.y() + .2 * TORPEDO_BOAT_MODEL_SCALE : .05;
        if (target != null && !torpedoDepthCanDamageShip(launchY, target)) return false;
        // Test whether the underlying aim estimate is plausible; the real tube course may
        // differ by the configured aiming error. All safety checks use the real course.
        double aimError = target == null ? 0 : botAimErrorAngle(ship, target);
        Vector2 estimateForward = aimError == 0 ? forward : Vector2.fromHeading(heading - aimError);
        Vector2 estimateMuzzle = aimError == 0 ? muzzlePosition : torpedoMuzzlePosition(ship, heading - aimError, tubeSide);
        if (target != null && !botTorpedoIntercepts(ship, estimateMuzzle, estimateForward, target, launchY)) {
            return false;
        }
        if (target != null) {
            BotTorpedoAim aim = BotTorpedoAim.forTarget(ship, target, botCombatConfig(ship).fireMaxRange());
            if (aim == null) return false;
            Vector2 realEnd = aimError == 0 ? aim.targetPosition()
                    : muzzlePosition.add(forward.scale(muzzlePosition.distanceTo(aim.targetPosition())));
            if (botTorpedoPathBlockedByLand(muzzlePosition, aim.targetPosition(), realEnd)) return false;
        }
        if (target != null && torpedoLaunchWouldHitFriendlyShip(ship, muzzlePosition, heading, launchY)) {
            return false;
        }
        ship.markFired(nowSeconds, cooldownSeconds);
        boolean underwater = ship.isSubmarine() && ship.y() < -1.87 * TORPEDO_BOAT_MODEL_SCALE;
        Torpedo torpedo = new Torpedo(
                "torpedo-" + nextTorpedoId++,
                ship.teamId(),
                ship.id(),
                muzzlePosition,
                heading,
                BotTorpedoAim.speed(ship),
                nowSeconds,
                RadarService.TORPEDO_RANGE,
                tubeSide
        );
        if (underwater) {
            torpedo = Torpedo.submerged(torpedo.id(), ship.teamId(), ship.id(), muzzlePosition, heading,
                    torpedo.speed(), nowSeconds, RadarService.TORPEDO_RANGE, tubeSide,
                    ship.y() + .2 * TORPEDO_BOAT_MODEL_SCALE);
        }
        torpedoes.add(torpedo);
        return true;
    }

    // Test the real fixed-tube course in the target's moving frame. No target mutation/mapping.
    private boolean botTorpedoIntercepts(Vehicle shooter, Vector2 start, Vector2 forward,
                                        Vehicle target, double y) {
        double speed = BotTorpedoAim.speed(shooter);
        Vector2 relativeVelocity = forward.scale(speed)
                .subtract(Vector2.fromHeading(target.heading()).scale(target.speed()));
        double duration = botCombatConfig(shooter).fireMaxRange() / speed;
        Vector2 end = start.add(relativeVelocity.scale(duration));
        if (target.isSubmarine()) {
            // In the target's moving frame the target stands still, so its footprint can be tested directly.
            return Double.isFinite(SubmarineProjectileGeometry.hitFraction(
                    start.x(), y, start.z(), end.x(), y, end.z(), target))
                    || magneticPistolCanReach(y, target) && segmentCrossesMagneticField(start, end, target);
        }
        return torpedoLineHitsShip(start, relativeVelocity.normalized(), target,
                start.distanceTo(end), TORPEDO_HULL_MARGIN);
    }

    private double torpedoMuzzleForwardOffset(Vehicle ship) {
        return ship.isSubmarine() ? 5.45 : HullProfile.of(ship).torpedoMuzzleForward();
    }

    private double torpedoMuzzleSideOffset(Vehicle ship) {
        return ship.isSubmarine() ? 0.24 : HullProfile.of(ship).torpedoMuzzleSide();
    }

    Vector2 torpedoMuzzlePosition(Vehicle ship, double heading, int tubeSide) {
        Vector2 forward = Vector2.fromHeading(heading);
        Vector2 right = new Vector2(Math.cos(heading), -Math.sin(heading));
        return ship.position()
                .add(forward.scale(torpedoMuzzleForwardOffset(ship) * TORPEDO_BOAT_MODEL_SCALE))
                .add(right.scale(tubeSide * torpedoMuzzleSideOffset(ship) * TORPEDO_BOAT_MODEL_SCALE));
    }

    boolean torpedoLaunchWouldHitFriendlyShip(Vehicle shooter, Vector2 muzzlePosition, double heading) {
        return torpedoLaunchWouldHitFriendlyShip(shooter, muzzlePosition, heading, .05);
    }

    private boolean botTorpedoPathBlockedByLand(Vector2 start, Vector2 end, Vector2 realEnd) {
        // Only just before a possible shot. Most islands can be rejected with four comparisons.
        double minX = Math.min(Math.min(start.x(), end.x()), realEnd.x()), maxX = Math.max(Math.max(start.x(), end.x()), realEnd.x());
        double minZ = Math.min(Math.min(start.z(), end.z()), realEnd.z()), maxZ = Math.max(Math.max(start.z(), end.z()), realEnd.z());
        var obstacles = new ArrayList<Landmass>();
        for (Landmass land : worldMap.landmasses()) {
            if (land.x() + Math.abs(land.rx()) * 1.51 < minX || land.x() - Math.abs(land.rx()) * 1.51 > maxX
                    || land.z() + Math.abs(land.rz()) * 1.51 < minZ || land.z() - Math.abs(land.rz()) * 1.51 > maxZ) continue;
            obstacles.add(land);
        }
        if (obstacles.isEmpty()) return false;
        var nearbyLand = new WorldMap(worldMap.version(), obstacles);
        return LandGeometry.lineIntersectsBlockedLand(start, end, nearbyLand)
                || realEnd != end && LandGeometry.lineIntersectsBlockedLand(start, realEnd, nearbyLand);
    }

    boolean torpedoLaunchWouldHitFriendlyShip(Vehicle shooter, Vector2 muzzlePosition, double heading, double launchY) {
        Vector2 forward = Vector2.fromHeading(heading);
        double torpedoSpeed = SHIP_TORPEDO_BASE_SPEED + Math.max(0, shooter.speed()) * SHIP_TORPEDO_SPEED_GAIN;
        double nearbyRange = 3 * BotNavigation.SHIP_LENGTH;
        double clearance = BotNavigation.SHIP_LENGTH * .65;
        for (Vehicle friend : allShips()) {
            if (!"active".equals(friend.state()) || friend.isScoutPlane() || friend == shooter
                    || !friend.teamId().equals(shooter.teamId()) || !torpedoDepthCanDamageShip(launchY, friend)) continue;
            if (torpedoLineHitsShipAtDepth(muzzlePosition, forward, friend, launchY, botCombatConfig(shooter).fireMaxRange())) return true;
            double dx = friend.position().x() - muzzlePosition.x(), dz = friend.position().z() - muzzlePosition.z();
            if (dx * dx + dz * dz > nearbyRange * nearbyRange) continue;
            // One relative-motion calculation, not a trajectory simulation or a second fleet scan.
            double vx = Math.sin(friend.heading()) * friend.speed() - forward.x() * torpedoSpeed;
            double vz = Math.cos(friend.heading()) * friend.speed() - forward.z() * torpedoSpeed;
            double closing = dx * vx + dz * vz;
            if (closing >= 0) continue;
            double t = MathSupport.clamp(-closing / Math.max(.001, vx * vx + vz * vz), 0, 2);
            double x = dx + vx * t, z = dz + vz * t;
            if (x * x + z * z < clearance * clearance) return true;
        }
        return false;
    }

    private boolean torpedoLineHitsShipAtDepth(Vector2 start, Vector2 forward, Vehicle target, double y, double maxRange) {
        if (target.isSubmarine()) {
            Vector2 end = start.add(forward.scale(maxRange));
            return Double.isFinite(SubmarineProjectileGeometry.hitFraction(
                    start.x(), y, start.z(), end.x(), y, end.z(), target));
        }
        return torpedoLineHitsShip(start, forward, target, maxRange, TORPEDO_HULL_MARGIN);
    }

    boolean torpedoLineHitsShip(Vector2 muzzlePosition, Vector2 forward, Vehicle target, double maxRange, double margin) {
        Vector2 right = new Vector2(forward.z(), -forward.x());
        double broadRadius = (TORPEDO_BROAD_PHASE_RADIUS + margin) * TORPEDO_BOAT_MODEL_SCALE;
        Vector2 toFriendly = target.position().subtract(muzzlePosition);
        double along = toFriendly.x() * forward.x() + toFriendly.z() * forward.z();
        // A centre behind the muzzle can still have its bow around/in front of the tube.
        // Reject only when the entire bounding hull lies outside the forward firing segment.
        if (along < -broadRadius || along > maxRange + broadRadius) {
            return false;
        }
        double lateral = Math.abs(toFriendly.x() * right.x() + toFriendly.z() * right.z());
        if (lateral > broadRadius) {
            return false;
        }

        double sweepStart = Math.max(0, along - broadRadius);
        double sweepEnd = Math.min(maxRange, along + broadRadius);
        double sweepStep = Math.max(TORPEDO_SWEEP_STEP, TORPEDO_BOAT_MODEL_SCALE);
        for (double distance = sweepStart; distance <= sweepEnd; distance += sweepStep) {
            if (pointHitsShipHull(muzzlePosition.add(forward.scale(distance)), target, margin)) {
                return true;
            }
        }
        Vector2 endPoint = muzzlePosition.add(forward.scale(sweepEnd));
        return pointHitsShipHull(endPoint, target, margin);
    }

    private int normalizeTubeSide(Integer value) {
        if (value == null) {
            return 0;
        }
        if (value < 0) {
            return -1;
        }
        if (value > 0) {
            return 1;
        }
        return 0;
    }

    boolean fireAirTorpedo(Vehicle plane, double cooldownSeconds, double heading) {
        heading = MathSupport.normalizeAngle(heading);
        Vector2 releasePosition = plane.position().add(Vector2.fromHeading(heading).scale(BOT_SCOUT_PLANE_AIR_TORPEDO_RELEASE_OFFSET));
        torpedoes.add(Torpedo.airDropped(
                "torpedo-" + nextTorpedoId++,
                plane.teamId(),
                plane.id(),
                releasePosition,
                heading,
                Math.max(0, plane.speed()),
                airTorpedoSpeed(plane),
                plane.y() - BOT_SCOUT_PLANE_AIR_TORPEDO_RELEASE_Y_OFFSET,
                plane.verticalSpeed(),
                nowSeconds,
                RadarService.TORPEDO_RANGE
        ));
        plane.markFired(nowSeconds, BOT_SCOUT_PLANE_POST_TORPEDO_BOMB_DELAY_SECONDS);
        nextBotScoutPlaneTorpedoTime = nowSeconds + cooldownSeconds;
        return true;
    }

    private boolean firePlayerAirTorpedo(Vehicle plane, double cooldownSeconds, double heading) {
        if (!plane.canDropBomb(nowSeconds)) {
            return false;
        }
        heading = MathSupport.normalizeAngle(heading);
        Vector2 releasePosition = plane.position().add(Vector2.fromHeading(heading).scale(BOT_SCOUT_PLANE_AIR_TORPEDO_RELEASE_OFFSET));
        torpedoes.add(Torpedo.airDropped(
                "torpedo-" + nextTorpedoId++,
                plane.teamId(),
                plane.id(),
                releasePosition,
                heading,
                Math.max(0, plane.speed()),
                airTorpedoSpeed(plane),
                plane.y() - BOT_SCOUT_PLANE_AIR_TORPEDO_RELEASE_Y_OFFSET,
                plane.verticalSpeed(),
                nowSeconds,
                RadarService.TORPEDO_RANGE
        ));
        plane.markFired(nowSeconds, cooldownSeconds);
        return true;
    }

    double airTorpedoSpeed(Vehicle plane) {
        return BOT_SCOUT_PLANE_AIR_TORPEDO_BASE_SPEED + Math.max(0, plane.speed()) * BOT_SCOUT_PLANE_AIR_TORPEDO_SPEED_GAIN;
    }

    private void checkGameOver() {
        if (mode != GameMode.BURN_DOWN || fleets.size() < 2) return;
        Map<String, Integer> humans = humanCounts.get();
        String survivor = null;
        int survivors = 0;
        boolean defeated = false;
        for (Fleet fleet : fleets.values()) {
            int boats = torpedoBoatCapacity(fleet.teamId()) / 4;
            if (mode.defeated(boats, humans.getOrDefault(fleet.teamId(), 0))) defeated = true;
            else { survivor = fleet.teamId(); survivors++; }
        }
        if (defeated) {
            state = "finished";
            winningTeam = survivors == 1 ? survivor : null;
        }
    }

    /** A ship's state for the clients, always with its fixed designation. */
    private VehicleSnapshot snapshotOf(Vehicle ship) {
        designations.assign(ship);
        return ship.snapshot();
    }

    private List<Vehicle> allShips() {
        if (freighters.isEmpty()) return fleets.values().stream().flatMap(fleet -> fleet.ships().stream()).toList();
        List<Vehicle> ships = new ArrayList<>();
        for (Fleet fleet : fleets.values()) ships.addAll(fleet.ships());
        ships.addAll(freighters);
        return ships;
    }

    private Optional<Vehicle> findShipById(String shipId) {
        return allShips().stream()
                .filter(ship -> ship.id().equals(shipId))
                .findFirst();
    }

    private static Map<String, Fleet> createFleets(List<FleetSetup> fleetSetups) {
        Map<String, Fleet> fleets = new LinkedHashMap<>();
        fleetSetups.forEach(setup -> fleets.put(setup.teamId(), new Fleet(setup.teamId(), createShips(setup.ships()))));
        return fleets;
    }

    private static List<Vehicle> createShips(List<VehicleSetup> shipSetups) {
        return shipSetups.stream()
                .map(GameSession::createShip)
                .toList();
    }

    private static Vehicle createShip(VehicleSetup setup) {
        Vehicle ship = Vehicle.create(setup.vehicleType(), setup.id(), setup.teamId(), setup.position(),
                MathSupport.normalizeAngle(setup.heading()), setup.controlledBy());
        ship.applyCommand(ship.isScoutPlane() ? 7 : setup.engineOrder(), setup.rudderDegrees());
        ship.y(setup.y());
        ship.nextFireTime(setup.nextFireDelaySeconds());
        return ship;
    }

    double relativeBearing(Vehicle ship, Vector2 target) {
        return MathSupport.normalizeAngle(angleTo(target, ship.position()) - ship.heading());
    }

    double angleTo(Vector2 target, Vector2 from) {
        return Math.atan2(target.x() - from.x(), target.z() - from.z());
    }

    double angularDistance(double left, double right) {
        return Math.abs(MathSupport.normalizeAngle(left - right));
    }

    double stablePhase(String value) {
        int hash = Math.abs(value.hashCode());
        return (hash % 6283) / 1000.0;
    }

    static Vector2 rightFromHeading(double heading) {
        return new Vector2(Math.cos(heading), -Math.sin(heading));
    }

    private static double bombPatternOffset(int index) {
        double side = index % 2 == 0 ? -1.0 : 1.0;
        return side * BOMB_PATTERN_LATERAL_SPACING;
    }

    private static double bombPatternHeadingJitter(int index) {
        return (unitNoise(index * 97 + 31) - 0.5) * BOMB_PATTERN_HEADING_JITTER;
    }

    private static double bombPatternSpeedJitter(int index) {
        return (unitNoise(index * 83 + 47) - 0.5) * BOMB_PATTERN_SPEED_JITTER;
    }

    private static double unitNoise(int seed) {
        double value = Math.sin(seed * 12.9898) * 43758.5453;
        return value - Math.floor(value);
    }

    private record PendingBombRelease(String shipId, double releaseAtSeconds, int index) {
    }



}
