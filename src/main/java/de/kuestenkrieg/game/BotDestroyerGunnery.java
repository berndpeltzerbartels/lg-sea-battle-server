package de.kuestenkrieg.game;

import static de.kuestenkrieg.game.GameRules.TORPEDO_BOAT_MODEL_SCALE;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import de.kuestenkrieg.webapp.gameconfig.DestroyerBotConfig;

/**
 * The bot destroyer's free guns: cannons at ships, flak at aircraft, each with lead and a small spread.
 * Guns a crew member stands at are left to that person. The muzzle positions follow the client model
 * roughly; the browser draws each shell from its own muzzle and blends onto the server path.
 */
final class BotDestroyerGunnery {
  /** Muzzle speeds of the client, in world units per second. */
  static final double FLAK_SPEED = 418 * TORPEDO_BOAT_MODEL_SCALE;
  static final double CANNON_SPEED = 1455 * TORPEDO_BOAT_MODEL_SCALE;
  private static final double FLAK_GRAVITY = 9.0;
  private static final double CANNON_GRAVITY = 9.8;
  private static final double MUZZLE_Y = 1.3 * TORPEDO_BOAT_MODEL_SCALE;
  // Ranges, spread, salvo pause, traverse share and periscope sighting come from the admin settings
  // (DestroyerBotConfig, group "Zerstörer-Bot-Schützen"). Cannons fire in salvos, flak in short bursts.
  private static final double SALVO_RETRY = 1.0;
  /** Within a salvo the cannons fire one after another, 0.1 to 0.3 s apart. */
  static final double SALVO_STAGGER_MIN = 0.1, SALVO_STAGGER_MAX = 0.3;
  /**
   * A gunner holding the key in the browser: the gun starts at a fine speed and speeds up (smoothstep)
   * to its top speed; letting go starts again from the fine speed (client: getContinuousHeldWeaponSpeed,
   * cannonYaw/Pitch*Speed, flakYaw*Speed, hold timings, sight level I). Values in rad/s and seconds.
   */
  record Traverse(double fine, double top, double ramp) {
    double speed(double held) {
      double r = MathSupport.clamp(held / ramp, 0, 1);
      return fine + (top - fine) * r * r * (3 - 2 * r);
    }
  }
  static final Traverse CANNON_YAW = new Traverse(0.0045, 0.58, 2.2), CANNON_PITCH = new Traverse(0.0032, 0.38, 2.2),
      FLAK_AXIS = new Traverse(0.032, 0.82, 2.75);
  /** A gunner lets go this long before the gun would reach its aim, then follows up finely. */
  static final double RELEASE_LEAD = 0.25;
  static final double FOLLOW_CATCH_UP = 1.25;
  /** A gun fires once it points this close to its solution; well inside the cannon's spread of two shells. */
  static final double AIM_TOLERANCE = 0.012;
  static final double SALVO_AIM_WINDOW = 3.0;
  private static final double TARGET_REFRESH = 1.0;
  static final double FLAK_CYCLE = 4.0;
  static final double FLAK_BURST = 1.2;
  private static final double SIGHT_STEP = 12;

  /** Gun position on the hull (model units: x to starboard, z forward). */
  private record Mount(double x, double z) {}

  private static final Map<String, Mount> MOUNTS = Map.of(
      "flak", new Mount(0, 4.98),
      "cannon", new Mount(0, 6.36),
      "flak-aft", new Mount(0, -2.12),
      "cannon-aft", new Mount(0, -4.3),
      "cannon-mid", new Mount(0, 0.15));

  /** Guns in the order they are considered; flak and cannon commands share the cooldown keys of people. */
  static final List<String> GUNS = List.of("cannon", "cannon-aft", "cannon-mid", "flak", "flak-aft");

  private BotDestroyerGunnery() {}

