package de.kuestenkrieg.game;

import java.util.List;

/**
 * The bot destroyer escorts one of its fleet's freighters. It screens ahead of it on long straight
 * legs, from one bow quarter to the other, so a human can still lay a gun or a torpedo on it.
 * An enemy close to the freighter draws it off; once that enemy is gone or has left the escort
 * range, it returns to its freighter. Without freighters (duel maps) it keeps the usual behaviour.
 */
final class DestroyerEscort {
  /** How far ahead of the freighter the screen runs, and how far out to each side. */
  static final double SCREEN_AHEAD = 380;
  static final double SCREEN_SIDE = 340;
  /** Within this distance of a screen point, the destroyer starts the leg to the other side. */
  static final double LEG_TURN_DISTANCE = 70;
  /** A leg end is reset when the freighter's general course has turned this far since it was set. */
  static final double LEG_COURSE_CHANGE = Math.toRadians(35);
  /** A leg end astern and closer than this has been run past (it came out slightly to one side). */
  static final double PASSED_DISTANCE = 200;
  /** The destroyer's speed at full ahead, for the meeting point. */
  static final double ESCORT_SPEED = 12;

  /** The freighter's general course: towards the point of its lane this far ahead, not its heading on a short leg. */
  static final double COURSE_LOOKAHEAD = 700;
  /** A fight goes on this far beyond cannon range once begun. */
  static final double ENGAGE_MARGIN = 300;
  /** Share of cannon range: beyond CLOSE_IN_FROM it closes in on an enemy, until within CLOSE_IN_UNTIL. */
  static final double CLOSE_IN_FROM = 1.0, CLOSE_IN_UNTIL = .85;
  /** A fight begun lasts at least this long while the enemy stays within reach. */
  static final double ENGAGE_SECONDS = 25;
  /** A torpedo carrier this close to the destroyer draws its fire away from any other target. */
  static final double CLOSE_THREAT = 450;

  /** Farther than this from its freighter, the destroyer runs to join it on its lane first. */
  static final double JOIN_DISTANCE = 1100;
  static final double LEAVE_SCREEN_DISTANCE = 1600;

  private DestroyerEscort() {}

  /** The first point of the freighter's lane that the destroyer reaches before the freighter does. */
  static Vector2 joinPoint(Vehicle ship, Freighter freighter) {
    List<Vector2> lane = freighter.lane;
    double speed = Math.max(1, freighter.speed());
    double along = 0;
    Vector2 previous = freighter.position();
    for (int i = Math.max(0, freighter.laneIndex); i < lane.size(); i++) {
      Vector2 point = lane.get(i);
      along += previous.distanceTo(point);
      previous = point;
      if (ship.position().distanceTo(point) / ESCORT_SPEED <= along / speed) return point;
    }
    return lane.isEmpty() ? freighter.position() : lane.get(lane.size() - 1);
  }

  /** Ships that can put a torpedo into the destroyer or its freighter: torpedo boats and submarines. */
  static boolean carriesTorpedoes(Vehicle vehicle) {
    return vehicle instanceof TorpedoBoat || vehicle.isSubmarine();
  }

  /**
   * The destroyer keeps the enemy it fights while it is in sight and within reach of its guns, instead of
   * taking whichever target the torpedo-boat rules prefer this second. Only a torpedo carrier closing in
   * takes over from a target that is not one itself. A submarine hunt keeps its own choice.
   */
  static Vehicle keptTarget(Destroyer ship, BotTargetSituation situation, Vehicle chosen) {
    if (situation.lastSubmarineCourse() != null && situation.lastSubmarineCourse().until() > situation.timeSeconds())
      return chosen;
    double reach = situation.config().destroyerBot().cannonRange() + ENGAGE_MARGIN;
    Vehicle current = situation.currentTarget();
    boolean kept = current != null && current != chosen && current.lifeId() == ship.botNavigation.targetLife
        && "active".equals(current.state()) && situation.candidates().contains(current)
        && ship.position().distanceTo(current.position()) <= reach;
    Vehicle threat = null;
    double nearest = CLOSE_THREAT;
    for (Vehicle candidate : situation.candidates()) {
      if (!carriesTorpedoes(candidate) || !candidate.isOnSurface() && !(candidate.isSubmarine() && BotDestroyerGunnery.periscopeSighted(ship, candidate)))
        continue;
      double distance = ship.position().distanceTo(candidate.position());
      if (distance < nearest) { nearest = distance; threat = candidate; }
    }
    if (kept) {
      boolean currentThreat = carriesTorpedoes(current) && ship.position().distanceTo(current.position()) <= CLOSE_THREAT;
      return threat != null && !currentThreat ? threat : current;
    }
    if (threat != null && (chosen == null || !carriesTorpedoes(chosen)
        || ship.position().distanceTo(chosen.position()) > CLOSE_THREAT)) return threat;
    return chosen;
  }

