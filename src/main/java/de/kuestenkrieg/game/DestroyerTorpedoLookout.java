package de.kuestenkrieg.game;

import static de.kuestenkrieg.game.GameRules.ENGINE_FULL;

import de.kuestenkrieg.webapp.gameconfig.DestroyerBotConfig;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * The lookouts of a bot destroyer. They watch all around, but only a torpedo wake within the sight
 * range is noticed, the bridge needs the reaction time to act on it, and not every sighting leads to
 * a manoeuvre. Then the destroyer combs the track: it turns parallel to it, bow or stern towards the
 * torpedo, whichever is the smaller turn, and returns to its long straight legs once it has passed.
 */
final class DestroyerTorpedoLookout {
  /** Half the destroyer hull (43.2 m) plus a margin: a track closer than this would hit. */
  static final double THREAT_CORRIDOR = 21.6 + 12;
  /** Degrees of heading error per degree of rudder while combing. */
  private static final double RUDDER_PER_DEGREE = 1.5;
  private static final int MAX_RUDDER = 35;

  private DestroyerTorpedoLookout() {}

  /** The nearest torpedo the destroyer reacts to now, or null. */
  static Torpedo threat(Destroyer ship, GameSession session, DestroyerBotConfig config) {
    Map<String, Double> sightings = ship.botNavigation.torpedoSightings;
    // Once the destroyer combs a track it keeps combing until that torpedo has passed: turning back the
    // moment the track no longer points at it would bring it straight back into the track.
    Torpedo combing = committed(ship, session, config);
    if (combing != null) return combing;
    Set<String> running = new HashSet<>();
    Torpedo nearest = null;
    double nearestDistance = Double.POSITIVE_INFINITY;
    for (Torpedo torpedo : session.torpedoes) {
      if (!"running".equals(torpedo.state())) continue;
      running.add(torpedo.id());
      if (!session.torpedoCanDamageShip(torpedo, ship)) continue;
      double distance = ship.position().distanceTo(torpedo.position());
      if (distance > config.torpedoSightRange()) continue;
      if (missDistance(ship, torpedo) > THREAT_CORRIDOR) continue;
      double firstSeen = sightings.computeIfAbsent(torpedo.id(), id -> session.nowSeconds);
      if (session.nowSeconds - firstSeen < config.torpedoReactionTime()) continue;
      if (!evades(torpedo, ship, config.torpedoEvadeProbability())) continue;
      if (distance < nearestDistance) {
        nearest = torpedo;
        nearestDistance = distance;
      }
    }
    sightings.keySet().retainAll(running);
    ship.combingTorpedoId = nearest == null ? null : nearest.id();
    return nearest;
  }

  private static Torpedo committed(Destroyer ship, GameSession session, DestroyerBotConfig config) {
    if (ship.combingTorpedoId == null) return null;
    for (Torpedo torpedo : session.torpedoes)
      if (torpedo.id().equals(ship.combingTorpedoId) && "running".equals(torpedo.state())
          && ship.position().distanceTo(torpedo.position()) <= config.torpedoSightRange() * 1.5
          && !passed(ship, torpedo)) return torpedo;
    ship.combingTorpedoId = null;
    return null;
  }

  /** The torpedo has run past the ship's beam, or is moving away from it. */
  static boolean passed(Vehicle ship, Torpedo torpedo) {
    Vector2 relative = torpedo.position().subtract(ship.position());
    Vector2 velocity = Vector2.fromHeading(torpedo.heading()).scale(torpedo.speed())
        .subtract(Vector2.fromHeading(ship.heading()).scale(ship.speed()));
    return relative.x() * velocity.x() + relative.z() * velocity.z() >= 0;
  }

  /**
   * Closest approach of the torpedo to the ship's centre if both hold course and speed;
   * infinite once the torpedo has passed.
   */
  static double missDistance(Vehicle ship, Torpedo torpedo) {
    Vector2 relative = torpedo.position().subtract(ship.position());
    Vector2 velocity = Vector2.fromHeading(torpedo.heading()).scale(torpedo.speed())
        .subtract(Vector2.fromHeading(ship.heading()).scale(ship.speed()));
    double speedSquared = velocity.x() * velocity.x() + velocity.z() * velocity.z();
    if (speedSquared < 1e-9) return Math.hypot(relative.x(), relative.z());
    double time = -(relative.x() * velocity.x() + relative.z() * velocity.z()) / speedSquared;
    if (time < 0) return Double.POSITIVE_INFINITY;
    Vector2 closest = relative.add(velocity.scale(time));
    return Math.hypot(closest.x(), closest.z());
  }

  /** Decided once per torpedo and ship, like the magnetic pistol: the same sighting never flickers. */
  static boolean evades(Torpedo torpedo, Vehicle ship, double probability) {
    return new SplittableRandom(31L * torpedo.id().hashCode() + ship.id().hashCode()).nextDouble() < probability;
  }

  /** Bow or stern towards the track, whichever needs the smaller turn. */
  static double combHeading(Vehicle ship, Torpedo torpedo) {
    double sternOn = MathSupport.normalizeAngle(torpedo.heading());
    double bowOn = MathSupport.normalizeAngle(torpedo.heading() + Math.PI);
    return Math.abs(MathSupport.normalizeAngle(sternOn - ship.heading()))
        <= Math.abs(MathSupport.normalizeAngle(bowOn - ship.heading())) ? sternOn : bowOn;
  }

  static int combRudder(Vehicle ship, Torpedo torpedo) {
    double error = Math.toDegrees(MathSupport.normalizeAngle(combHeading(ship, torpedo) - ship.heading()));
    return (int) Math.max(-MAX_RUDDER, Math.min(MAX_RUDDER, Math.round(error * RUDDER_PER_DEGREE)));
  }

  static int combEngineOrder() {
    return ENGINE_FULL;
  }
}