  /**
   * Firing arcs relative to the bow, so no shell leaves through the own superstructure. They were
   * measured against the client model: the bridge blocks the forward guns astern, the funnels the
   * aft guns ahead, the mid cannon fires over either side but not along the funnels.
   */
  static boolean inArc(String mount, double relativeYaw) {
    double yaw = MathSupport.normalizeAngle(relativeYaw);
    return switch (mount) {
      case "flak", "cannon" -> Math.abs(yaw) <= 2.2;
      case "flak-aft", "cannon-aft" -> Math.abs(yaw) >= 0.95;
      // Between the funnels on the centre line: over either side, the funnel casings close it fore and aft.
      case "cannon-mid" -> Math.abs(yaw) >= 0.65 && Math.abs(yaw) <= 2.5;
      default -> false;
    };
  }

  /** Per bot destroyer: chosen targets (refreshed once a second) and the time of the last gun update. */
  static final class State {
    Vehicle surface, plane;
    double targetsAt = Double.NEGATIVE_INFINITY, updatedAt = Double.NaN, quietLoggedAt = Double.NEGATIVE_INFINITY;
    /** The periscope the lookouts have reported, and since when: the guns answer only after PERISCOPE_REACTION. */
    String periscopeId;
    double periscopeSince;
    /** Per gun: how long the yaw and the pitch key have been held, and in which direction. */
    final Map<String, double[]> keys = new java.util.HashMap<>();
  }

  /** One axis of one gun for one tick, as a person holding a key: the angle actually turned. */
  static double turn(double error, double[] key, int axis, Traverse traverse, double factor, double dt) {
    return turn(error, key, axis, traverse, factor, dt, 0);
  }

  /**
   * {@code drift}: how fast the aim point wanders across the gun's arc (rad/s), mostly because the own
   * ship turns. A gunner keeps the key down at that pace instead of falling back to the fine speed,
   * which is slower than a turning destroyer swings its guns off the target.
   */
  static double turn(double error, double[] key, int axis, Traverse traverse, double factor, double dt, double drift) {
    double direction = Math.signum(error);
    if (direction == 0) { key[axis] = 0; key[axis + 1] = 0; return 0; }
    if (direction != key[axis + 1]) { key[axis] = 0; key[axis + 1] = direction; }
    // A little faster than the drift, so the gun also closes the gap it lags behind.
    double follow = Math.min(drift * FOLLOW_CATCH_UP, traverse.top() * factor);
    double speed = Math.max(traverse.speed(key[axis]) * factor, follow);
    if (key[axis] > 0 && Math.abs(error) < speed * RELEASE_LEAD) { key[axis] = 0; speed = Math.max(traverse.fine() * factor, follow); }
    key[axis] += dt;
    return direction * Math.min(Math.abs(error), speed * dt);
  }

