package de.kuestenkrieg.game;

import static de.kuestenkrieg.game.GameRules.*;

import java.util.*;
import de.kuestenkrieg.webapp.gameconfig.BotCombatConfig;
import de.kuestenkrieg.game.GameSession.BotIntent;

/** Shared collision avoidance, helm, escape manoeuvres and torpedo fire for water vehicles. */
final class WaterBotNavigation {
  private GameSession session;
  private Map<SurfaceVehicle, BotCommand> plannedEscapes;
  private List<BotCourseRequest> pendingCourses;

  @FunctionalInterface
  interface AttackSpeed<V extends SurfaceVehicle> {
    int engineOrder(V vehicle, Vehicle target, double distance, double bearing, de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig runtime);
  }

  private record BotCommand(int engineOrder, int rudder) {
    void apply(SurfaceVehicle vehicle) {
      vehicle.applyCommand(engineOrder, rudder);
    }
  }

  private record BotCourseRequest(SurfaceVehicle vehicle, int engineOrder, int rudder) {}

  WaterBotNavigation() {}

  WaterBotNavigation(GameSession session) {
    this.session = session;
  }

  void beginRound(BotSituation situation) {
    session = situation.session();
    if (!session.parallelBotNavigation) return;
    List<SurfaceVehicle> vehicles =
        situation.round().waterVehicles().stream()
            .filter(Vehicle::isBotControlled)
            .map(SurfaceVehicle.class::cast)
            .toList();
    List<BotCommand> commands =
        BotNavigationStream.map(
            vehicles, vehicle -> vehicle.hasGlancingRamBackoff(session.nowSeconds) ? null
                : escapeCommand(vehicle, situation.navigation(), situation.world()));
    plannedEscapes = new HashMap<>();
    for (int i = 0; i < vehicles.size(); i++) plannedEscapes.put(vehicles.get(i), commands.get(i));
    pendingCourses = new ArrayList<>();
  }

  void finishRound(BotSituation situation) {
    if (pendingCourses == null) return;
    List<BotCommand> commands =
        BotNavigationStream.map(
            pendingCourses,
            request ->
                courseCommand(
                    request.vehicle(),
                    request.engineOrder(),
                    request.rudder(),
                    situation.navigation(),
                    situation.world()));
    for (int i = 0; i < commands.size(); i++)
      commands.get(i).apply(pendingCourses.get(i).vehicle());
  }

  void clearRound() {
    plannedEscapes = null;
    pendingCourses = null;
  }

