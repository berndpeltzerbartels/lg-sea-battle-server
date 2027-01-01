package de.kuestenkrieg.game;

import static de.kuestenkrieg.game.GameRules.*;

import java.util.*;

/**
 * Freighters on fixed sea lanes. The lane network is computed once per world map: a set of
 * points in open water near the islands (in the channels and along the edge of the land, never far
 * out at sea), linked where the straight line between them stays clear of land and close to it. Each tick a freighter only steers for its next point; it never plans a route
 * around land and never runs the bot logic. Variation comes from the many point pairs, a side
 * offset per freighter, its cruising speed and staggered starts.
 */
final class FreighterTraffic {
  static final int PER_FLEET = 3;
  /** Lane points: how many, how much open water around each, and how far apart at least. */
  private static final int NODE_COUNT = 200;
  private static final double NODE_CLEARANCE = 45;
  private static final double MIN_NODE_SPACING = 190;
  private static final double GRID_STEP = 45;
  /** At most this many lanes meet at a point; a lane is at most this long (dead ends may reach further). */
  private static final int LINKS_PER_NODE = 5;
  private static final double MAX_LINK_LENGTH = 800;
  private static final double MAX_DEAD_END_LINK_LENGTH = 1400;
  /** A lane keeps this far from lane points it does not serve, so no two lanes run into one. */
  private static final double LANE_NODE_CLEARANCE = 60;
  /** Lane points lie at most this far from land, lane lines at most this far (the open sea looks empty). */
  private static final double MAX_NODE_LAND_DISTANCE = 250;
  private static final double MAX_LANE_LAND_DISTANCE = 400;
  /** Free water to each side of a lane; freighters keep to the starboard side of it (right-hand traffic). */
  private static final double LANE_HALF_WIDTH = 30;
  private static final double MIN_LANE_OFFSET = 8;
  private static final double MAX_LANE_OFFSET = 20;
  /** Turn to starboard for a ship whose predicted closest approach is this near within this time. */
  private static final double GIVE_WAY_DISTANCE = 35;
  private static final double GIVE_WAY_SECONDS = 45;
  private static final double GIVE_WAY_RANGE = 450;
  private static final double GIVE_WAY_TURN = Math.toRadians(35);
  /** No headway for this long with the engine ahead means aground: back off for a while, turning away. */
  private static final double STUCK_SECONDS = 6;
  private static final double STUCK_DISTANCE = 2;
  private static final double BACK_OFF_SECONDS = 8;
  /** After this many back-offs in a row the freighter takes a new route from the nearest lane point. */
  private static final int BACK_OFFS_BEFORE_REROUTE = 3;
  /** A route has at least this length, so freighters cross the map instead of shuttling. */
  private static final double MIN_ROUTE_LENGTH = 1400;
  private static final double ARRIVAL_RADIUS = 70;
  /** Within this distance of a lane point the freighter eases onto the next leg. */
  private static final double TURN_LEAD = 220;
  private static final int FREIGHTER_RUDDER = 20;
  /** Shortcuts over the route's points: at most this many points and this long. */
  private static final int MAX_SHORTCUT_NODES = 8;
  private static final double MAX_SHORTCUT_LENGTH = 1600;
  /** A shortcut keeps this much open water to each side: it passes coasts the lane points kept clear of. */
  private static final double SHORTCUT_HALF_WIDTH = 60;
  /** Stop for a ship this close ahead (world units), within this distance of the bow line. */
  private static final double TRAFFIC_AHEAD = 2.4 * (8.9 + 8.4) * TORPEDO_BOAT_MODEL_SCALE * .5;
  private static final double TRAFFIC_SIDE = 2.2 * TORPEDO_BOAT_MODEL_SCALE;
  /** A respawning freighter keeps this distance from enemies and from any ship. */
  private static final double RESPAWN_ENEMY_DISTANCE = 700;
  private static final double RESPAWN_SHIP_DISTANCE = 120;

  private static final Map<WorldMap, Network> NETWORKS = Collections.synchronizedMap(new IdentityHashMap<>());

