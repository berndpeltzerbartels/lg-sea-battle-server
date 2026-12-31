package de.kuestenkrieg.game;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FreighterTest {

  @Test
  void theDefaultMapHasASpreadLaneNetworkClearOfLand() {
    WorldMap world = new DefaultGameSetupFactory(new WorldMapService()).defaultSetup().worldMap();
    FreighterTraffic.Network network = FreighterTraffic.buildNetwork(world);
    assertTrue(network.nodes().size() >= 15, "lane points: " + network.nodes().size());
    // Lanes in the north and the south of the map, not only in one open stretch of sea.
    assertTrue(network.nodes().stream().filter(p -> p.z() > 1000).count() >= 3, "northern lane points");
    assertTrue(network.nodes().stream().filter(p -> p.z() < -1000).count() >= 3, "southern lane points");
    for (int i = 0; i < network.nodes().size(); i++) {
      assertFalse(network.links().get(i).isEmpty(), "every lane point is linked: " + network.nodes().get(i));
      assertEquals(0, LandGeometry.terrainHeightAt(network.nodes().get(i), world), 1e-9);
    }
  }

  @Test
  void eachFleetSailsThreeFreightersThatMoveAndStayOffTheLand() {
    GameSession session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).defaultSetup());
    var radar = new RadarService();
    var navigation = new NavigationService();
    Map<String, VehicleSnapshot> start = new HashMap<>();
    for (VehicleSnapshot ship : session.snapshot().ships())
      if (Freighter.TYPE.equals(ship.vehicleType())) start.put(ship.id(), ship);
    assertEquals(6, start.size(), "three per fleet: " + start.keySet());
    assertEquals(3, start.values().stream().filter(s -> s.teamId().equals("light")).count());
    assertTrue(start.values().stream().allMatch(s -> "scenario".equals(s.controlledBy()) && s.hullTilt() != null));

    long overLand = 0, samples = 0;
    for (int tick = 0; tick < 1200; tick++) {
      session.update(.1, radar, navigation, session.worldMap());
      if (tick % 10 != 0) continue;
      for (Vehicle v : session.calculationShips()) {
        if (!(v instanceof Freighter) || !"active".equals(v.state())) continue;
        samples++;
        if (BotGroundingTest.hullOverLand(v, session.worldMap())) overLand++;
      }
    }
    int moved = 0;
    for (VehicleSnapshot ship : session.snapshot().ships()) {
      VehicleSnapshot before = start.get(ship.id());
      if (before != null && "active".equals(ship.state())
          && Math.hypot(ship.x() - before.x(), ship.z() - before.z()) > 300) moved++;
    }
    System.out.printf(Locale.ROOT, "Freighters: %d of 6 moved over 300 in two minutes, hull over land %d of %d samples%n",
        moved, overLand, samples);
    assertTrue(moved >= 4, "freighters travel their lanes: " + moved);
    assertTrue(overLand * 100 <= samples, "freighters keep off the land: " + overLand + " of " + samples);
  }

  @Test
  void hullHitsListTowardTheHitSideAndSettleByBowOrStern() {
    Freighter freighter = new Freighter("light-H1", "light", new Vector2(0, 0), 0, "scenario");
    assertFalse(freighter.takeHullHit(7, 1.2), "starboard, forward");
    assertEquals(Freighter.HEEL_PER_HIT_DEGREES, freighter.heelDegrees(), 1e-9);
    assertTrue(freighter.trimDegrees() > 0, "down by the bow");
    assertFalse(freighter.takeHullHit(-7, -1.2), "port, aft");
    assertEquals(0, freighter.heelDegrees(), 1e-9);
    assertEquals(0, freighter.trimDegrees(), .2);
  }

  @Test
  void fiveShellsOnOneSideOrSixInAllSinkIt() {
    Freighter oneSide = new Freighter("light-H1", "light", new Vector2(0, 0), 0, "scenario");
    for (int i = 0; i < 4; i++) assertFalse(oneSide.takeHullHit(0, 1));
    assertTrue(oneSide.takeHullHit(0, 1), "20 degrees list");

    Freighter bothSides = new Freighter("light-H2", "light", new Vector2(0, 0), 0, "scenario");
    for (int i = 0; i < 5; i++) assertFalse(bothSides.takeHullHit(0, i % 2 == 0 ? 1 : -1));
    assertTrue(bothSides.takeHullHit(0, 1), "sixth hull hit");
  }

  @Test
  void respawnClearsTheList() {
    Freighter freighter = new Freighter("light-H1", "light", new Vector2(0, 0), 0, "scenario");
    freighter.takeHullHit(0, 1);
    freighter.resetSubtypeForRespawn();
    assertEquals(List.of(0.0, 0.0), freighter.hullTiltValue());
  }
}