  <V extends SurfaceVehicle> void calculate(
      V vehicle,
      BotSituation situation,
      long tick,
      BotGoal goal,
      Vector2 escapeFromThreat,
      AttackSpeed<V> attackSpeed) {
    session = situation.session();
    NavigationService navigationService = situation.navigation();
    WorldMap worldMap = situation.world();
    List<Vehicle> waterVehicles = situation.round().waterVehicles();
    List<BotWreckObstacle> wreckObstacles = situation.wreckObstacles();
    BotIntent intent = situation.round().boats().get(vehicle);
    BotNavigation plan = vehicle.botNavigation;
    Vehicle contact = goal.kind() == BotGoal.Kind.ENEMY ? goal.target() : null;
    BotCombatConfig config = session.botCombatConfig(vehicle);
    BotTorpedoAim aim = contact == null || !session.botMayTorpedo(vehicle, contact)
        ? null : BotTorpedoAim.forTarget(vehicle, contact, config.fireMaxRange(), session.botAimErrorAngle(vehicle, contact));
    boolean routeUpdated = intent.routeUpdated();
    boolean gunnery = vehicle instanceof Destroyer && contact != null;
    if (!gunnery) plan.gunneryWaypoint = null;
    if (routeUpdated) {
      BotNavigation.Course desired = courseForGoal(vehicle, contact, goal, attackSpeed);
      Vector2 destination = new Vector2(goal.x(), goal.z());
      if (gunnery) {
        // The destroyer fights with its guns: it keeps its distance and turns its broadside to the enemy.
        // It steers for a distant point and keeps it, instead of setting a new one every second:
        // only when that point is close, or the wanted course has moved far from it, is a new one set.
        double heading = gunneryHeading(vehicle, contact.position());
        Vector2 kept = plan.gunneryWaypoint;
        if (kept == null || vehicle.position().distanceTo(kept) < GUNNERY_WAYPOINT_RENEW
            || Math.abs(MathSupport.normalizeAngle(bearing(vehicle.position(), kept) - heading)) > GUNNERY_WAYPOINT_KEEP)
          plan.gunneryWaypoint = vehicle.position().add(Vector2.fromHeading(heading).scale(GUNNERY_ROUTE_LENGTH));
        destination = plan.gunneryWaypoint;
        desired = new BotNavigation.Course(bearing(vehicle.position(), destination), desired.engineOrder());
      } else if (aim != null) {
        desired = new BotNavigation.Course(aim.heading(), desired.engineOrder());
        destination = vehicle.position().add(Vector2.fromHeading(aim.heading())
            .scale(vehicle.position().distanceTo(destination)));
      }
      plan.planRoute(vehicle, destination, desired.engineOrder(), navigationService, worldMap);
      plan.directAttackRoute = !gunnery && aim != null && plan.route != null
          && Math.abs(MathSupport.normalizeAngle(plan.route.heading() - aim.heading())) < 1e-9;
      if (plan.directAttackRoute) plan.route = new BotNavigation.Course(aim.heading(), plan.route.engineOrder());
    }
    if (plan.encounterDue(tick))
      plan.planEncounter(vehicle, waterVehicles, navigationService, worldMap, wreckObstacles);
    if (plan.forwardDue(tick)) plan.checkForward(vehicle, navigationService, worldMap);
    plan.checkNear(vehicle, waterVehicles, navigationService, worldMap, wreckObstacles);

    // Emergency rules have highest priority. They never overwrite a stored route/encounter plan.
    if (vehicle.hasGlancingRamBackoff(session.nowSeconds)) {
      boolean rearBlocked =
          navigationService.isShipMovementBlocked(vehicle, vehicle.position(), vehicle.heading(), -1, worldMap)
              || !BotNavigation.reverseTrafficClear(vehicle, waterVehicles)
              || !reverseWreckClear(vehicle, wreckObstacles);
      if (rearBlocked) {
        vehicle.cancelGlancingRamBackoff();
        vehicle.applyCommand(ENGINE_STOP, 0);
      } else vehicle.applyGlancingRamBackoff(session.nowSeconds);
      return;
    }
    if (escapeBlockedWater(vehicle, waterVehicles, navigationService, worldMap, wreckObstacles)) return;
    if (vehicle instanceof Destroyer destroyer) {
      // All-round lookouts with sight range, reaction time and a chance to miss the wake (admin settings).
      Torpedo sighted = DestroyerTorpedoLookout.threat(destroyer, session, session.runtimeConfig().destroyerBot());
      if (sighted != null) {
        applyBotCommand(vehicle, DestroyerTorpedoLookout.combEngineOrder(),
            DestroyerTorpedoLookout.combRudder(vehicle, sighted), navigationService, worldMap);
        return;
      }
    } else {
      Optional<Torpedo> threat = visibleIncomingTorpedo(vehicle);
      if (threat.isPresent()) {
        evadeTorpedo(vehicle, threat.get(), navigationService, worldMap);
        return;
      }
    }
    BotNavigation.Course urgent =
        escapeFromThreat == null
            ? null
            : new BotNavigation.Course(
                bearingTo(
                    vehicle, vehicle.position().add(vehicle.position().subtract(escapeFromThreat))),
                ENGINE_FULL);
    BotNavigation.Course aircraft =
        plan.aircraftEvasion == null
            ? null
            : plan.aircraftEvasion.course(vehicle, session.nowSeconds, navigationService, worldMap);
    BotNavigation.Course selected = plan.selected(urgent, aircraft);
    if (selected != null) {
      boolean ordinary =
          contact == null
              && urgent == null
              && aircraft == null
              && plan.near == null
              && plan.forward == null
              && plan.encounter == null
              && !plan.nearbyTraffic
              && goal.kind() != BotGoal.Kind.SEARCH
              && goal.kind() != BotGoal.Kind.LAST_KNOWN_COURSE;
      int order =
          plan.acceleration.order(
              selected.engineOrder(), vehicle.speed(), session.nowSeconds, ordinary);
      int rudder =
          aim != null && plan.directAttackRoute && selected == plan.route
              ? BotHelm.aimRudder(vehicle.heading(), vehicle.turnVelocity(), vehicle.speed(), aim, config)
              : (gunnery || vehicle instanceof Destroyer escort && escort.escortWaypoint != null) && selected == plan.route
              ? BotHelm.gentleRudder(vehicle.heading(), vehicle.turnVelocity(), vehicle.speed(), selected.heading())
              : BotHelm.rudder(
                  vehicle.heading(), vehicle.turnVelocity(), vehicle.speed(), selected.heading());
      // The destroyer's helmsman holds a rudder angle instead of correcting every tick; evasion asks for
      // its angle at once. Either way the wheel turns at a person's speed (Destroyer.wheelDegreesPerSecond).
      if (vehicle instanceof Destroyer) {
        if (urgent == null && aircraft == null) rudder = plan.helmsman.hold(rudder, session.nowSeconds);
        else plan.helmsman.release(rudder);
      }
      vehicle.applyCommand(order, rudder);
    }
    else vehicle.applyCommand(ENGINE_STOP, 0);
    // Reuse the staggered one-second route slot; blocked shots must not rescan terrain every tick.
    if (contact != null && routeUpdated) fireBotWeapons(vehicle, contact, aim);
  }