  record Network(List<Vector2> nodes, List<List<Integer>> links) {
    boolean isUsable() {
      return nodes.size() >= 3;
    }
  }

  private final Network network;
  private final Random random;
  private final WorldMap world;
  /** Whether the straight line between two lane points is open water (see straightened), per pair. */
  private final Map<Long, Boolean> shortcuts = new HashMap<>();

  FreighterTraffic(WorldMap world, long seed) {
    this.world = world;
    network = NETWORKS.computeIfAbsent(world, FreighterTraffic::buildNetwork);
    random = new Random(seed);
  }

  Network network() {
    return network;
  }

  boolean isUsable() {
    return network.isUsable();
  }

  /** Every fleet's freighters, each on a lane point of its own, spread over the map. */
  List<Freighter> createFreighters(List<String> teamIds, int perFleet) {
    Map<String, Integer> counts = new LinkedHashMap<>();
    teamIds.forEach(team -> counts.put(team, perFleet));
    return createFreighters(counts);
  }

  /** As many freighters per fleet as given (light and dark taking turns), while lane points last. */
  List<Freighter> createFreighters(Map<String, Integer> perTeam) {
    List<Freighter> freighters = new ArrayList<>();
    if (!isUsable()) return freighters;
    List<Integer> order = new ArrayList<>();
    for (int i = 0; i < network.nodes().size(); i++) order.add(i);
    Collections.shuffle(order, random);
    List<String> teams = new ArrayList<>(perTeam.keySet());
    int most = perTeam.values().stream().mapToInt(Integer::intValue).max().orElse(0);
    List<String[]> slots = new ArrayList<>();
    for (int n = 1; n <= most; n++) for (String team : teams) if (perTeam.get(team) >= n) slots.add(new String[] {team, team + "-H" + n});
    for (int i = 0; i < slots.size() && i < order.size(); i++) {
      int node = order.get(i);
      String teamId = slots.get(i)[0];
      Freighter freighter = new Freighter(slots.get(i)[1], teamId, network.nodes().get(node), 0, "scenario");
      startRoute(freighter, node);
      freighter.heading = MathSupport.normalizeAngle(bearing(freighter.position(), freighter.lane.get(0)));
      freighter.motionStartHeading = freighter.heading;
      freighters.add(freighter);
    }
    return freighters;
  }

  /** Steers every active freighter and brings sunk ones back on a lane point away from enemies. */
  void update(List<Vehicle> ships, double now, boolean replaceLosses, NavigationService navigation, WorldMap world) {
    if (!isUsable()) return;
    for (Vehicle vehicle : ships) {
      if (!(vehicle instanceof Freighter freighter)) continue;
      if ("active".equals(freighter.state())) steer(freighter, ships, now, navigation, world);
      else if (replaceLosses && freighter.isReadyToRespawn(now)) respawn(freighter, ships, now);
    }
  }