  /** The freighter's general course over the next part of its lane. */
  static double course(Freighter freighter) {
    List<Vector2> lane = freighter.lane;
    for (int i = Math.max(0, freighter.laneIndex); i < lane.size(); i++)
      if (lane.get(i).distanceTo(freighter.position()) >= COURSE_LOOKAHEAD)
        return Math.atan2(lane.get(i).x() - freighter.position().x(), lane.get(i).z() - freighter.position().z());
    if (!lane.isEmpty()) {
      Vector2 end = lane.get(lane.size() - 1);
      if (end.distanceTo(freighter.position()) > 50)
        return Math.atan2(end.x() - freighter.position().x(), end.z() - freighter.position().z());
    }
    return freighter.heading();
  }

  /** The freighter the destroyer guards: kept while afloat, otherwise the nearest of its fleet. */
  static Freighter freighter(Destroyer ship, GameSession session) {
    List<Freighter> own = session.activeFreighters(ship.teamId());
    if (own.isEmpty()) {
      ship.escortFreighterId = null;
      return null;
    }
    for (Freighter freighter : own)
      if (freighter.id().equals(ship.escortFreighterId)) return freighter;
    // The freighter it reaches soonest: one coming towards it beats a nearer one running away. With several
    // destroyers in the colour, a freighter already under escort counts only once the others are covered.
    java.util.Set<String> taken = new java.util.HashSet<>();
    for (Vehicle v : session.calculationShips())
      if (v != ship && v instanceof Destroyer other && other.isBotControlled() && "active".equals(other.state())
          && other.teamId().equals(ship.teamId()) && other.escortFreighterId != null) taken.add(other.escortFreighterId);
    boolean allTaken = own.stream().allMatch(f -> taken.contains(f.id()));
    Freighter nearest = null;
    double best = Double.POSITIVE_INFINITY;
    for (Freighter freighter : own) {
      if (!allTaken && taken.contains(freighter.id())) continue;
      double time = reachSeconds(ship, freighter);
      if (time < best) {
        best = time;
        nearest = freighter;
      }
    }
    ship.escortFreighterId = nearest.id();
    ship.escortWaypoint = null;
    return nearest;
  }

  static double reachSeconds(Vehicle ship, Freighter freighter) {
    Vector2 toShip = ship.position().subtract(freighter.position());
    double distance = Math.hypot(toShip.x(), toShip.z());
    if (distance < 1e-6) return 0;
    Vector2 forward = Vector2.fromHeading(freighter.heading());
    double towards = Math.max(0, freighter.speed()) * (toShip.x() * forward.x() + toShip.z() * forward.z()) / distance;
    double closing = Math.max(1, Math.abs(ship.speed()) + towards);
    return distance / Math.max(closing, 1);
  }

  /** Whether an enemy is close enough to the guarded freighter to be worth leaving the screen for. */
  static boolean threatens(Freighter freighter, Vehicle enemy, double leash) {
    return freighter.position().distanceTo(enemy.position()) <= leash;
  }