  static final double GUNNERY_FAR_RANGE = 480;
  private static final double GUNNERY_ROUTE_LENGTH = 600;
  /** A kept gunnery waypoint is renewed when nearer than this, or when the wanted course is this far off. */
  static final double GUNNERY_WAYPOINT_RENEW = 150;
  static final double GUNNERY_WAYPOINT_KEEP = Math.toRadians(30);

  private static double bearing(Vector2 from, Vector2 to) {
    return Math.atan2(to.x() - from.x(), to.z() - from.z());
  }
  /** Course errors below this keep the destroyer on its straight line. */
  static final double GUNNERY_STEADY_COURSE = Math.toRadians(14);

  /**
   * The angle to the bearing grows smoothly with closeness: far off it approaches at 25 degrees,
   * at gun range it runs across the bearing, close in it opens the range at 130 degrees. The side
   * nearer the current heading is kept, and small errors keep the course, so it runs straight lines.
   */
  /**
   * No broadside manoeuvres: with guns fore, aft and amidships at least one always bears. Beyond
   * GUNNERY_FAR_RANGE the destroyer closes straight in; nearer it simply holds its course.
   */
  double gunneryHeading(SurfaceVehicle vehicle, Vector2 enemy) {
    if (vehicle.position().distanceTo(enemy) <= GUNNERY_FAR_RANGE) return vehicle.heading();
    double heading = bearingTo(vehicle, enemy);
    return Math.abs(MathSupport.normalizeAngle(heading - vehicle.heading())) < GUNNERY_STEADY_COURSE
        ? vehicle.heading() : heading;
  }

  private double bearingTo(SurfaceVehicle vehicle, Vector2 position) {
    Vector2 offset = position.subtract(vehicle.position());
    return offset.x() == 0 && offset.z() == 0
        ? vehicle.heading()
        : Math.atan2(offset.x(), offset.z());
  }

  <V extends SurfaceVehicle> BotNavigation.Course courseForGoal(
      V vehicle, Vehicle contact, BotGoal goal, AttackSpeed<V> attackSpeed) {
    Vector2 destination = new Vector2(goal.x(), goal.z());
    int order =
        switch (goal.kind()) {
          case ENEMY ->
              attackSpeed.engineOrder(
                  vehicle,
                  contact,
                  vehicle.position().distanceTo(destination),
                  session.relativeBearing(vehicle, destination), session.runtimeConfig());
          case LAST_KNOWN_COURSE, SEARCH -> ENGINE_FLANK;
          case RETAINED_COURSE -> vehicle.botNavigation.route.engineOrder();
          case PATROL, NONE ->
              attackSpeed.engineOrder(
                  vehicle,
                  null,
                  vehicle.position().distanceTo(destination),
                  session.relativeBearing(vehicle, destination), session.runtimeConfig());
        };
    return new BotNavigation.Course(bearingTo(vehicle, destination), order);
  }