  private void steer(Freighter freighter, List<Vehicle> ships, double now, NavigationService navigation, WorldMap world) {
    if (freighter.lane.isEmpty()) startRoute(freighter, nearestNode(freighter.position()));
    Vector2 target = laneTarget(freighter);
    if (freighter.position().distanceTo(target) < ARRIVAL_RADIUS) {
      freighter.laneIndex += 1;
      if (freighter.laneIndex >= freighter.lane.size()) startRoute(freighter, nodeAt(freighter.lane.get(freighter.lane.size() - 1)));
      target = laneTarget(freighter);
    }
    double desired = bearing(freighter.position(), target);
    // Before a bend it starts to turn early, onto the next leg, instead of turning hard at the point.
    double toTarget = freighter.position().distanceTo(target);
    if (toTarget < TURN_LEAD && freighter.laneIndex + 1 < freighter.lane.size()) {
      Vector2 following = freighter.lane.get(freighter.laneIndex + 1);
      double share = (1 - toTarget / TURN_LEAD) * .5;
      desired += MathSupport.normalizeAngle(bearing(target, following) - desired) * share;
    }
    boolean giveWay = mustGiveWay(freighter, ships) && openWaterAhead(freighter.position(), desired + GIVE_WAY_TURN, world);
    if (giveWay) desired += GIVE_WAY_TURN;
    // A merchant's helm: moderate rudder and wide bends; hard over only to give way.
    // Land close ahead: hard over like before, a moderate helm would not bring her round in time.
    boolean landAhead = !openWaterAhead(freighter.position(), freighter.heading(), world);
    int rudder = giveWay || landAhead ? BotHelm.rudder(freighter.heading(), freighter.turnVelocity(), freighter.speed(), desired)
        : (int) Math.round(MathSupport.clamp((MathSupport.normalizeAngle(desired - freighter.heading()) - freighter.turnVelocity() * .9) / .6, -1, 1)
            * FREIGHTER_RUDDER * (freighter.speed() < -.05 ? -1 : 1));
    if (backingOff(freighter, rudder, now)) return;
    int engine = now < freighter.underFireUntil ? ENGINE_FULL : freighter.cruiseOrder;
    // Cheap safety: stop for a ship close ahead, or when the bow would run onto land.
    if (!trafficClear(freighter, ships)
        || navigation.isShipMovementBlocked(freighter, freighter.position(), freighter.heading(), Math.max(1, freighter.speed()), world))
      engine = ENGINE_STOP;
    freighter.applyCommand(engine, rudder);
  }

  /**
   * Aground: the engine runs ahead but the hull has made no headway for a while (the coast takes back every
   * step, and without speed the rudder does nothing). The freighter then goes astern with the rudder the
   * other way, so the bow swings toward its course, and tries again; after repeated tries it re-routes.
   */
  private boolean backingOff(Freighter freighter, int rudder, double now) {
    if (now < freighter.backOffUntil) {
      freighter.applyCommand(ENGINE_ASTERN, freighter.backOffRudder);
      return true;
    }
    if (freighter.progressPosition == null || freighter.position().distanceTo(freighter.progressPosition) > STUCK_DISTANCE) {
      if (freighter.progressPosition != null && freighter.position().distanceTo(freighter.progressPosition) > 4 * STUCK_DISTANCE)
        freighter.backOffs = 0;
      freighter.progressPosition = freighter.position();
      freighter.progressTime = now;
      return false;
    }
    if (now - freighter.progressTime < STUCK_SECONDS) return false;
    freighter.backOffs += 1;
    if (freighter.backOffs > BACK_OFFS_BEFORE_REROUTE) {
      freighter.backOffs = 0;
      startRoute(freighter, nearestNode(freighter.position()));
    }
    freighter.backOffRudder = rudder == 0 ? 35 : -Integer.signum(rudder) * 35;
    freighter.backOffUntil = now + BACK_OFF_SECONDS;
    freighter.progressTime = now + BACK_OFF_SECONDS;
    freighter.applyCommand(ENGINE_ASTERN, freighter.backOffRudder);
    return true;
  }

  /** The giving-way turn must not head for the coast: open water 60 and 120 units along it. */
  private static boolean openWaterAhead(Vector2 position, double heading, WorldMap world) {
    Vector2 forward = Vector2.fromHeading(heading);
    return !isLand(position.add(forward.scale(60)), world) && !isLand(position.add(forward.scale(120)), world);
  }

  /**
   * A ship on a collision course: its predicted closest approach (both holding course and speed) is near
   * and soon. The freighter then turns to starboard, as the rules of the road ask of both in a head-on meeting.
   */
  private static boolean mustGiveWay(Freighter freighter, List<Vehicle> ships) {
    Vector2 own = Vector2.fromHeading(freighter.heading()).scale(freighter.speed());
    for (Vehicle other : ships) {
      if (other == freighter || !"active".equals(other.state()) || other.isScoutPlane() || other.y() < -4) continue;
      double dx = other.position().x() - freighter.position().x(), dz = other.position().z() - freighter.position().z();
      if (Math.abs(dx) > GIVE_WAY_RANGE || Math.abs(dz) > GIVE_WAY_RANGE) continue;
      Vector2 theirs = Vector2.fromHeading(other.heading()).scale(other.speed());
      double vx = theirs.x() - own.x(), vz = theirs.z() - own.z();
      double closing = vx * vx + vz * vz;
      if (closing < 1e-6) continue;
      double t = -(dx * vx + dz * vz) / closing;
      if (t <= 0 || t > GIVE_WAY_SECONDS) continue;
      double cx = dx + vx * t, cz = dz + vz * t;
      // Only ships ahead of the beam: one overtaking from astern must keep clear itself.
      if (dx * own.x() + dz * own.z() <= 0) continue;
      if (cx * cx + cz * cz < GIVE_WAY_DISTANCE * GIVE_WAY_DISTANCE) return true;
    }
    return false;
  }