  /**
   * Every tick: each free gun turns toward its target at a gunner's speed (or back to rest) and fires
   * only once it points there. Cannons in staggered salvos, flak in short bursts at aircraft.
   */
  static void fire(GameSession session, Destroyer ship, Vehicle goalTarget, Set<String> crewed, List<Vehicle> candidates) {
    State state = session.botGunnery.computeIfAbsent(ship.id(), id -> new State());
    double now = session.calculationTime();
    double dt = Double.isNaN(state.updatedAt) ? 0 : MathSupport.clamp(now - state.updatedAt, 0, .25);
    state.updatedAt = now;
    if (!ship.isOnSurface()) { session.botSalvoQueue.remove(ship.id()); return; }
    WorldMap world = session.worldMap();
    DestroyerBotConfig config = session.runtimeConfig().destroyerBot();
    if (now >= state.targetsAt) {
      // Flak only at aircraft: a stream of flak at ships hits little and every shell that falls into
      // the sea runs on until its lifetime ends, costing hit tests on every tick.
      state.surface = surfaceTarget(ship, goalTarget, candidates, world, config);
      state.surface = afterReport(state, state.surface, now);
      state.plane = visibleEnemy(ship, null, candidates, true, config.flakRange(), world, config);
      state.targetsAt = now + TARGET_REFRESH;
      if (state.surface == null && now >= state.quietLoggedAt + QUIET_LOG_INTERVAL) logHeldFire(ship, candidates, world, config, state, now);
    }
    if (state.surface != null && !shootableShip(ship, state.surface, config)) state.surface = null;
    if (state.plane != null && !"active".equals(state.plane.state())) state.plane = null;

    Map<String, Double> queue = session.botSalvoQueue.get(ship.id());
    if (now >= session.botCannonSalvoAt.getOrDefault(ship.id(), 0.0)) {
      queue = state.surface == null ? null : salvoOrder(session, ship, state.surface, crewed, now);
      if (queue == null) session.botSalvoQueue.remove(ship.id());
      else session.botSalvoQueue.put(ship.id(), queue);
      session.botCannonSalvoAt.put(ship.id(), now + (queue != null
          ? config.salvoInterval() + Math.abs(Math.sin(now * 7.1 + ship.id().hashCode())) * config.salvoJitter() : SALVO_RETRY));
    }
    if (queue != null && state.surface == null) { session.botSalvoQueue.remove(ship.id()); queue = null; }
    // A torpedo carrier close by is no target for the salvo rhythm: every cannon that bears fires on its
    // own as soon as it points there and is reloaded.
    boolean threat = state.surface != null && closeThreat(ship, state.surface);
    double phase = Math.abs(Math.sin(ship.id().hashCode())) * FLAK_CYCLE;
    boolean burst = (now + phase) % FLAK_CYCLE < FLAK_BURST;

    for (String mount : GUNS) {
      if (crewed.contains(mount)) continue;
      boolean flak = mount.startsWith("flak");
      // With no aircraft about, the flak joins in against a sighted periscope within its reach.
      Vehicle target = !flak ? state.surface : state.plane != null ? state.plane : periscopeForFlak(ship, state.surface, config);
      Optional<double[]> wanted = target == null ? Optional.empty() : solution(ship, mount, target, flak);
      double[] aim = ship.gunAim(mount);
      double[] goal = wanted.orElse(new double[] {Destroyer.restYaw(mount), Destroyer.restPitch(mount)});
      double[] key = state.keys.computeIfAbsent(mount, m -> new double[] {0, 0, 0, 0, Double.NaN, Double.NaN});
      // How far the aim point moved since the last tick: the pace the gunner has to follow.
      double yawDrift = wanted.isEmpty() || Double.isNaN(key[4]) || dt <= 0 ? 0 : Math.abs(MathSupport.normalizeAngle(goal[0] - key[4])) / dt;
      double pitchDrift = wanted.isEmpty() || Double.isNaN(key[5]) || dt <= 0 ? 0 : Math.abs(goal[1] - key[5]) / dt;
      key[4] = wanted.isEmpty() ? Double.NaN : goal[0];
      key[5] = wanted.isEmpty() ? Double.NaN : goal[1];
      double yaw = MathSupport.normalizeAngle(aim[0]
          + turn(MathSupport.normalizeAngle(goal[0] - aim[0]), key, 0, flak ? FLAK_AXIS : CANNON_YAW, config.traverseFactor(), dt, yawDrift));
      double pitch = aim[1] + turn(goal[1] - aim[1], key, 2, flak ? FLAK_AXIS : CANNON_PITCH, config.traverseFactor(), dt, pitchDrift);
      ship.aimGun(mount, yaw, pitch);
      if (wanted.isEmpty() || Math.abs(MathSupport.normalizeAngle(goal[0] - yaw)) > AIM_TOLERANCE
          || Math.abs(goal[1] - pitch) > AIM_TOLERANCE) continue;
      Double due = flak || threat ? null : queue == null ? null : queue.get(mount);
      if (flak ? !burst : !threat && (due == null || due > now)) continue;
      if (!flak && queue != null) queue.remove(mount);
      fireGun(session, ship, mount, yaw, pitch, flak, now, target);
    }
    if (queue != null) {
      // A gun that cannot come round within SALVO_AIM_WINDOW skips this salvo.
      queue.values().removeIf(due -> due + SALVO_AIM_WINDOW < now);
      if (queue.isEmpty()) session.botSalvoQueue.remove(ship.id());
    }
  }

