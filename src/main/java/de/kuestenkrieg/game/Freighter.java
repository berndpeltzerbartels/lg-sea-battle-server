package de.kuestenkrieg.game;

import java.util.List;

/**
 * An unarmed supply freighter of a fleet. It is moved by the server along fixed sea lanes
 * (FreighterTraffic), never by the bot logic and never by a player: its controller is "scenario".
 * One torpedo sinks it. Cannon hits in the hull make it list toward the hit side and settle by
 * the bow or the stern; too many of them sink it as well.
 */
public final class Freighter extends SurfaceVehicle {
  public static final String TYPE = "freighter";
  /** Each cannon hit in the hull. */
  static final double HEEL_PER_HIT_DEGREES = 4;
  static final double TRIM_PER_HIT_DEGREES = 1.5;
  /** At this list, or after this many hull hits, the freighter goes down. */
  static final double SINKING_HEEL_DEGREES = 20;
  static final int SINKING_HULL_HITS = 6;

  private double heelDegrees, trimDegrees;
  private int hullHits;

  /** Sea lane state, owned by FreighterTraffic. */
  List<Vector2> lane = List.of();
  int laneIndex;
  double laneOffset;
  int cruiseOrder = GameRules.ENGINE_HALF;
  double underFireUntil;
  /** Getting free after running onto the coast: where and when it last made headway, and the back-off. */
  Vector2 progressPosition;
  double progressTime;
  double backOffUntil = Double.NEGATIVE_INFINITY;
  int backOffRudder;
  int backOffs;

  /** A freighter never runs the bot logic: "bot" (e.g. from a scenario script) becomes its lane steering. */
  public Freighter(String id, String team, Vector2 position, double heading, String controller) {
    super(id, team, position, heading, "bot".equals(controller) ? "scenario" : controller);
  }

  @Override
  public String vehicleType() {
    return TYPE;
  }

  @Override
  protected int maxRudderDegrees() {
    return 30;
  }

  /** A slow merchant ship: about 6 knots cruising, 9 at most. */
  @Override
  protected double maxSpeed() {
    return 9;
  }

  @Override
  protected double maxReverseSpeed() {
    return 3;
  }

  @Override
  protected double speedResponse(boolean accelerating) {
    return accelerating ? .09 : .1;
  }

  @Override
  protected double turnResponse() {
    return .6;
  }

  @Override
  protected double turnRateFactor() {
    return .5;
  }

  /** Positive: listing to starboard. */
  double heelDegrees() {
    return heelDegrees;
  }

  /** Positive: down by the bow. */
  double trimDegrees() {
    return trimDegrees;
  }

  int hullHits() {
    return hullHits;
  }

  /**
   * A cannon shell in the hull at this point (model units: forward along the keel, right to
   * starboard). Returns true when the freighter now goes down.
   */
  boolean takeHullHit(double forward, double right) {
    hullHits += 1;
    heelDegrees += Math.signum(right == 0 ? 1 : right) * HEEL_PER_HIT_DEGREES;
    HullProfile hull = HullProfile.FREIGHTER;
    double middle = (hull.bowZ() + hull.sternZ()) * .5;
    // Hits near the middle barely change the trim; at the ends they settle it by bow or stern.
    double along = MathSupport.clamp((forward - middle) / (hull.length() * .5), -1, 1);
    trimDegrees += along * TRIM_PER_HIT_DEGREES * 2;
    return Math.abs(heelDegrees) >= SINKING_HEEL_DEGREES || hullHits >= SINKING_HULL_HITS;
  }

  void copyTilt(Freighter other) {
    heelDegrees = other.heelDegrees;
    trimDegrees = other.trimDegrees;
    hullHits = other.hullHits;
  }

  @Override
  protected java.util.List<Double> hullTiltValue() {
    return List.of(MathSupport.round(heelDegrees), MathSupport.round(trimDegrees));
  }

  @Override
  protected void resetSubtypeForRespawn() {
    super.resetSubtypeForRespawn();
    heelDegrees = 0;
    trimDegrees = 0;
    hullHits = 0;
    lane = List.of();
    laneIndex = 0;
    underFireUntil = 0;
    progressPosition = null;
    backOffUntil = Double.NEGATIVE_INFINITY;
    backOffs = 0;
  }
}