  private static boolean trafficClear(Freighter freighter, List<Vehicle> ships) {
    Vector2 bow = Vector2.fromHeading(freighter.heading());
    for (Vehicle other : ships) {
      if (other == freighter || !"active".equals(other.state()) || other.isScoutPlane() || other.y() < -4) continue;
      double dx = other.position().x() - freighter.position().x(), dz = other.position().z() - freighter.position().z();
      if (Math.abs(dx) > TRAFFIC_AHEAD || Math.abs(dz) > TRAFFIC_AHEAD) continue;
      double along = dx * bow.x() + dz * bow.z();
      double side = dx * bow.z() - dz * bow.x();
      if (along > 0 && along < TRAFFIC_AHEAD && Math.abs(side) < TRAFFIC_SIDE + 8) return false;
    }
    return true;
  }

  private void respawn(Freighter freighter, List<Vehicle> ships, double now) {
    List<Integer> order = new ArrayList<>();
    for (int i = 0; i < network.nodes().size(); i++) order.add(i);
    Collections.shuffle(order, random);
    for (int node : order) {
      Vector2 position = network.nodes().get(node);
      if (!clearForRespawn(freighter, position, ships)) continue;
      freighter.respawn(position, 0, now);
      startRoute(freighter, node);
      freighter.heading = MathSupport.normalizeAngle(bearing(position, freighter.lane.get(0)));
      freighter.motionStartHeading = freighter.heading;
      freighter.applyCommand(freighter.cruiseOrder, 0);
      return;
    }
  }

  private static boolean clearForRespawn(Freighter freighter, Vector2 position, List<Vehicle> ships) {
    for (Vehicle other : ships) {
      if (other == freighter || !"active".equals(other.state())) continue;
      double distance = other.position().distanceTo(position);
      if (distance < RESPAWN_SHIP_DISTANCE) return false;
      if (!other.teamId().equals(freighter.teamId()) && distance < RESPAWN_ENEMY_DISTANCE) return false;
    }
    return true;
  }

  /** A new route from this lane point to a distant one, with this freighter's offset and speed. */
  private void startRoute(Freighter freighter, int from) {
    List<Integer> reachable = new ArrayList<>();
    Map<Integer, Integer> previous = shortestPaths(from);
    for (int node : previous.keySet())
      if (node != from && network.nodes().get(node).distanceTo(network.nodes().get(from)) >= MIN_ROUTE_LENGTH) reachable.add(node);
    if (reachable.isEmpty()) for (int node : previous.keySet()) if (node != from) reachable.add(node);
    List<Vector2> lane = new ArrayList<>();
    if (reachable.isEmpty()) {
      lane.add(network.nodes().get(from));
    } else {
      int to = reachable.get(random.nextInt(reachable.size()));
      LinkedList<Integer> path = new LinkedList<>();
      for (Integer node = to; node != null; node = previous.get(node)) path.addFirst(node);
      List<Integer> straight = straightened(path);
      for (int i = 1; i < straight.size(); i++) lane.add(network.nodes().get(straight.get(i)));
    }
    freighter.lane = List.copyOf(lane);
    freighter.laneIndex = 0;
    freighter.laneOffset = MIN_LANE_OFFSET + random.nextDouble() * (MAX_LANE_OFFSET - MIN_LANE_OFFSET);
    freighter.cruiseOrder = random.nextInt(3) == 0 ? ENGINE_TWO_THIRDS : ENGINE_HALF;
  }