  /** The cannons that bear on the target, each with its moment: the first at once, the rest staggered. */
  static Map<String, Double> salvoOrder(GameSession session, Destroyer ship, Vehicle target, Set<String> crewed, double now) {
    var order = new java.util.LinkedHashMap<String, Double>();
    // Seeded from ship and game time: serial and parallel simulation stay identical.
    SplittableRandom random = new SplittableRandom(ship.id().hashCode() * 17L + Double.doubleToLongBits(now));
    double at = now;
    for (String mount : GUNS) {
      if (mount.startsWith("flak") || crewed.contains(mount) || solution(ship, mount, target, false).isEmpty()) continue;
      order.put(mount, at);
      at += SALVO_STAGGER_MIN + random.nextDouble() * (SALVO_STAGGER_MAX - SALVO_STAGGER_MIN);
    }
    return order.isEmpty() ? null : order;
  }

  /** A periscope first has to be reported and pointed out before the guns take it on. */
  private static Vehicle afterReport(State state, Vehicle surface, double now) {
    boolean periscope = surface != null && surface.isSubmarine() && !surface.isOnSurface();
    if (!periscope) { state.periscopeId = null; return surface; }
    if (!surface.id().equals(state.periscopeId)) { state.periscopeId = surface.id(); state.periscopeSince = now; }
    return now - state.periscopeSince >= PERISCOPE_REACTION ? surface : null;
  }

  private static void fireGun(GameSession session, Destroyer ship, String mount, double yaw, double pitch, boolean flak, double now,
                              Vehicle target) {
    if (!session.botGunReady(ship, mount)) return;
    // Spread derived from ship, gun and game time: serial and parallel simulation stay identical.
    long seed = ship.id().hashCode() * 31L + mount.hashCode() + Double.doubleToLongBits(now);
    DestroyerBotConfig config = session.runtimeConfig().destroyerBot();
    // Bot gunners aboard a player's destroyer may shoot less precisely (admin setting).
    if (!ship.isBotControlled()) config = config.aboardPlayerShip();
    // A periscope is a thin mark in the swell, its range hard to judge: the shells scatter wider around it.
    double spreadFactor = target != null && target.isSubmarine() && !target.isOnSurface() ? PERISCOPE_SPREAD_FACTOR : 1;
    shotFromAim(ship, mount, yaw, pitch, flak, seed, config, spreadFactor).ifPresent(shot -> session.botFireGun(ship, mount, shot));
  }

  private static final java.util.logging.Logger LOG = java.util.logging.Logger.getLogger(BotDestroyerGunnery.class.getName());
  private static final double QUIET_LOG_INTERVAL = 10;

  /**
   * Diagnosis: a freighter or a human's boat inside cannon range, yet no target. Once a second at most
   * (target refresh), logged at most every ten seconds per destroyer; names why each one was passed over.
   */
  private static void logHeldFire(Destroyer ship, List<Vehicle> candidates, WorldMap world, DestroyerBotConfig config, State state, double now) {
    StringBuilder reasons = null;
    for (Vehicle v : candidates) {
      if (!"active".equals(v.state()) || v.teamId().equals(ship.teamId()) || v.isScoutPlane()) continue;
      if (!(v instanceof Freighter) && !v.isHumanControlled()) continue;
      double distance = ship.position().distanceTo(v.position());
      if (distance > config.cannonRange()) continue;
      String why = !v.isOnSurface() && !periscopeSighted(ship, v, config) ? "submerged-unsighted"
          : !clearSight(ship, v, world) ? String.format(java.util.Locale.ROOT, "land-in-line(max %.1fm)", highestLandBetween(ship, v, world)) : "unknown";
      if (reasons == null) reasons = new StringBuilder();
      reasons.append(String.format(java.util.Locale.ROOT, " %s@%.0fm:%s", v.id(), distance, why));
    }
    if (reasons == null) return;
    state.quietLoggedAt = now;
    LOG.info(String.format(java.util.Locale.ROOT, "sea-battle-destroyer-held-fire ship=%s t=%.1f pos=(%.0f,%.0f)%s",
        ship.id(), now, ship.position().x(), ship.position().z(), reasons));
  }