  private boolean escapeBlockedWater(
      SurfaceVehicle vehicle,
      List<Vehicle> waterVehicles,
      NavigationService navigationService,
      WorldMap worldMap,
      List<BotWreckObstacle> wreckObstacles) {
    BotCommand command =
        plannedEscapes == null
            ? escapeCommand(vehicle, navigationService, worldMap)
            : plannedEscapes.get(vehicle);
    if (command == null) return false;
    if (command.engineOrder() < ENGINE_STOP
        && (!BotNavigation.reverseTrafficClear(vehicle, waterVehicles)
            || !reverseWreckClear(vehicle, wreckObstacles))) {
      vehicle.applyCommand(ENGINE_STOP, 0);
      return true;
    }
    if (command.engineOrder() > ENGINE_STOP && !BotNavigation.forwardEscapeTrafficClear(vehicle, waterVehicles)) {
      // Keep turning away from the coast, but without way on toward the friend ahead.
      vehicle.applyCommand(ENGINE_STOP, command.rudder());
      return true;
    }
    command.apply(vehicle);
    return true;
  }

  private boolean reverseWreckClear(SurfaceVehicle vehicle, List<BotWreckObstacle> wrecks) {
    if (wrecks.isEmpty()) return true;
    var reverse = new BotNavigation.Course(vehicle.heading() + Math.PI, ENGINE_ONE_THIRD);
    for (BotWreckObstacle wreck : wrecks)
      if (!wreck.courseClear(vehicle, reverse, BotNavigation.NEAR_RANGE, 3)) return false;
    return true;
  }

  private BotCommand escapeCommand(
      SurfaceVehicle vehicle, NavigationService navigationService, WorldMap worldMap) {
    Vector2 forward = Vector2.fromHeading(vehicle.heading());
    double lookAheadDistance =
        MathSupport.clamp(Math.abs(vehicle.speed()) * 6.0 + 22.0, 24.0, 78.0);
    Vector2 nearLookAhead = vehicle.position().add(forward.scale(4));
    Vector2 farLookAhead = vehicle.position().add(forward.scale(lookAheadDistance));
    boolean blockedHere =
        navigationService.isShipBlocked(vehicle, vehicle.position(), vehicle.heading(), worldMap);
    boolean blockedNear =
        navigationService.isShipBlocked(vehicle, nearLookAhead, vehicle.heading(), worldMap);
    boolean blockedAhead =
        blockedNear
            || navigationService.isShipBlocked(vehicle, vehicle.position().add(forward.scale(14)), vehicle.heading(), worldMap)
            || navigationService.isShipBlocked(vehicle, farLookAhead, vehicle.heading(), worldMap);

    // A rock small enough to lie between the hull's probe points stops the bow in the very next metre
    // while 4 m on looks clear: the ship is held where it is although the way ahead seems free. Only
    // checked at a standstill under way ahead, so it costs nothing while the ship moves.
    if (vehicle.botStuckReverse) {
      if (session.nowSeconds < vehicle.botReverseUntil
          && !navigationService.isShipMovementBlocked(vehicle, vehicle.position(), vehicle.heading(), -1, worldMap))
        // Astern with the wheel over swings the bow toward the escape side.
        return new BotCommand(ENGINE_ASTERN, -rudderTowardHeading(vehicle, vehicle.botEscapeHeading));
      vehicle.botStuckReverse = false;
      vehicle.botReverseUntil = 0;
      vehicle.botEscapeUntil = session.nowSeconds + 12;
      vehicle.botForwardEscapeUntil = session.nowSeconds + STUCK_FORWARD_SECONDS;
    } else if (Math.abs(vehicle.speed()) < .5 && vehicle.engineOrder() > ENGINE_STOP && !blockedHere
        && session.nowSeconds >= vehicle.botForwardEscapeUntil
        && navigationService.isShipBlocked(vehicle, vehicle.position().add(forward), vehicle.heading(), worldMap)) {
      vehicle.botEscapeHeading = stuckEscapeHeading(vehicle, navigationService, worldMap);
      vehicle.botStuckReverse = true;
      vehicle.botReverseUntil = session.nowSeconds + STUCK_REVERSE_SECONDS;
      return new BotCommand(ENGINE_ASTERN, -rudderTowardHeading(vehicle, vehicle.botEscapeHeading));
    }

    if (session.nowSeconds < vehicle.botReverseUntil && !blockedHere && !blockedNear) {
      vehicle.botReverseUntil = 0;
      vehicle.botEscapeUntil = session.nowSeconds + 4;
    }

    if (session.nowSeconds < vehicle.botForwardEscapeUntil) {
      return new BotCommand(
          ENGINE_ONE_THIRD, rudderTowardHeading(vehicle, vehicle.botEscapeHeading));
    }
    // A failed reverse is a new situation: discard the old heading and plan farther once.
    if ((session.nowSeconds < vehicle.botReverseUntil || vehicle.speed() < -.5)
        && navigationService.isShipMovementBlocked(vehicle, vehicle.position(), vehicle.heading(), -1, worldMap)) {
      vehicle.botReverseUntil = 0;
      vehicle.botEscapeHeading =
          chooseSafeEscapeHeading(vehicle, navigationService, worldMap, true);
      vehicle.botEscapeUntil = session.nowSeconds + 12;
      vehicle.botForwardEscapeUntil = session.nowSeconds + 6;
      return new BotCommand(
          ENGINE_ONE_THIRD, rudderTowardHeading(vehicle, vehicle.botEscapeHeading));
    }

    // Collision rollback leaves the current position clear even when the next step is blocked.
    // Back away before attempting the turn, and finish that manoeuvre before chasing again.
    if ((session.nowSeconds < vehicle.botReverseUntil
            || (blockedNear && Math.abs(vehicle.speed()) < .5))
        && !navigationService.isShipMovementBlocked(vehicle, vehicle.position(), vehicle.heading(), -1, worldMap)) {
      double safeHeading = retainedEscapeHeading(vehicle, navigationService, worldMap);
      if (session.nowSeconds >= vehicle.botReverseUntil)
        vehicle.botReverseUntil = session.nowSeconds + 2;
      return new BotCommand(ENGINE_ASTERN, -rudderTowardHeading(vehicle, safeHeading));
    }

    if (blockedHere) {
      boolean forwardClear =
          !navigationService.isShipMovementBlocked(vehicle, vehicle.position(), vehicle.heading(), EngineOrders.speedFor(ENGINE_SLOW), worldMap);
      boolean asternClear =
          !navigationService.isShipMovementBlocked(vehicle, vehicle.position(),
              vehicle.heading(),
              EngineOrders.speedFor(ENGINE_FULL_ASTERN),
              worldMap);
      if (vehicle.speed() >= 0 && forwardClear) {
        return new BotCommand(ENGINE_SLOW, 0);
      }
      if (asternClear) {
        double safeHeading = retainedEscapeHeading(vehicle, navigationService, worldMap);
        if (session.nowSeconds >= vehicle.botReverseUntil)
          vehicle.botReverseUntil = session.nowSeconds + 2;
        return new BotCommand(ENGINE_ASTERN, -rudderTowardHeading(vehicle, safeHeading));
      }
      if (forwardClear) {
        return new BotCommand(ENGINE_SLOW, 0);
      }
      double safeHeading = retainedEscapeHeading(vehicle, navigationService, worldMap);
      return new BotCommand(ENGINE_SLOW, rudderTowardHeading(vehicle, safeHeading));
    }

    if (blockedAhead) {
      double safeHeading = retainedEscapeHeading(vehicle, navigationService, worldMap);
      int rudder = rudderTowardHeading(vehicle, safeHeading);
      return new BotCommand(ENGINE_ONE_THIRD, rudder);
    }

    if (session.nowSeconds < vehicle.botEscapeUntil) {
      return new BotCommand(
          ENGINE_ONE_THIRD, rudderTowardHeading(vehicle, vehicle.botEscapeHeading));
    }

    return null;
  }

