package de.kuestenkrieg.game;

import static de.kuestenkrieg.game.GameRules.*;

import java.util.*;

/**
 * Freighters on fixed sea lanes. The lane network is computed once per world map: a set of
 * points in open water, spread over the map, linked where the straight line between them stays
 * clear of land. Each tick a freighter only steers for its next point; it never plans a route
 * around land and never runs the bot logic. Variation comes from the many point pairs, a side
 * offset per freighter, its cruising speed and staggered starts.
 */
final class FreighterTraffic {
  static final int PER_FLEET = 3;
  /** Lane points: how many, how much open water around each, and how far apart at least. */
  private static final int NODE_COUNT = 26;
  private static final double NODE_CLEARANCE = 45;
  private static final double MIN_NODE_SPACING = 250;
  private static final double GRID_STEP = 45;
  private static final int LINKS_PER_NODE = 4;
  /** Free water to each side of a lane and the largest side offset a freighter keeps from it. */
  private static final double LANE_HALF_WIDTH = 30;
  private static final double MAX_LANE_OFFSET = 15;
  /** A route has at least this length, so freighters cross the map instead of shuttling. */
  private static final double MIN_ROUTE_LENGTH = 1400;
  private static final double ARRIVAL_RADIUS = 70;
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

  FreighterTraffic(WorldMap world, long seed) {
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
    List<Freighter> freighters = new ArrayList<>();
    if (!isUsable()) return freighters;
    List<Integer> order = new ArrayList<>();
    for (int i = 0; i < network.nodes().size(); i++) order.add(i);
    Collections.shuffle(order, random);
    for (int i = 0; i < perFleet * teamIds.size() && i < order.size(); i++) {
      int node = order.get(i);
      String teamId = teamIds.get(i % teamIds.size());
      Freighter freighter = new Freighter(teamId + "-H" + (i / teamIds.size() + 1), teamId, network.nodes().get(node), 0, "scenario");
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
    int rudder = BotHelm.rudder(freighter.heading(), freighter.turnVelocity(), freighter.speed(), desired);
    int engine = now < freighter.underFireUntil ? ENGINE_FULL : freighter.cruiseOrder;
    // Cheap safety: stop for a ship close ahead, or when the bow would run onto land.
    if (!trafficClear(freighter, ships)
        || navigation.isShipMovementBlocked(freighter, freighter.position(), freighter.heading(), Math.max(1, freighter.speed()), world))
      engine = ENGINE_STOP;
    freighter.applyCommand(engine, rudder);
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
      LinkedList<Vector2> path = new LinkedList<>();
      for (Integer node = to; node != null && node != from; node = previous.get(node)) path.addFirst(network.nodes().get(node));
      lane.addAll(path);
    }
    freighter.lane = List.copyOf(lane);
    freighter.laneIndex = 0;
    freighter.laneOffset = (random.nextDouble() * 2 - 1) * MAX_LANE_OFFSET;
    freighter.cruiseOrder = random.nextInt(3) == 0 ? ENGINE_TWO_THIRDS : ENGINE_HALF;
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
    List<Vector2> candidates = new ArrayList<>();
    for (double x = minX; x <= maxX; x += GRID_STEP)
      for (double z = minZ; z <= maxZ; z += GRID_STEP) {
        Vector2 point = new Vector2(x, z);
        if (openWater(point, NODE_CLEARANCE, world)) candidates.add(point);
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
    List<List<Integer>> links = new ArrayList<>();
    for (int i = 0; i < nodes.size(); i++) links.add(new ArrayList<>());
    for (int i = 0; i < nodes.size(); i++) {
      final int from = i;
      List<Integer> byDistance = new ArrayList<>();
      for (int j = 0; j < nodes.size(); j++) if (j != i) byDistance.add(j);
      byDistance.sort(Comparator.comparingDouble(j -> nodes.get(j).distanceTo(nodes.get(from))));
      int added = 0;
      for (int j : byDistance) {
        if (added >= LINKS_PER_NODE) break;
        if (links.get(i).contains(j)) { added++; continue; }
        if (!laneClear(nodes.get(i), nodes.get(j), world)) continue;
        links.get(i).add(j);
        links.get(j).add(i);
        added++;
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

  private static boolean laneClear(Vector2 from, Vector2 to, WorldMap world) {
    double heading = bearing(from, to);
    Vector2 right = new Vector2(Math.cos(heading), -Math.sin(heading));
    double length = from.distanceTo(to);
    int steps = Math.max(1, (int) Math.ceil(length / 25));
    for (int i = 0; i <= steps; i++) {
      Vector2 point = from.add(to.subtract(from).scale((double) i / steps));
      for (double side : new double[] {-LANE_HALF_WIDTH, 0, LANE_HALF_WIDTH})
        if (isLand(point.add(right.scale(side)), world)) return false;
    }
    return true;
  }

  /** Land including the shallow margin ships may not enter: the same test the hull probes use. */
  private static boolean isLand(Vector2 point, WorldMap world) {
    return LandGeometry.isBlocked(point, world);
  }
}