  /**
   * The route through the network with the corners it need not sail cut off: from each kept point it
   * runs straight to the farthest later point of the route the open water allows. The dense net gives
   * short zigzag legs; a freighter follows long straight lines with gentle bends instead.
   */
  private List<Integer> straightened(List<Integer> path) {
    List<Integer> kept = new ArrayList<>();
    int i = 0;
    kept.add(path.get(0));
    while (i < path.size() - 1) {
      int next = i + 1;
      for (int j = Math.min(path.size() - 1, i + MAX_SHORTCUT_NODES); j > i + 1; j--)
        if (shortcutClear(path.get(i), path.get(j))) { next = j; break; }
      kept.add(path.get(next));
      i = next;
    }
    return kept;
  }

  private boolean shortcutClear(int a, int b) {
    long key = Math.min(a, b) * 100_000L + Math.max(a, b);
    Boolean known = shortcuts.get(key);
    if (known != null) return known;
    Vector2 from = network.nodes().get(a), to = network.nodes().get(b);
    boolean clear = from.distanceTo(to) <= MAX_SHORTCUT_LENGTH;
    if (clear) {
      double heading = bearing(from, to);
      Vector2 right = new Vector2(Math.cos(heading), -Math.sin(heading));
      int steps = Math.max(1, (int) Math.ceil(from.distanceTo(to) / 25));
      for (int k = 0; k <= steps && clear; k++) {
        Vector2 point = from.add(to.subtract(from).scale((double) k / steps));
        for (double side : new double[] {-SHORTCUT_HALF_WIDTH, -LANE_HALF_WIDTH, 0, LANE_HALF_WIDTH, SHORTCUT_HALF_WIDTH})
          if (isLand(point.add(right.scale(side)), world)) { clear = false; break; }
      }
    }
    shortcuts.put(key, clear);
    return clear;
  }

  /** The lane point shifted to this freighter's side of the lane, so freighters do not share one line. */
  private Vector2 laneTarget(Freighter freighter) {
    Vector2 point = freighter.lane.get(Math.min(freighter.laneIndex, freighter.lane.size() - 1));
    Vector2 from = freighter.laneIndex == 0 ? freighter.position() : freighter.lane.get(freighter.laneIndex - 1);
    double heading = bearing(from, point);
    Vector2 right = new Vector2(Math.cos(heading), -Math.sin(heading));
    return point.add(right.scale(freighter.laneOffset));
  }

  private Map<Integer, Integer> shortestPaths(int from) {
    int n = network.nodes().size();
    double[] distance = new double[n];
    Arrays.fill(distance, Double.POSITIVE_INFINITY);
    Map<Integer, Integer> previous = new HashMap<>();
    PriorityQueue<double[]> queue = new PriorityQueue<>(Comparator.comparingDouble(entry -> entry[0]));
    distance[from] = 0;
    previous.put(from, null);
    queue.add(new double[] {0, from});
    while (!queue.isEmpty()) {
      double[] entry = queue.poll();
      int node = (int) entry[1];
      if (entry[0] > distance[node]) continue;
      for (int next : network.links().get(node)) {
        double d = distance[node] + network.nodes().get(node).distanceTo(network.nodes().get(next));
        if (d < distance[next]) {
          distance[next] = d;
          previous.put(next, node);
          queue.add(new double[] {d, next});
        }
      }
    }
    return previous;
  }

  private int nearestNode(Vector2 position) {
    int best = 0;
    for (int i = 1; i < network.nodes().size(); i++)
      if (network.nodes().get(i).distanceTo(position) < network.nodes().get(best).distanceTo(position)) best = i;
    return best;
  }

  private int nodeAt(Vector2 position) {
    return nearestNode(position);
  }

  private static double bearing(Vector2 from, Vector2 to) {
    return Math.atan2(to.x() - from.x(), to.z() - from.z());
  }