  static final double STUCK_REVERSE_SECONDS = 5, STUCK_FORWARD_SECONDS = 6, STUCK_TURN = Math.PI / 3, STUCK_SIDE_PROBE = 2;

  /**
   * Away from the side the land lies on: the hull moved a little to each side shows where it touches.
   * If both or neither side touch, the planned escape decides.
   */
  private double stuckEscapeHeading(SurfaceVehicle vehicle, NavigationService navigationService, WorldMap worldMap) {
    double port = MathSupport.normalizeAngle(vehicle.heading() - STUCK_TURN);
    double starboard = MathSupport.normalizeAngle(vehicle.heading() + STUCK_TURN);
    Vector2 side = Vector2.fromHeading(vehicle.heading() + Math.PI / 2).scale(STUCK_SIDE_PROBE);
    boolean landToStarboard = navigationService.isShipBlocked(vehicle, vehicle.position().add(side), vehicle.heading(), worldMap);
    boolean landToPort = navigationService.isShipBlocked(vehicle, vehicle.position().subtract(side), vehicle.heading(), worldMap);
    if (landToStarboard != landToPort) return landToStarboard ? port : starboard;
    double planned = chooseSafeEscapeHeading(vehicle, navigationService, worldMap, true);
    return MathSupport.normalizeAngle(planned - vehicle.heading()) < 0 ? port : starboard;
  }

