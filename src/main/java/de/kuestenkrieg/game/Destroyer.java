package de.kuestenkrieg.game;

import java.util.List;

/**
 * A larger crewed warship with the torpedo boat's handling and a longer hull (see
 * HullProfile.DESTROYER). Besides the forward flak and forward cannon (the torpedo boat's
 * "flak" and "cannon" stations) it carries three more guns, each its own crew station.
 */
public final class Destroyer extends TorpedoBoat {
  public static final String TYPE = "destroyer";
  /** Extra gun stations, in the order of {@link #extraGunAimsValue()}. */
  public static final List<String> EXTRA_GUNS = List.of("cannon-aft", "flak-aft", "cannon-mid");
  private final double[] extraAims = new double[EXTRA_GUNS.size() * 2];

  /** Bot escort (see DestroyerEscort): the guarded freighter and the bow quarter the screen runs to. */
  String escortFreighterId;
  int escortSide = 1;
  Vector2 escortWaypoint;
  /** The freighter's general course when the current screen leg was set. */
  double escortLegCourse;
  /** The enemy the bot destroyer is fighting, and until when that fight goes on at least. */
  String engagedTargetId;
  double engagedUntil = Double.NEGATIVE_INFINITY;
  /** Steering for the engaged enemy to bring it within gun range (see TorpedoBoatBotTargetSelection). */
  boolean closingIn;
  /** The torpedo whose track the bot destroyer is combing, until it has passed. */
  String combingTorpedoId;

  public Destroyer(String id, String team, Vector2 position, double heading, String controller) {
    super(id, team, position, heading, controller);
    // The crewed flak stands ahead of the bridge; facing aft it would point at the wheelhouse.
    flakAim(0, 0);
    for (String gun : EXTRA_GUNS) extraGunAim(gun, restYaw(gun), restPitch(gun));
  }

  @Override
  public String vehicleType() {
    return TYPE;
  }

  /** Heavier than a torpedo boat: the surfaced submarine's speeds (client: maxSubmarineForwardSpeed). */
  @Override
  protected double maxSpeed() {
    return 13.5;
  }

  @Override
  protected double maxReverseSpeed() {
    return 4;
  }

  /** Heavy ship, same values as the client's destroyerHandling: about three times more sluggish. */
  @Override
  protected double speedResponse(boolean accelerating) {
    return accelerating ? .15 : .14;
  }

  /** The bot's helmsman turns the wheel like a player holding the rudder key (client: 60 degrees/s). */
  @Override
  protected double wheelDegreesPerSecond() {
    return isBotControlled() ? BotHelm.Helmsman.RUDDER_RATE : 0;
  }

  @Override
  protected double turnResponse() {
    return .8;
  }

  @Override
  protected double turnRateFactor() {
    return .78;
  }

  /** Torpedo boats and destroyers: surface warships that take a crew. */
  public static boolean isCrewShipType(String vehicleType) {
    return "torpedo-boat".equals(vehicleType) || TYPE.equals(vehicleType);
  }

  /**
   * Where an idle gun points, never at the superstructure: the aft guns look astern, the forward
   * guns ahead, the mid cannon between the funnels abeam to starboard
   * (client: destroyerGunRestYaw).
   */
  public static double restYaw(String station) {
    if ("cannon-aft".equals(station) || "flak-aft".equals(station)) return Math.PI;
    return "cannon-mid".equals(station) ? Math.PI / 2 : 0;
  }

  /** The aft flak rests slightly raised, clear of the aft deckhouse; the other guns rest flat. */
  public static double restPitch(String station) {
    return "flak-aft".equals(station) ? 0.12 : 0;
  }

  void extraGunAim(String station, double yaw, double pitch) {
    int index = EXTRA_GUNS.indexOf(station);
    if (index < 0) throw new IllegalArgumentException("Unknown destroyer gun " + station);
    extraAims[index * 2] = MathSupport.normalizeAngle(yaw);
    extraAims[index * 2 + 1] = pitch;
  }

  /** Current yaw (relative to the bow) and pitch of a gun station. */
  double[] gunAim(String station) {
    if ("flak".equals(station)) return new double[] {flakYawValue(), flakPitchValue()};
    if ("cannon".equals(station)) return new double[] {cannonYawValue(), cannonPitchValue()};
    int index = EXTRA_GUNS.indexOf(station);
    if (index < 0) throw new IllegalArgumentException("Unknown destroyer gun " + station);
    return new double[] {extraAims[index * 2], extraAims[index * 2 + 1]};
  }

  /** Points a gun station; same as a gunner's aim report. */
  void aimGun(String station, double yaw, double pitch) {
    if ("flak".equals(station)) flakAim(yaw, pitch);
    else if ("cannon".equals(station)) cannonAim(yaw, pitch);
    else extraGunAim(station, yaw, pitch);
  }

  void copyExtraGunAims(Destroyer other) {
    System.arraycopy(other.extraAims, 0, extraAims, 0, extraAims.length);
  }

  /** Yaw and pitch of each extra gun, flat for the wire format. */
  @Override
  protected List<Double> extraGunAimsValue() {
    Double[] values = new Double[extraAims.length];
    for (int i = 0; i < values.length; i++) values[i] = MathSupport.round(extraAims[i]);
    return List.of(values);
  }
}