  // ---- Network, built once per world map ----

  static Network buildNetwork(WorldMap world) {
    if (world.landmasses().isEmpty()) return new Network(List.of(), List.of());
    double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
    double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
    for (Landmass land : world.landmasses()) {
      minX = Math.min(minX, land.x() - land.rx());
      maxX = Math.max(maxX, land.x() + land.rx());
      minZ = Math.min(minZ, land.z() - land.rz());
      maxZ = Math.max(maxZ, land.z() + land.rz());
    }
    // Also the water just off the outer coasts, for lanes along the edge of the islands.
    minX -= MAX_NODE_LAND_DISTANCE; maxX += MAX_NODE_LAND_DISTANCE;
    minZ -= MAX_NODE_LAND_DISTANCE; maxZ += MAX_NODE_LAND_DISTANCE;
    LandDistance landDistance = new LandDistance(world, minX, maxX, minZ, maxZ);
    List<Vector2> candidates = new ArrayList<>();
    for (double x = minX; x <= maxX; x += GRID_STEP)
      for (double z = minZ; z <= maxZ; z += GRID_STEP) {
        Vector2 point = new Vector2(x, z);
        if (landDistance.at(point) <= MAX_NODE_LAND_DISTANCE && openWater(point, NODE_CLEARANCE, world)) candidates.add(point);
      }
    if (candidates.size() < 3) return new Network(List.of(), List.of());
    // Farthest-point sampling spreads the lane points over the whole sea area.
    Vector2 centre = new Vector2((minX + maxX) * .5, (minZ + maxZ) * .5);
    List<Vector2> nodes = new ArrayList<>();
    nodes.add(candidates.stream().min(Comparator.comparingDouble(p -> p.distanceTo(centre))).orElseThrow());
    double[] nearest = new double[candidates.size()];
    Arrays.fill(nearest, Double.POSITIVE_INFINITY);
    while (nodes.size() < NODE_COUNT) {
      Vector2 last = nodes.get(nodes.size() - 1);
      int best = -1;
      for (int i = 0; i < candidates.size(); i++) {
        nearest[i] = Math.min(nearest[i], candidates.get(i).distanceTo(last));
        if (best < 0 || nearest[i] > nearest[best]) best = i;
      }
      if (best < 0 || nearest[best] < MIN_NODE_SPACING) break;
      nodes.add(candidates.get(best));
    }
    // Shortest lanes first and none crossing another: a dense net of short legs without bundles of
    // long diagonals over each other. Points left at a dead end then get one more lane, a little longer.
    List<List<Integer>> links = new ArrayList<>();
    for (int i = 0; i < nodes.size(); i++) links.add(new ArrayList<>());
    List<int[]> pairs = new ArrayList<>();
    for (int i = 0; i < nodes.size(); i++)
      for (int j = i + 1; j < nodes.size(); j++)
        if (nodes.get(i).distanceTo(nodes.get(j)) <= MAX_DEAD_END_LINK_LENGTH) pairs.add(new int[] {i, j});
    pairs.sort(Comparator.comparingDouble(pair -> nodes.get(pair[0]).distanceTo(nodes.get(pair[1]))));
    List<int[]> lanes = new ArrayList<>();
    for (int[] pair : pairs) {
      if (nodes.get(pair[0]).distanceTo(nodes.get(pair[1])) > MAX_LINK_LENGTH) break;
      if (links.get(pair[0]).size() >= LINKS_PER_NODE || links.get(pair[1]).size() >= LINKS_PER_NODE) continue;
      tryLink(pair, nodes, links, lanes, world, landDistance);
    }
    for (int node = 0; node < nodes.size(); node++) {
      if (links.get(node).size() > 1) continue;
      for (int[] pair : pairs) {
        if (pair[0] != node && pair[1] != node) continue;
        if (links.get(node).contains(pair[0] == node ? pair[1] : pair[0])) continue;
        if (tryLink(pair, nodes, links, lanes, world, landDistance) && links.get(node).size() > 1) break;
      }
    }
    // A point still at a dead end is dropped (and with it any spur that leads only there): no freighter
    // has to turn round in a bay.
    for (boolean pruned = true; pruned; ) {
      pruned = false;
      for (int node = 0; node < nodes.size(); node++) {
        if (links.get(node).size() != 1) continue;
        int other = links.get(node).get(0);
        links.get(node).clear();
        links.get(other).remove(Integer.valueOf(node));
        pruned = true;
      }
    }
    return largestConnectedPart(nodes, links);
  }