  private double retainedEscapeHeading(
      SurfaceVehicle vehicle, NavigationService navigationService, WorldMap worldMap) {
    if (session.nowSeconds >= vehicle.botEscapeUntil) {
      vehicle.botEscapeHeading = chooseSafeEscapeHeading(vehicle, navigationService, worldMap);
      vehicle.botEscapeUntil = session.nowSeconds + 12;
    }
    return vehicle.botEscapeHeading;
  }

  private double chooseSafeEscapeHeading(
      SurfaceVehicle vehicle, NavigationService navigationService, WorldMap worldMap) {
    return chooseSafeEscapeHeading(vehicle, navigationService, worldMap, false);
  }

  private double chooseSafeEscapeHeading(
      SurfaceVehicle vehicle,
      NavigationService navigationService,
      WorldMap worldMap,
      boolean farther) {
    double bestHeading = MathSupport.normalizeAngle(vehicle.heading() + Math.PI);
    double bestScore = Double.NEGATIVE_INFINITY;
    for (int step = -12; step <= 12; step += 1) {
      double offset = step * (Math.PI / 12.0);
      double heading = MathSupport.normalizeAngle(vehicle.heading() + offset);
      double score = escapeCourseScore(vehicle, heading, navigationService, worldMap, farther);
      if (score > bestScore) {
        bestScore = score;
        bestHeading = heading;
      }
    }
    return bestHeading;
  }

  private double escapeCourseScore(
      SurfaceVehicle vehicle,
      double heading,
      NavigationService navigationService,
      WorldMap worldMap,
      boolean farther) {
    double score = 0;
    Vector2 forward = Vector2.fromHeading(heading);
    double[] distances =
        farther
            ? new double[] {4, 8, 12, 18, 34, 58, 88, 128, 170, 240, 320, BotNavigation.ROUTE_RANGE}
            : new double[] {4, 8, 12, 18, 34, 58, 88, 128, 170};
    for (int index = 0; index < distances.length; index += 1) {
      Vector2 sample = vehicle.position().add(forward.scale(distances[index]));
      if (navigationService.isShipBlocked(vehicle, sample, heading, worldMap)) {
        // A clear point beyond an obstruction is not a reachable escape route.
        return -5000 + index * 250;
      }
      score += distances[index] * (1.0 + index * 0.18);
    }

    double turn = Math.abs(MathSupport.normalizeAngle(heading - vehicle.heading()));
    score -= turn * 18;
    if (turn > Math.PI * 0.82) {
      score -= 35;
    }
    score += Math.sin(session.stablePhase(vehicle.id()) + heading * 1.7) * 2.5;
    return score;
  }

  private int rudderTowardHeading(SurfaceVehicle vehicle, double heading) {
    return BotHelm.rudder(vehicle.heading(), vehicle.turnVelocity(), 1, heading);
  }

  private void applyBotCommand(
      SurfaceVehicle vehicle,
      int engineOrder,
      int rudder,
      NavigationService navigationService,
      WorldMap worldMap) {
    if (pendingCourses != null) {
      pendingCourses.add(new BotCourseRequest(vehicle, engineOrder, rudder));
    } else {
      courseCommand(vehicle, engineOrder, rudder, navigationService, worldMap).apply(vehicle);
    }
  }

  private BotCommand courseCommand(
      SurfaceVehicle vehicle,
      int engineOrder,
      int rudder,
      NavigationService navigationService,
      WorldMap worldMap) {
    if (EngineOrders.speedFor(engineOrder) <= 0) {
      return new BotCommand(engineOrder, rudder);
    }

    int cruisingEngineOrder = Math.max(engineOrder, ENGINE_HALF);
    double plannedHeading = plannedBotCourseHeading(vehicle, rudder);
    if (isBotCourseSafe(vehicle, plannedHeading, navigationService, worldMap)) {
      return new BotCommand(cruisingEngineOrder, rudder);
    }

    double escapeHeading = retainedEscapeHeading(vehicle, navigationService, worldMap);
    return new BotCommand(
        Math.min(engineOrder, ENGINE_SLOW), rudderTowardHeading(vehicle, escapeHeading));
  }

  private double plannedBotCourseHeading(SurfaceVehicle vehicle, int rudder) {
    double turn = MathSupport.clamp(rudder / 35.0, -1, 1);
    return MathSupport.normalizeAngle(vehicle.heading() + turn * 0.48);
  }

