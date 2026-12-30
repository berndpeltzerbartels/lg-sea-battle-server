package de.kuestenkrieg.game;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * How often bot hulls lie over land and how often bots stick, on the default map over five game
 * minutes. The hull is the real outline, scaled like the client. With probes in model units instead
 * of the drawn scale, 2.6 % of all ship ticks had part of the hull over land (the destroyer 10 %).
 */
class BotGroundingTest {
  private static final int TICKS = 3000;

  @Test
  void measureGrounding() {
    {
      var setup = new DefaultGameSetupFactory(new WorldMapService()).defaultSetup();
      var session = new GameSession(setup);
      session.configureRound(GameMode.ENDLESS, () -> Map.of("light", 1, "dark", 1));
      var radar = new RadarService();
      var navigation = new NavigationService();
      long overLandTicks = 0, shipTicks = 0, stuckEvents = 0;
      Map<String, Integer> slowTicks = new HashMap<>();
      Map<String, Long> overLandByType = new HashMap<>();
      long nanos = 0;
      for (int tick = 0; tick < TICKS; tick++) {
        long start = System.nanoTime();
        session.update(.1, radar, navigation, session.worldMap());
        nanos += System.nanoTime() - start;
        for (Vehicle v : session.calculationShips()) {
          if (!"active".equals(v.state()) || v.isScoutPlane() || v.isSubmarine() && v.y() < -1) continue;
          shipTicks++;
          if (hullOverLand(v, session.worldMap())) {
            overLandTicks++;
            overLandByType.merge(v.vehicleType(), 1L, Long::sum);
          }
          boolean slow = Math.abs(v.speed()) < .3 && v.engineOrder() > 3;
          int count = slow ? slowTicks.merge(v.id(), 1, Integer::sum) : 0;
          if (!slow) slowTicks.remove(v.id());
          if (count == 30) stuckEvents++; // three seconds without way under ahead orders
        }
      }
      System.out.printf(Locale.ROOT,
          "Grounding: hull over land %.2f%% of ship ticks (%s), stuck events %d, avg tick %.3fms%n",
          100.0 * overLandTicks / shipTicks, overLandByType, stuckEvents, nanos / 1e6 / TICKS);
      // The fleets start shuffled at random, so the figures vary from run to run (0 to 0.2 % seen).
      assertTrue(overLandTicks * 200 < shipTicks, "Hulls stay off the land: " + overLandByType);
      assertTrue(stuckEvents <= 3, "Bots do not stick at the coast: " + stuckEvents);
    }
  }

  /** Bow tip, stern, and both sides at five stations along the hull, at the client's scale. */
  static boolean hullOverLand(Vehicle v, WorldMap world) {
    HullProfile hull = HullProfile.of(v);
    double s = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    double h = v.heading();
    double fx = Math.sin(h), fz = Math.cos(h), rx = Math.cos(h), rz = -Math.sin(h);
    for (int i = 0; i <= 4; i++) {
      double forward = hull.sternZ() + (hull.bowZ() - hull.sternZ()) * i / 4;
      double half = i == 0 || i == 4 ? 0 : halfWidth(hull, forward);
      for (double side : new double[] {-half, half}) {
        double x = v.position().x() + (fx * forward + rx * side) * s;
        double z = v.position().z() + (fz * forward + rz * side) * s;
        if (LandGeometry.terrainHeightAt(new Vector2(x, z), world) > 0.05) return true;
        if (half == 0) break;
      }
    }
    return false;
  }

  private static double halfWidth(HullProfile hull, double forward) {
    double[][] w = hull.topHalfWidths();
    for (int i = 1; i < w.length; i++)
      if (forward <= w[i][0]) {
        double t = (forward - w[i - 1][0]) / (w[i][0] - w[i - 1][0]);
        return w[i - 1][1] + (w[i][1] - w[i - 1][1]) * t;
      }
    return w[w.length - 1][1];
  }
}
