package de.kuestenkrieg.game;

/** Shared simulation constants; policies live in the replaceable bot implementations. */
final class GameRules {
  private GameRules() {}

  static final double TORPEDO_BOAT_MODEL_SCALE = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
  static final double SCOUT_PLANE_MODEL_SCALE = SeaBattleGameConfig.SCOUT_PLANE_SCALE;
  static final double TORPEDO_BROAD_PHASE_RADIUS = 6.2;
  static final double TORPEDO_HULL_MARGIN = 0.28;
  static final double TORPEDO_SWEEP_STEP = 1.15;
  static final double BOMB_HIT_RADIUS = 6.6;
  static final double BOMB_HULL_MARGIN = 1.35;
  static final int BOMBS_PER_DROP = 12;
  static final double BOMB_RELEASE_INTERVAL_SECONDS = 0.12;
  static final double BOT_SCOUT_PLANE_BOMB_COOLDOWN_SECONDS = 4.5;
  static final double BOT_SCOUT_PLANE_TORPEDO_COOLDOWN_SECONDS = 12.0;
  static final double BOT_SCOUT_PLANE_ATTACK_RANGE = 620.0;
  static final double BOT_SCOUT_PLANE_BOMB_MIN_RANGE = 35.0;
  static final double BOT_SCOUT_PLANE_BOMB_RANGE = 245.0;
  static final double BOT_SCOUT_PLANE_BOMB_FORWARD_TOLERANCE = 24.0;
  static final double BOT_SCOUT_PLANE_BOMB_LATERAL_TOLERANCE = 18.0;
  static final double BOT_SCOUT_PLANE_TORPEDO_MIN_RANGE = 115.0;
  static final double BOT_SCOUT_PLANE_TORPEDO_RELEASE_RANGE = 300.0;
  static final double BOT_SCOUT_PLANE_TORPEDO_APPROACH_RANGE = 560.0;
  static final double BOT_SCOUT_PLANE_ATTACK_ARC = Math.toRadians(32);
  static final double BOT_SCOUT_PLANE_TORPEDO_ARC = Math.toRadians(14);
  static final double BOT_SCOUT_PLANE_FLY_THROUGH_DISTANCE = 230.0;
  static final double BOT_SCOUT_PLANE_FLY_THROUGH_COMPLETE_DISTANCE = 30.0;
  static final double BOT_SCOUT_PLANE_FLY_THROUGH_SECONDS = 12.0;
  static final double SCOUT_PLANE_ALTITUDE_SCALE = SeaBattleGameConfig.SCOUT_PLANE_ALTITUDE_SCALE;
  static final double BOT_SCOUT_PLANE_CRUISE_Y = 170.0;
  static final double BOT_SCOUT_PLANE_TORPEDO_ATTACK_Y = 70.0;
  static final double BOT_SCOUT_PLANE_BOMB_ATTACK_Y = 110.0;
  static final double BOT_SCOUT_PLANE_TORPEDO_RELEASE_MAX_Y = 118.25;
  static final double BOT_SCOUT_PLANE_TERRAIN_CLEARANCE = 8.0 * SCOUT_PLANE_ALTITUDE_SCALE;
  static final double BOT_SCOUT_PLANE_TORPEDO_LEAD_SECONDS = 2.2;
  static final double BOT_SCOUT_PLANE_AIR_TORPEDO_RELEASE_OFFSET = 10.0;
  static final double BOT_SCOUT_PLANE_AIR_TORPEDO_RELEASE_Y_OFFSET = 1.6 * SCOUT_PLANE_MODEL_SCALE;
  static final double SHIP_TORPEDO_SPEED_SCALE = Math.sqrt(TORPEDO_BOAT_MODEL_SCALE);
  static final double TORPEDO_SPEED_ADJUSTMENT = 0.8;
  static final double SHIP_TORPEDO_BASE_SPEED =
      24.0 * SHIP_TORPEDO_SPEED_SCALE * TORPEDO_SPEED_ADJUSTMENT;
  static final double SHIP_TORPEDO_SPEED_GAIN =
      0.35 * SHIP_TORPEDO_SPEED_SCALE * TORPEDO_SPEED_ADJUSTMENT;
  static final double AIR_TORPEDO_SPEED_FACTOR = 0.75;
  static final double BOT_SCOUT_PLANE_AIR_TORPEDO_BASE_SPEED =
      SHIP_TORPEDO_BASE_SPEED * AIR_TORPEDO_SPEED_FACTOR;
  static final double BOT_SCOUT_PLANE_AIR_TORPEDO_SPEED_GAIN =
      SHIP_TORPEDO_SPEED_GAIN * AIR_TORPEDO_SPEED_FACTOR;
  static final double BOT_SCOUT_PLANE_POST_TORPEDO_BOMB_DELAY_SECONDS = 1.1;
  static final double PLAYER_SCOUT_PLANE_TORPEDO_COOLDOWN_SECONDS = 1.5;
  static final int BOT_SCOUT_PLANE_FORCE_HUMAN_SINGLE_TARGET_STREAK = 5;
  static final int BOT_SCOUT_PLANE_FORCE_HUMAN_TWO_TARGET_STREAK = 6;
  static final int BOT_SCOUT_PLANE_FORCE_HUMAN_MANY_TARGET_STREAK = 7;
  static final int BOT_SCOUT_PLANE_DESIRED_WITHOUT_HUMAN_TARGETS = 1;
  static final int BOT_SCOUT_PLANE_DESIRED_WITH_ONE_OR_TWO_HUMAN_TARGETS = 2;
  static final int BOT_SCOUT_PLANE_DESIRED_WITH_MANY_HUMAN_TARGETS = 3;
  static final String VEHICLE_TORPEDO_BOAT = "torpedo-boat";
  static final String VEHICLE_SCOUT_PLANE = "scout-plane";
  static final double BOT_SCOUT_PLANE_TARGET_RESERVATION_PENALTY = 280.0;
  static final double BOT_SCOUT_PLANE_TARGET_TIE_BREAKER = 16.0;
  static final double BOT_SCOUT_PLANE_TARGET_BEARING_PENALTY = 170.0;
  static final double BOT_SCOUT_PLANE_CLOSE_REALIGN_RANGE = 225.0;
  static final double BOT_SCOUT_PLANE_CLOSE_REALIGN_ARC = Math.toRadians(52);
  static final double BOT_SCOUT_PLANE_CLOSE_REALIGN_PENALTY = 260.0;
  static final double BOMB_DROP_FORWARD_OFFSET = 0.6;
  static final double BOMB_DROP_VERTICAL_OFFSET = 0.65;
  static final double BOMB_PATTERN_LATERAL_SPACING = 0.18;
  static final double BOMB_PATTERN_HEADING_JITTER = 0.008;
  static final double BOMB_PATTERN_SPEED_JITTER = 1.1;
  static final double BOMB_DROP_COOLDOWN_SECONDS = 2.8;
  static final double SCOUT_PLANE_MIN_BOMB_ALTITUDE = 3 * SCOUT_PLANE_ALTITUDE_SCALE;
  static final double SCOUT_PLANE_MAX_BOMB_ALTITUDE = 200 * SCOUT_PLANE_ALTITUDE_SCALE;
  static final double SCOUT_PLANE_MAX_BOMB_HORIZONTAL_SPEED = 42;
  static final double SCOUT_PLANE_MAX_BOMB_INITIAL_UP_SPEED = 20;
  static final double SCOUT_PLANE_MAX_BOMB_INITIAL_DOWN_SPEED = 34;
  static final double BOT_SCOUT_PLANE_STABLE_ATTACK_TURN_RATE = 0.035;
  static final double FLAK_FIRE_COOLDOWN_SECONDS = 0.059;
  static final double CANNON_FIRE_COOLDOWN_SECONDS = 1.0;
  static final double FLAK_HIT_VISIBILITY_SECONDS = 2.4;
  /** How long a fired shot stays in the snapshot's {@code weaponShots}: ten updates. */
  static final double WEAPON_SHOT_EVENT_SECONDS = 1.0;
  // A deep-set torpedo runs at the hull of a submarine at periscope depth (root -1.86, hull +.2).
  static final double TORPEDO_DEEP_RUN_Y = (-.26 - 1.6 + .2) * TORPEDO_BOAT_MODEL_SCALE;
  static final double AIRBORNE_TORPEDO_SWEEP_STEP = 1.0;
  static final double FLAK_SWEEP_STEP = 1.5;
  static final double CANNON_SWEEP_STEP = 0.45;
  static final double CANNON_HULL_MARGIN = 0.42;
  static final double CANNON_HULL_MIN_Y = -0.08;
  static final double CANNON_HULL_DECK_MARGIN = 0.14;
  static final double SCOUT_PLANE_FUSELAGE_HALF_WIDTH = 0.55;
  static final double SCOUT_PLANE_HALF_LENGTH = 3.5;
  static final double SCOUT_PLANE_WING_HALF_WIDTH = 4.15;
  static final double SCOUT_PLANE_WING_FORWARD_MIN = -0.45;
  static final double SCOUT_PLANE_WING_FORWARD_MAX = 0.95;
  static final double SCOUT_PLANE_TAIL_HALF_WIDTH = 1.45;
  static final double SCOUT_PLANE_TAIL_FORWARD_MIN = -2.85;
  static final double SCOUT_PLANE_TAIL_FORWARD_MAX = -2.1;
  static final double SCOUT_PLANE_VERTICAL_HALF_HEIGHT = 1.15;
  static final double SCOUT_PLANE_HIT_MARGIN = 1.1;
  static final double SCOUT_PLANE_VISUAL_BANK_PER_TURN_RATE = 2.35;
  static final double SCOUT_PLANE_MAX_VISUAL_BANK = 0.72;
  static final double FLAK_SHIP_HIT_MARGIN = 0.18;
  static final double TORPEDO_BOAT_MODEL_WATERLINE_Y = -0.2;
  static final double TORPEDO_BOAT_STERN_Z = -4.2;
  static final double TORPEDO_BOAT_BOW_Z = 3.68;
  static final double BOT_SHIP_TACTICAL_SCALE = TORPEDO_BOAT_MODEL_SCALE;
  static final double RAM_HIT_RADIUS = 4.8;
  static final double RAM_BOW_OFFSET = TORPEDO_BOAT_BOW_Z;
  static final double RAM_STERN_LENGTH = TORPEDO_BOAT_STERN_Z;
  static final double RAM_BOW_LENGTH = TORPEDO_BOAT_BOW_Z;
  static final double RAM_SIDE_FORWARD_MIN = -2.85;
  static final double RAM_SIDE_FORWARD_MAX = 2.95;
  static final double RAM_SIDE_MARGIN = 0.42;
  static final double RAM_SIDE_ANGLE_TOLERANCE = Math.toRadians(45);
  static final double RAM_GLANCING_COLLISION_ANGLE = Math.toRadians(40);
  static final double RAM_GLANCING_HEADING_IMPULSE = Math.toRadians(9);
  static final double RAM_DAMAGE_MIN_CLOSING_SPEED = 5.0;
  static final double SUBMARINE_RAM_DAMAGE_MIN_CLOSING_SPEED = 2.4;
  static final double RAM_COLLISION_BROAD_PHASE_RADIUS = 10.2 * TORPEDO_BOAT_MODEL_SCALE;
  static final double SUBMARINE_PERISCOPE_RAM_RADIUS = 0.36 * TORPEDO_BOAT_MODEL_SCALE;
  static final double SUBMERGED_SUBMARINE_RAM_RADIUS = 1.25 * TORPEDO_BOAT_MODEL_SCALE;
  static final double RAM_IMPACT_STOP_HOLD_SECONDS = 0.65;
  static final double RAM_SURFACE_KEEL_Y = (-.26 - .05) * TORPEDO_BOAT_MODEL_SCALE;
  static final double RAM_SUBMARINE_HULL_TOP = .62 * TORPEDO_BOAT_MODEL_SCALE;
  static final double BOT_FIRE_ARC = 0.16;
  static final double BOT_CLOSE_FIRE_ARC = 1.15;
  static final double BOT_FIRE_MIN_RANGE = 65 * BOT_SHIP_TACTICAL_SCALE;
  static final double BOT_FIRE_MAX_RANGE = 230 * BOT_SHIP_TACTICAL_SCALE;
  static final double BOT_CLOSE_FIRE_RANGE = 145 * BOT_SHIP_TACTICAL_SCALE;
  static final double BOT_CLOSE_MANEUVER_RANGE = 130;
  static final double BOT_APPROACH_SLOW_RANGE = 230;
  // Same range as the player's deeply submerged radar.
  static final double BOT_SUBMARINE_UNDERWATER_RANGE = 945 * 2.5 * 0.62 * 0.58;
  static final double BOT_SUBMARINE_ATTACK_CONTINUATION_SECONDS = 10;
  static final double BOT_RAM_RANGE = 34 * BOT_SHIP_TACTICAL_SCALE;
  static final double BOT_TORPEDO_EVADE_RANGE = 115 * BOT_SHIP_TACTICAL_SCALE;
  static final double BOT_TORPEDO_LOOKOUT_FORWARD_OFFSET = 4.5 * TORPEDO_BOAT_MODEL_SCALE;
  static final double BOT_TORPEDO_LOOKOUT_ARC = 0.38;
  static final double BOT_TORPEDO_INCOMING_ARC = 0.34;
  static final double BOT_TORPEDO_THREAT_CORRIDOR = 8.0 * TORPEDO_BOAT_MODEL_SCALE;
  static final double BOT_PERISCOPE_RAM_SHIP_LENGTH =
      (TORPEDO_BOAT_BOW_Z - TORPEDO_BOAT_STERN_Z) * TORPEDO_BOAT_MODEL_SCALE;
  static final double SUBMARINE_POINT_BLANK_TORPEDO_DANGER_RANGE =
      BOT_PERISCOPE_RAM_SHIP_LENGTH * 0.75;
  static final double BOT_PERISCOPE_AHEAD_FACTOR = .8;
  // Actual speeds at periscope depth: Slow, 1/3, Half, 2/3, 3/4 and Full.
  static final double[] PERISCOPE_SIGHT_SPEEDS = {
    .9 * 10 / 13.5, 2.93 * 10 / 13.5, 6.18 * 10 / 13.5, 10.4 * 10 / 13.5, 12 * 10 / 13.5, 10
  };
  static final double[] PERISCOPE_SIGHT_LENGTHS = {2, 4, 6, 8, 10, 12};
  static final double BOT_RADAR_INTERCEPT_RANGE = 360;
  static final double BOT_HUMAN_TARGET_PRIORITY_CLEARANCE = 320;
  static final int BOT_WATER_TARGET_PREFERRED_ATTACKERS = 2;
  static final double BOT_WATER_TARGET_ALTERNATIVE_DISTANCE_FACTOR = 1.3;
  static final double BOT_GLANCING_RAM_BACKOFF_SECONDS = .8;
  static final boolean SCOUT_PLANE_EXPERIMENT_PEACEFUL_BOTS = false;
  static final boolean TEMPORARILY_DISABLE_BOTS = false;
  static final double RESPAWN_DELAY_SECONDS = 8;
  static final double WRECK_VISIBILITY_SECONDS = 35;
  static final double RESPAWN_HUMAN_RADAR_MARGIN = 120;
  static final double RESPAWN_MIN_SHIP_DISTANCE = 170;
  // Human re-entry: cheap enemy clearance, not a guarantee against every incoming shot.
  static final double HUMAN_RESPAWN_ENEMY_CLEARANCE = 37.5 * BotNavigation.SHIP_LENGTH;
  static final double TORPEDO_IMPACT_VISIBILITY_SECONDS = 3.0;
  static final int ENGINE_FULL_ASTERN = 0;
  static final int ENGINE_ASTERN = 1;
  static final int ENGINE_STOP = 2;
  static final int ENGINE_SLOW = 3;
  static final int ENGINE_ONE_THIRD = 4;
  static final int ENGINE_HALF = 5;
  static final int ENGINE_TWO_THIRDS = 6;
  static final int ENGINE_FULL = 7;
  static final int ENGINE_FLANK = 8;
  static final int SCORE_ENEMY_SUNK = 1;
  static final int SCORE_FRIENDLY_SUNK = -2;
  static final int SCORE_PLAYER_SUNK = -3;
}