  private static double highestLandBetween(Vehicle ship, Vehicle target, WorldMap world) {
    double x0 = ship.position().x(), z0 = ship.position().z(), x1 = target.position().x(), z1 = target.position().z(), top = 0;
    int steps = Math.max(1, (int) Math.ceil(Math.hypot(x1 - x0, z1 - z0) / SIGHT_STEP));
    for (int i = 1; i < steps; i++) {
      double t = (double) i / steps;
      top = Math.max(top, LandGeometry.terrainHeightAt(new Vector2(x0 + (x1 - x0) * t, z0 + (z1 - z0) * t), world));
    }
    return top;
  }

  /** False if land rises above the straight line from the guns to the target: no shots into a hill. */
  static boolean clearSight(Vehicle ship, Vehicle target, WorldMap world) {
    if (world.landmasses().isEmpty()) return true;
    double x0 = ship.position().x(), z0 = ship.position().z(), x1 = target.position().x(), z1 = target.position().z();
    double y1 = aimHeight(target);
    int steps = Math.max(1, (int) Math.ceil(Math.hypot(x1 - x0, z1 - z0) / SIGHT_STEP));
    for (int i = 1; i < steps; i++) {
      double t = (double) i / steps;
      double ground = LandGeometry.terrainHeightAt(new Vector2(x0 + (x1 - x0) * t, z0 + (z1 - z0) * t), world);
      if (ground > 0.02 && ground >= MUZZLE_Y + (y1 - MUZZLE_Y) * t) return false;
    }
    return true;
  }

  private static Vehicle periscopeForFlak(Vehicle ship, Vehicle surface, DestroyerBotConfig config) {
    return surface != null && surface.isSubmarine() && !surface.isOnSurface() ? within(ship, surface, config.flakRange()) : null;
  }

  private static Vehicle within(Vehicle ship, Vehicle target, double range) {
    return target != null && ship.position().distanceTo(target.position()) <= range ? target : null;
  }

  /** A torpedo boat or a sighted submarine within CLOSE_THREAT: it comes before anything else. */
  static boolean closeThreat(Vehicle ship, Vehicle target) {
    return DestroyerEscort.carriesTorpedoes(target) && ship.position().distanceTo(target.position()) <= DestroyerEscort.CLOSE_THREAT;
  }

  /**
   * The nearest torpedo carrier close by, else the bot's chosen enemy, else the nearest enemy ship on the
   * surface in cannon range; all in clear sight. A torpedo boat running in is never left for a ship further off.
   */
  private static Vehicle surfaceTarget(Vehicle ship, Vehicle goalTarget, List<Vehicle> candidates, WorldMap world, DestroyerBotConfig config) {
    boolean goalIsThreat = goalTarget != null && closeThreat(ship, goalTarget) && shootableShip(ship, goalTarget, config)
        && clearSight(ship, goalTarget, world);
    if (!goalIsThreat) {
      Vehicle threat = candidates.stream()
          .filter(v -> v != goalTarget && DestroyerEscort.carriesTorpedoes(v) && shootableShip(ship, v, config))
          .filter(v -> ship.position().distanceTo(v.position()) <= DestroyerEscort.CLOSE_THREAT)
          .sorted(Comparator.comparingDouble(v -> ship.position().distanceTo(v.position())))
          .filter(v -> clearSight(ship, v, world))
          .findFirst().orElse(null);
      if (threat != null) return threat;
    }
    if (goalTarget != null && shootableShip(ship, goalTarget, config) && within(ship, goalTarget, config.cannonRange()) != null
        && clearSight(ship, goalTarget, world)) return goalTarget;
    return visibleEnemy(ship, goalTarget, candidates, false, config.cannonRange(), world, config);
  }

  /** Ships on the surface; a periscope only once the gunners can really make it out (see periscopeSighted). */
  private static boolean shootableShip(Vehicle ship, Vehicle target, DestroyerBotConfig config) {
    return "active".equals(target.state()) && !target.teamId().equals(ship.teamId())
        && !target.isScoutPlane() && (target.isOnSurface() || periscopeSighted(ship, target, config));
  }

