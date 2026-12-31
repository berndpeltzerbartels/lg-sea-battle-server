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
  void theDuelWithFreighterGivesThePlayerTheBoatAndBringsTheSunkFreighterBack() throws Exception {
    GameSession session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).setup("two-ship-duel-freighter", List.of()));
    session.assignPlayerVehicle("player-test-1", "light", "torpedo-boat");
    assertThrows(DuelSlotUnavailableException.class, () -> session.assignPlayerVehicle("player-test-2", "dark", "torpedo-boat"));
    Freighter freighter = (Freighter) session.calculationShips().stream().filter(v -> v instanceof Freighter).findFirst().orElseThrow();
    assertEquals("scenario", freighter.controlledBy());
    assertEquals("player-test-1", session.calculationShips().stream().filter(v -> v.id().equals("light-S1")).findFirst().orElseThrow().controlledBy());
    var radar = new RadarService();
    var navigation = new NavigationService();
    Vector2 start = freighter.position();
    for (int tick = 0; tick < 300; tick++) session.update(.1, radar, navigation, session.worldMap());
    assertTrue(freighter.position().distanceTo(start) > 20, "sails slowly: " + freighter.position());
    assertFalse(BotGroundingTest.hullOverLand(freighter, session.worldMap()));

    var sink = GameSession.class.getDeclaredMethod("sinkShip", Vehicle.class);
    sink.setAccessible(true);
    sink.invoke(session, freighter);
    assertEquals("sunk", freighter.state());
    int ticks = 0;
    for (; ticks < 600 && !"active".equals(freighter.state()); ticks++) session.update(.1, radar, navigation, session.worldMap());
    assertEquals("active", freighter.state(), "back after sinking");
    assertTrue(ticks * .1 >= WreckPhysics.DURATION, "not before its wreck has gone under: " + ticks * .1);
    assertTrue(freighter.position().distanceTo(new Vector2(195, -560)) < 1, "returns to its own start: " + freighter.position());
    assertEquals(GameRules.ENGINE_ONE_THIRD, freighter.engineOrder());
    assertEquals("scenario", freighter.controlledBy());
    assertEquals(List.of(0.0, 0.0), freighter.hullTiltValue());
  }

  @Test
  void aListingFreighterSinksOverItsLowSideFromItsListAndTrim() {
    Freighter freighter = new Freighter("light-H1", "light", new Vector2(0, 0), 0, "scenario");
    for (int hit = 0; hit < 3; hit++) freighter.takeHullHit(2, 3);
    assertTrue(freighter.heelDegrees() > 0, "starboard down");
    Wreck wreck = new Wreck("wreck-1", 0, freighter);
    assertEquals(-1, wreck.sinkSide(), "starboard down is negative roll in the renderer");
    WreckPhysics.Pose start = WreckPhysics.pose(wreck, 0);
    assertEquals(-Math.toRadians(freighter.heelDegrees()), start.roll(), 1e-9);
    assertEquals(Math.toRadians(freighter.trimDegrees()), start.pitch(), 1e-9);
    assertEquals(-1.57, WreckPhysics.pose(wreck, WreckPhysics.DURATION).roll(), 1e-9);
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