  /** Keeps the largest connected part, so no freighter starts in a bay it cannot leave. */
  private static Network largestConnectedPart(List<Vector2> nodes, List<List<Integer>> links) {
    int[] part = new int[nodes.size()];
    Arrays.fill(part, -1);
    int best = -1, bestSize = 0;
    for (int start = 0, parts = 0; start < nodes.size(); start++) {
      if (part[start] >= 0) continue;
      int size = 0;
      ArrayDeque<Integer> open = new ArrayDeque<>(List.of(start));
      part[start] = parts;
      while (!open.isEmpty()) {
        int node = open.poll();
        size++;
        for (int next : links.get(node)) if (part[next] < 0) { part[next] = parts; open.add(next); }
      }
      if (size > bestSize) { best = parts; bestSize = size; }
      parts++;
    }
    int[] index = new int[nodes.size()];
    List<Vector2> kept = new ArrayList<>();
    for (int i = 0; i < nodes.size(); i++) if (part[i] == best) { index[i] = kept.size(); kept.add(nodes.get(i)); }
    List<List<Integer>> keptLinks = new ArrayList<>();
    for (int i = 0; i < nodes.size(); i++) {
      if (part[i] != best) continue;
      List<Integer> link = new ArrayList<>();
      for (int next : links.get(i)) link.add(index[next]);
      keptLinks.add(List.copyOf(link));
    }
    return new Network(List.copyOf(kept), List.copyOf(keptLinks));
  }

  private static boolean openWater(Vector2 point, double radius, WorldMap world) {
    if (isLand(point, world)) return false;
    for (int a = 0; a < 12; a++) {
      Vector2 direction = Vector2.fromHeading(a * Math.PI / 6);
      for (double r = radius / 3; r <= radius + 1e-6; r += radius / 3)
        if (isLand(point.add(direction.scale(r)), world)) return false;
    }
    return true;
  }

  private static boolean tryLink(int[] pair, List<Vector2> nodes, List<List<Integer>> links, List<int[]> lanes,
                                 WorldMap world, LandDistance landDistance) {
    Vector2 a = nodes.get(pair[0]), b = nodes.get(pair[1]);
    for (int[] lane : lanes)
      if (lane[0] != pair[0] && lane[0] != pair[1] && lane[1] != pair[0] && lane[1] != pair[1]
          && segmentsCross(a, b, nodes.get(lane[0]), nodes.get(lane[1]))) return false;
    for (int k = 0; k < nodes.size(); k++)
      if (k != pair[0] && k != pair[1] && distanceToSegment(nodes.get(k), a, b) < LANE_NODE_CLEARANCE) return false;
    if (!laneClear(a, b, world, landDistance)) return false;
    links.get(pair[0]).add(pair[1]);
    links.get(pair[1]).add(pair[0]);
    lanes.add(pair);
    return true;
  }

  private static boolean segmentsCross(Vector2 a, Vector2 b, Vector2 c, Vector2 d) {
    double d1 = cross(c, d, a), d2 = cross(c, d, b), d3 = cross(a, b, c), d4 = cross(a, b, d);
    return d1 * d2 < 0 && d3 * d4 < 0;
  }

  private static double cross(Vector2 o, Vector2 p, Vector2 q) {
    return (p.x() - o.x()) * (q.z() - o.z()) - (p.z() - o.z()) * (q.x() - o.x());
  }