  /**
   * The end of the current screen leg: a fixed point in the sea where the destroyer meets the
   * freighter's bow quarter, so it sails a straight line there. Reached or run past, the next leg
   * crosses to the other bow; when the freighter turns and the meeting point moves far, it is reset.
   */
  static Vector2 screenPoint(Destroyer ship, Freighter freighter, WorldMap world) {
    Vector2 leg = ship.escortWaypoint;
    double course = course(freighter);
    boolean reached = leg != null && (ship.position().distanceTo(leg) < LEG_TURN_DISTANCE
        || ship.position().distanceTo(leg) < PASSED_DISTANCE && behind(ship, leg));
    // A leg end, once set, stays put until it is reached or the freighter has really changed course:
    // the meeting point itself wanders with every small change of the freighter's speed and heading.
    boolean turned = leg != null && Math.abs(MathSupport.normalizeAngle(course - ship.escortLegCourse)) > LEG_COURSE_CHANGE;
    if (leg != null && !reached && !turned) return leg;
    if (reached) ship.escortSide = -ship.escortSide;
    Vector2 meeting = meetingPoint(ship, freighter, point(freighter, ship.escortSide));
    if (clearOf(meeting, world) == null) {
      // That bow quarter lies over land (a lane along the coast): screen the seaward side only.
      ship.escortSide = -ship.escortSide;
      meeting = meetingPoint(ship, freighter, point(freighter, ship.escortSide));
      if (clearOf(meeting, world) == null)
        meeting = meetingPoint(ship, freighter, freighter.position().add(Vector2.fromHeading(course).scale(SCREEN_AHEAD)));
    }
    ship.escortWaypoint = meeting;
    ship.escortLegCourse = course;
    return meeting;
  }

  private static Vector2 clearOf(Vector2 point, WorldMap world) {
    return world == null || !LandGeometry.isBlocked(point, world) ? point : null;
  }

  /** The leg end lies astern of the destroyer: it has run past it. */
  private static boolean behind(Vehicle ship, Vector2 point) {
    Vector2 forward = Vector2.fromHeading(ship.heading());
    Vector2 offset = point.subtract(ship.position());
    return offset.x() * forward.x() + offset.z() * forward.z() < 0;
  }

  /** Where a point moving with the freighter is met at the destroyer's full speed. */
  static Vector2 meetingPoint(Vehicle ship, Freighter freighter, Vector2 point) {
    Vector2 velocity = Vector2.fromHeading(course(freighter)).scale(Math.max(0, freighter.speed()));
    Vector2 relative = point.subtract(ship.position());
    double speed = ESCORT_SPEED;
    double a = velocity.x() * velocity.x() + velocity.z() * velocity.z() - speed * speed;
    double b = 2 * (relative.x() * velocity.x() + relative.z() * velocity.z());
    double c = relative.x() * relative.x() + relative.z() * relative.z();
    double time = Math.sqrt(c) / speed;
    double discriminant = b * b - 4 * a * c;
    if (a < 0 && discriminant >= 0) time = (-b - Math.sqrt(discriminant)) / (2 * a);
    return point.add(velocity.scale(Math.max(0, time)));
  }

  private static Vector2 point(Freighter freighter, int side) {
    double course = course(freighter);
    Vector2 forward = Vector2.fromHeading(course);
    Vector2 starboard = Vector2.fromHeading(course + Math.PI / 2);
    return freighter.position().add(forward.scale(SCREEN_AHEAD)).add(starboard.scale(side * SCREEN_SIDE));
  }

  static BotGoal goal(Destroyer ship, Freighter freighter, WorldMap world) {
    // Once on the screen it keeps to it a good way further out, so it does not switch back and forth.
    if (ship.position().distanceTo(freighter.position()) > (ship.escortWaypoint == null ? JOIN_DISTANCE : LEAVE_SCREEN_DISTANCE)) {
      // Still far off: run for the point of the freighter's lane it reaches first, not for a meeting
      // point projected kilometres ahead over land or off the map.
      ship.escortWaypoint = null;
      Vector2 join = joinPoint(ship, freighter);
      return new BotGoal(BotGoal.Kind.PATROL, null, -1, join.x(), join.z());
    }
    Vector2 point = screenPoint(ship, freighter, world);
    return new BotGoal(BotGoal.Kind.PATROL, null, -1, point.x(), point.z());
  }
}
