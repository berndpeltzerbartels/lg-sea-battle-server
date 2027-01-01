package de.kuestenkrieg.game;

/** State shared by torpedo boats and submarines, never allocated for aircraft. */
public abstract sealed class SurfaceVehicle extends Vehicle permits TorpedoBoat, Submarine, Freighter {
  private double flakYaw = Math.PI, flakPitch;
  private double backoffUntil = Double.NEGATIVE_INFINITY;
  private Vehicle backoffContact;
  private long backoffContactLife;
  private Vector2 backoffStart;
  double botEscapeHeading, botEscapeUntil, botReverseUntil, botForwardEscapeUntil;
  /** Backing off a rock that stopped the bow: a fixed manoeuvre, not ended as soon as the bow is clear. */
  boolean botStuckReverse;

  public record SubmarineAttackCourse(
      String targetId, Vector2 position, double heading, double until) {}

  SubmarineAttackCourse botSubmarineAttackCourse;
  BotNavigation botNavigation;
  final BotAimError botAimError = new BotAimError();
  Vector2 motionStartPosition;
  double motionStartHeading;

  protected SurfaceVehicle(
      String id, String team, Vector2 position, double heading, String controller) {
    super(id, team, position, heading, controller);
    botNavigation = new BotNavigation(id);
    motionStartPosition = position;
    motionStartHeading = heading;
  }

  @Override
  protected void resetControllerState() {
    botNavigation = new BotNavigation(id());
    botSubmarineAttackCourse = null;
    botAimError.reset();
    clearImpactState();
  }

  @Override
  void flakAim(double yaw, double pitch) {
    flakYaw = MathSupport.normalizeAngle(yaw);
    flakPitch = pitch;
  }

  @Override
  protected double flakYawValue() {
    return flakYaw;
  }

  @Override
  protected double flakPitchValue() {
    return flakPitch;
  }

  protected void updateDepth(double seconds) {}

  /** How quickly speed follows the engine order, per second. */
  protected double speedResponse(boolean accelerating) {
    return accelerating ? .45 : .42;
  }

  /** How quickly the turn follows the rudder, per second. */
  protected double turnResponse() {
    return 2;
  }

  protected double turnRateFactor() {
    return 1;
  }

  @Override
  void update(double seconds, NavigationService navigation, WorldMap world) {
    if (!"active".equals(state)) return;
    motionStartPosition = position;
    motionStartHeading = heading;
    updateDepth(seconds);
    double wheel = wheelDegreesPerSecond() * seconds;
    if (wheel > 0)
      rudderDegrees += (int) Math.round(MathSupport.clamp(rudderOrder - rudderDegrees, -wheel, wheel));
    Vector2 previous = position;
    double previousSpeed = speed;
    double target = MathSupport.clamp(EngineOrders.speedFor(engineOrder), -maxReverseSpeed(), maxSpeed());
    if (isFullySubmerged()) target = MathSupport.clamp(target, -6, 6);
    speed +=
        (target - speed) * Math.min(1, seconds * speedResponse(Math.abs(target) > Math.abs(speed)));
    double targetTurn =
        (rudderDegrees / 35.0)
            * (speed >= 0 ? .24 : -.16)
            * MathSupport.clamp(Math.abs(speed) / 4.2, 0, 1)
            * turnRateFactor();
    turnVelocity += (targetTurn - turnVelocity) * Math.min(1, seconds * turnResponse());
    heading = MathSupport.normalizeAngle(heading + turnVelocity * seconds);
    position = position.add(Vector2.fromHeading(heading).scale(speed * seconds));
    boolean blocked = navigation.isShipBlocked(this, position, heading, world);
    if (blocked && navigation.isShipMovementBlocked(this, position, heading, speed, world)) {
      position = previous;
      speed = Math.min(0, previousSpeed * .15);
      turnVelocity *= .35;
      blocked = navigation.isShipBlocked(this, position, heading, world);
    }
    // A turn swings bow and stern sideways, also when reversing: never swing a clear end onto land.
    if (blocked && heading != motionStartHeading
        && !navigation.isShipBlocked(this, position, motionStartHeading, world)) {
      heading = motionStartHeading;
      turnVelocity = 0;
    }
  }

  @Override
  boolean canFire(double now) {
    return "active".equals(state) && now >= nextFireTime;
  }

  boolean hasGlancingRamBackoff(double now) {
    if (backoffContact == null) return false;
    if (!"active".equals(backoffContact.state())
        || backoffContact.lifeId() != backoffContactLife
        || position.distanceTo(backoffContact.position()) >= GameRules.RAM_COLLISION_BROAD_PHASE_RADIUS) {
      clearImpactState();
      return false;
    }
    return "active".equals(state) && now < backoffUntil && position.distanceTo(backoffStart) < 1.5;
  }

  @Override
  boolean applyGlancingRamBackoff(double now) {
    if (!hasGlancingRamBackoff(now)) return false;
    applyCommand(GameRules.ENGINE_ASTERN, backoffRudder());
    return true;
  }

  void cancelGlancingRamBackoff() {
    backoffUntil = Double.NEGATIVE_INFINITY;
    // Keep the contact latch: an obstructed stern must not start another attempt next tick.
  }

  @Override
  void backOffAfterGlancingRam(double now, double duration, Vehicle other) {
    if (!"active".equals(state)) return;
    if (backoffContact != null
        && "active".equals(backoffContact.state())
        && backoffContact.lifeId() == backoffContactLife
        && position.distanceTo(backoffContact.position()) < GameRules.RAM_COLLISION_BROAD_PHASE_RADIUS) return;
    backoffContact = other;
    backoffContactLife = other.lifeId();
    backoffStart = position;
    backoffUntil = now + duration;
    speed = Math.min(0, speed * .15);
    turnVelocity *= .25;
    // The next navigation round checks land and friendly traffic behind before reversing.
    engineOrder = GameRules.ENGINE_STOP;
    rudderDegrees = 0;
  }

  private int backoffRudder() {
    // Reverse rudder supports the normal port-side passing manoeuvre.
    return maxRudderDegrees();
  }

  @Override
  protected void clearImpactState() {
    backoffUntil = Double.NEGATIVE_INFINITY;
    backoffContact = null;
    backoffStart = null;
  }

  @Override
  protected void resetSubtypeForRespawn() {
    botEscapeUntil = 0;
    botReverseUntil = 0;
    botForwardEscapeUntil = 0;
    botStuckReverse = false;
    botSubmarineAttackCourse = null;
    botAimError.reset();
    botNavigation = new BotNavigation(id());
    motionStartPosition = position;
    motionStartHeading = heading;
    clearImpactState();
  }
}