  private boolean isBotCourseSafe(
      SurfaceVehicle vehicle,
      double heading,
      NavigationService navigationService,
      WorldMap worldMap) {
    Vector2 forward = Vector2.fromHeading(heading);
    double[] distances = {28, 55, 92, 138};
    for (double distance : distances) {
      Vector2 sample = vehicle.position().add(forward.scale(distance));
      if (navigationService.isShipBlocked(vehicle, sample, heading, worldMap)) {
        return false;
      }
    }
    return true;
  }

  private Optional<Torpedo> visibleIncomingTorpedo(SurfaceVehicle vehicle) {
    return session.torpedoes.stream()
        .filter(torpedo -> "running".equals(torpedo.state()))
        .filter(torpedo -> botCanSeeIncomingTorpedo(vehicle, torpedo))
        .min(
            (left, right) ->
                Double.compare(
                    vehicle.position().distanceTo(left.position()),
                    vehicle.position().distanceTo(right.position())));
  }

  private boolean botCanSeeIncomingTorpedo(SurfaceVehicle vehicle, Torpedo torpedo) {
    if (!session.torpedoCanDamageShip(torpedo, vehicle)) return false;
    Vector2 lookoutPosition =
        vehicle
            .position()
            .add(Vector2.fromHeading(vehicle.heading()).scale(BOT_TORPEDO_LOOKOUT_FORWARD_OFFSET));
    if (lookoutPosition.distanceTo(torpedo.position()) > BOT_TORPEDO_EVADE_RANGE) {
      return false;
    }

    double bearingFromLookout =
        MathSupport.normalizeAngle(
            session.angleTo(torpedo.position(), lookoutPosition) - vehicle.heading());
    if (Math.abs(bearingFromLookout) > BOT_TORPEDO_LOOKOUT_ARC) {
      return false;
    }

    double incomingAngle =
        session.angularDistance(
            session.angleTo(vehicle.position(), torpedo.position()), torpedo.heading());
    if (incomingAngle > BOT_TORPEDO_INCOMING_ARC) {
      return false;
    }

    return torpedoTrackDistanceToShip(torpedo, vehicle.position()) <= BOT_TORPEDO_THREAT_CORRIDOR;
  }

  private double torpedoTrackDistanceToShip(Torpedo torpedo, Vector2 shipPosition) {
    Vector2 forward = Vector2.fromHeading(torpedo.heading());
    Vector2 toShip = shipPosition.subtract(torpedo.position());
    double alongTrack = toShip.x() * forward.x() + toShip.z() * forward.z();
    if (alongTrack < 0) {
      return Double.POSITIVE_INFINITY;
    }
    Vector2 closestPoint = torpedo.position().add(forward.scale(alongTrack));
    return closestPoint.distanceTo(shipPosition);
  }

  private void evadeTorpedo(
      SurfaceVehicle vehicle,
      Torpedo torpedo,
      NavigationService navigationService,
      WorldMap worldMap) {
    double side = session.relativeBearing(vehicle, torpedo.position()) >= 0 ? -1 : 1;
    int rudder = (int) (side * 35);
    applyBotCommand(vehicle, ENGINE_FULL, rudder, navigationService, worldMap);
  }

  private void fireBotWeapons(SurfaceVehicle vehicle, Vehicle target, BotTorpedoAim aim) {
    BotCombatConfig config = session.botCombatConfig(vehicle);
    double distance = vehicle.position().distanceTo(target.position());
    if (aim == null) return;
    double targetBearing = MathSupport.normalizeAngle(aim.heading() - vehicle.heading());
    boolean closeInFront =
        distance <= config.closeFireRange() && Math.abs(targetBearing) <= config.closeFireArc();
    boolean aimedShot =
        distance >= config.fireMinRange()
            && distance <= config.fireMaxRange()
            && Math.abs(targetBearing) <= config.fireArc();
    if (!SCOUT_PLANE_EXPERIMENT_PEACEFUL_BOTS
        && session.botMayTorpedo(vehicle, target)
        && (closeInFront || aimedShot)) {
      session.fireTorpedoAtTarget(
          vehicle,
          target,
          config.torpedoCooldownMin() + Math.abs(Math.sin(session.stablePhase(vehicle.id()))) * config.torpedoCooldownVariation(),
          0);
    }
  }
}