  /**
   * The destroyer's lookouts watch all round, unlike a torpedo boat's helmsman: a periscope without wake
   * is seen at PERISCOPE_LOOKOUT_RANGE dead ahead, a running one as far as its wake shows (the bots'
   * periscope rule). Abeam a little less, astern less again but not blind. The admin factor scales it all.
   */
  static boolean periscopeSighted(Vehicle ship, Vehicle target) {
    return periscopeSighted(ship, target, DestroyerBotConfig.defaults());
  }

  static boolean periscopeSighted(Vehicle ship, Vehicle target, DestroyerBotConfig config) {
    if (!target.isSubmarine() || target.isOnSurface() || periscopeTop(target) <= 0) return false;
    double dx = target.position().x() - ship.position().x(), dz = target.position().z() - ship.position().z();
    double distance = Math.hypot(dx, dz);
    if (distance < 1e-9) return true;
    // A sonar echo tells the lookouts where to look: within its reach they find the raised periscope.
    if (distance <= GameSession.BOT_DEPTH_CHARGE_DETECTION_RADIUS && ship instanceof SurfaceVehicle surface
        && surface.botNavigation.previousSubmarineEcho > 0) return true;
    double forward = (dx * Math.sin(ship.heading()) + dz * Math.cos(ship.heading())) / distance;
    double bearing = PERISCOPE_ASTERN + (1 - PERISCOPE_ASTERN) * (forward + 1) / 2;
    double seen = Math.max(PERISCOPE_LOOKOUT_RANGE, GameSession.botPeriscopeRamDetectionRange(target));
    return distance <= seen * bearing * config.periscopeSightFactor();
  }

  /** A calm periscope dead ahead, before the admin factor (0.7 by default: about 125 m). */
  static final double PERISCOPE_LOOKOUT_RANGE = 180;
  static final double PERISCOPE_REACTION = 3;
  static final double PERISCOPE_SPREAD_FACTOR = 4;
  /** Share of that range astern; abeam lies halfway between. */
  static final double PERISCOPE_ASTERN = .6;

  private static double periscopeTop(Vehicle target) {
    return target.y() + SubmarinePeriscopeGeometry.topAboveRoot(target.y());
  }

  /** Planes at their height, a periscope at the middle of its mast above the water, ships at deck height. */
  private static double aimHeight(Vehicle target) {
    if (target.isScoutPlane()) return target.y();
    if (target.isSubmarine() && !target.isOnSurface()) return periscopeTop(target) / 2;
    return 0.8 * TORPEDO_BOAT_MODEL_SCALE;
  }

  /** Nearest first; the sight test runs only until one target is free. */
  private static Vehicle visibleEnemy(Vehicle ship, Vehicle skip, List<Vehicle> candidates, boolean planes, double range, WorldMap world,
                                      DestroyerBotConfig config) {
    return candidates.stream()
        .filter(v -> v != skip && "active".equals(v.state()) && !v.teamId().equals(ship.teamId()))
        .filter(v -> planes ? v.isScoutPlane() : shootableShip(ship, v, config))
        .filter(v -> ship.position().distanceTo(v.position()) <= range)
        .sorted(Comparator.comparingDouble(v -> ship.position().distanceTo(v.position())))
        .filter(v -> clearSight(ship, v, world))
        .findFirst().orElse(null);
  }

  /** Lead for the target's course and the shell's flight time; elevation for the drop, then spread. */
  static Optional<FlakFireRequest> shot(Vehicle ship, String mount, Vehicle target, boolean flak, long seed) {
    return solution(ship, mount, target, flak)
        .flatMap(aim -> shotFromAim(ship, mount, aim[0], aim[1], flak, seed, DestroyerBotConfig.defaults()));
  }