  private static double distanceToSegment(Vector2 p, Vector2 a, Vector2 b) {
    double dx = b.x() - a.x(), dz = b.z() - a.z(), length = dx * dx + dz * dz;
    double t = length < 1e-9 ? 0 : MathSupport.clamp(((p.x() - a.x()) * dx + (p.z() - a.z()) * dz) / length, 0, 1);
    return Math.hypot(p.x() - a.x() - dx * t, p.z() - a.z() - dz * t);
  }

  private static boolean laneClear(Vector2 from, Vector2 to, WorldMap world, LandDistance landDistance) {
    double heading = bearing(from, to);
    Vector2 right = new Vector2(Math.cos(heading), -Math.sin(heading));
    double length = from.distanceTo(to);
    int steps = Math.max(1, (int) Math.ceil(length / 25));
    for (int i = 0; i <= steps; i++) {
      Vector2 point = from.add(to.subtract(from).scale((double) i / steps));
      if (landDistance.at(point) > MAX_LANE_LAND_DISTANCE) return false;
      for (double side : new double[] {-LANE_HALF_WIDTH, 0, LANE_HALF_WIDTH})
        if (isLand(point.add(right.scale(side)), world)) return false;
    }
    return true;
  }

  /**
   * Approximate distance to the nearest land on the network grid: one land test per cell, then a
   * chamfer pass (orthogonal step 1, diagonal 1.41). Outside the grid counts as far from land.
   */
  static final class LandDistance {
    private final double minX, minZ;
    private final int nx, nz;
    private final double[] distance;

    LandDistance(WorldMap world, double minX, double maxX, double minZ, double maxZ) {
      this.minX = minX;
      this.minZ = minZ;
      nx = (int) Math.ceil((maxX - minX) / GRID_STEP) + 1;
      nz = (int) Math.ceil((maxZ - minZ) / GRID_STEP) + 1;
      distance = new double[nx * nz];
      for (int ix = 0; ix < nx; ix++)
        for (int iz = 0; iz < nz; iz++)
          distance[ix * nz + iz] = isLand(new Vector2(minX + ix * GRID_STEP, minZ + iz * GRID_STEP), world) ? 0 : Double.POSITIVE_INFINITY;
      double d = GRID_STEP, diagonal = GRID_STEP * Math.sqrt(2);
      for (int ix = 0; ix < nx; ix++)
        for (int iz = 0; iz < nz; iz++) {
          double v = distance[ix * nz + iz];
          if (ix > 0) v = Math.min(v, distance[(ix - 1) * nz + iz] + d);
          if (iz > 0) v = Math.min(v, distance[ix * nz + iz - 1] + d);
          if (ix > 0 && iz > 0) v = Math.min(v, distance[(ix - 1) * nz + iz - 1] + diagonal);
          if (ix > 0 && iz < nz - 1) v = Math.min(v, distance[(ix - 1) * nz + iz + 1] + diagonal);
          distance[ix * nz + iz] = v;
        }
      for (int ix = nx - 1; ix >= 0; ix--)
        for (int iz = nz - 1; iz >= 0; iz--) {
          double v = distance[ix * nz + iz];
          if (ix < nx - 1) v = Math.min(v, distance[(ix + 1) * nz + iz] + d);
          if (iz < nz - 1) v = Math.min(v, distance[ix * nz + iz + 1] + d);
          if (ix < nx - 1 && iz < nz - 1) v = Math.min(v, distance[(ix + 1) * nz + iz + 1] + diagonal);
          if (ix < nx - 1 && iz > 0) v = Math.min(v, distance[(ix + 1) * nz + iz - 1] + diagonal);
          distance[ix * nz + iz] = v;
        }
    }

    double at(Vector2 point) {
      int ix = (int) Math.round((point.x() - minX) / GRID_STEP), iz = (int) Math.round((point.z() - minZ) / GRID_STEP);
      if (ix < 0 || iz < 0 || ix >= nx || iz >= nz) return Double.POSITIVE_INFINITY;
      return distance[ix * nz + iz];
    }
  }

  /** Land including the shallow margin ships may not enter: the same test the hull probes use. */
  private static boolean isLand(Vector2 point, WorldMap world) {
    return LandGeometry.isBlocked(point, world);
  }
}