  /** Where the gun must point to hit (yaw relative to the bow, pitch), if it can bear at all. */
  static Optional<double[]> solution(Vehicle ship, String mount, Vehicle target, boolean flak) {
    Mount m = MOUNTS.get(mount);
    if (m == null) return Optional.empty();
    double heading = ship.heading();
    double[] muzzle = muzzle(ship, m);
    double speed = flak ? FLAK_SPEED : CANNON_SPEED;
    double gravity = flak ? FLAK_GRAVITY : CANNON_GRAVITY;
    double shipVx = Math.sin(heading) * ship.speed(), shipVz = Math.cos(heading) * ship.speed();
    double targetVx = Math.sin(target.heading()) * target.speed() - shipVx;
    double targetVz = Math.cos(target.heading()) * target.speed() - shipVz;
    double dx = target.position().x() - muzzle[0], dz = target.position().z() - muzzle[1], flight = 0;
    for (int i = 0; i < 3; i++) {
      double lx = dx + targetVx * flight, lz = dz + targetVz * flight;
      flight = Math.hypot(lx, lz) / speed;
    }
    double lx = dx + targetVx * flight, lz = dz + targetVz * flight;
    double distance = Math.hypot(lx, lz);
    if (distance < 1) return Optional.empty();
    double rise = aimHeight(target) - MUZZLE_Y + 0.5 * gravity * flight * flight;
    double relativeYaw = MathSupport.normalizeAngle(Math.atan2(lx, lz) - heading);
    if (!inArc(mount, relativeYaw)) return Optional.empty();
    return Optional.of(new double[] {relativeYaw, Math.max(Math.atan2(rise, distance), minPitch(flak))});
  }

  /**
   * The guns depress as far as a player's (client cannonMinPitch, flakMinPitch). The rest pitch is where
   * a gun waits, not its lower stop: clamping to it kept every shell above a periscope.
   */
  static double minPitch(boolean flak) {
    return flak ? FLAK_MIN_PITCH : CANNON_MIN_PITCH;
  }

  static final double CANNON_MIN_PITCH = -0.087, FLAK_MIN_PITCH = -0.12;

  /** The shell as the gun points now, with the spread of a real gun. */
  static Optional<FlakFireRequest> shotFromAim(Vehicle ship, String mount, double aimYaw, double aimPitch, boolean flak, long seed,
                                               DestroyerBotConfig config) {
    return shotFromAim(ship, mount, aimYaw, aimPitch, flak, seed, config, 1);
  }

  static Optional<FlakFireRequest> shotFromAim(Vehicle ship, String mount, double aimYaw, double aimPitch, boolean flak, long seed,
                                               DestroyerBotConfig config, double spreadFactor) {
    Mount m = MOUNTS.get(mount);
    if (m == null) return Optional.empty();
    double heading = ship.heading();
    double[] muzzle = muzzle(ship, m);
    double speed = flak ? FLAK_SPEED : CANNON_SPEED;
    double shipVx = Math.sin(heading) * ship.speed(), shipVz = Math.cos(heading) * ship.speed();
    SplittableRandom random = new SplittableRandom(seed);
    double spread = (flak ? config.flakSpread() : config.cannonSpread()) * spreadFactor;
    double relativeYaw = MathSupport.normalizeAngle(aimYaw + random.nextGaussian() * spread);
    double pitch = aimPitch + random.nextGaussian() * spread * 0.5;
    if (!inArc(mount, relativeYaw)) return Optional.empty();
    pitch = Math.max(pitch, minPitch(flak));
    double yaw = heading + relativeYaw, horizontal = Math.cos(pitch) * speed;
    return Optional.of(new FlakFireRequest("bot", ship.teamId(), ship.id(), muzzle[0], MUZZLE_Y, muzzle[1],
        Math.sin(yaw) * horizontal + shipVx, Math.sin(pitch) * speed, Math.cos(yaw) * horizontal + shipVz,
        relativeYaw, pitch));
  }

  private static double[] muzzle(Vehicle ship, Mount m) {
    double heading = ship.heading(), scale = TORPEDO_BOAT_MODEL_SCALE;
    return new double[] {
        ship.position().x() + (Math.sin(heading) * m.z() + Math.cos(heading) * m.x()) * scale,
        ship.position().z() + (Math.cos(heading) * m.z() - Math.sin(heading) * m.x()) * scale};
  }
}
