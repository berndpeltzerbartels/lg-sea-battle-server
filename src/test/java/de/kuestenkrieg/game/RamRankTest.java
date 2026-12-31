package de.kuestenkrieg.game;

import static de.kuestenkrieg.game.GameRules.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Ramming by rank (freighter and destroyer, torpedo boat, surfaced submarine, periscope depth) and sinking
 * hulls: only a submarine is dragged down by one, every other ship is just stopped by it.
 */
class RamRankTest {
  private final RadarService radar = new RadarService();
  private final NavigationService navigation = new NavigationService();

  @Test
  void ranksFollowTheHullClasses() {
    GameSession session = duel("torpedo-boat", "freighter", 56, 9101);
    assertEquals(2, GameSession.hullRamRank(entity(session, "red-1")));
    assertEquals(1, GameSession.hullRamRank(entity(session, "blue-1")));
    assertEquals(1, GameSession.hullRamRank(entity(duel("destroyer", "submarine", 56, 9102), "red-1")));
    assertEquals(3, GameSession.hullRamRank(entity(duel("destroyer", "submarine", 56, 9102), "blue-1")));
  }

  @Test
  void aTorpedoBoatRammingAFreighterSideSinksItselfAndOnlyStopsTheFreighter() {
    GameSession session = duel("torpedo-boat", "freighter", 56, 9103);
    GameSnapshot snapshot = tickUntil(session, "red-1", "sunk", 24);
    assertEquals("sunk", find(snapshot, "red-1").state(), "the torpedo boat loses");
    assertEquals("active", find(snapshot, "blue-1").state(), "the freighter survives");
  }

  @Test
  void aDestroyerRammingATorpedoBoatSurvivesTheSinkingHullAndIsStoppedByIt() {
    GameSession session = duel("destroyer", "torpedo-boat", 56, 9104);
    GameSnapshot snapshot = tickUntil(session, "blue-1", "sunk", 24);
    assertEquals("sunk", find(snapshot, "blue-1").state());
    // Push on into the sinking boat for its whole sinking time.
    Vehicle destroyer = entity(session, "red-1");
    boolean stoppedAtWreck = false;
    for (double t = 0; t < WreckPhysics.DURATION + 2; t += .05) {
      if (destroyer.engineOrder() != ENGINE_FULL) destroyer.applyCommand(ENGINE_FULL, 0);
      session.update(.05, radar, navigation, session.worldMap());
      snapshot = session.snapshot();
      stoppedAtWreck |= snapshot.ramHits().stream().anyMatch(h -> "wreck-stop".equals(h.reason()) && "red-1".equals(h.shipId()));
      assertEquals("active", find(snapshot, "red-1").state(), "never dragged down, at " + t);
    }
    assertTrue(stoppedAtWreck, "the sinking hull stops the destroyer");
    assertTrue(snapshot.ramHits().stream().noneMatch(h -> "wreck-collision".equals(h.reason())));
  }

  @Test
  void aShipBackingAwayFromASinkingHullIsNotStopped() {
    GameSession session = duel("destroyer", "torpedo-boat", 56, 9105);
    tickUntil(session, "blue-1", "sunk", 24);
    Vehicle destroyer = entity(session, "red-1");
    for (double t = 0; t < 3; t += .05) {
      if (destroyer.engineOrder() != ENGINE_FULL_ASTERN) destroyer.applyCommand(ENGINE_FULL_ASTERN, 0);
      session.update(.05, radar, navigation, session.worldMap());
      assertTrue(session.snapshot().ramHits().stream()
          .noneMatch(h -> "wreck-stop".equals(h.reason()) && "red-1".equals(h.shipId()) && h.t() > 0), "backing off at " + t);
    }
    assertTrue(destroyer.speed() < -1, "it backs away: " + destroyer.speed());
  }

  @Test
  void twoSubmarinesAtPeriscopeDepthBothSinkWhenOneRamsTheOther() {
    double gap = RAM_BOW_OFFSET * TORPEDO_BOAT_MODEL_SCALE;
    GameSession session = new GameSession(new GameSetup("periscope-periscope-ram", new WorldMap(9106, List.of()),
        List.of(new FleetSetup("red", List.of(setup("red-1", "red", 0, -gap, "player-red", ENGINE_FULL, "submarine"))),
            new FleetSetup("blue", List.of(setup("blue-1", "blue", 0, 0, "player-blue", ENGINE_STOP, "submarine")))),
        List.of(new Vector2(0, -gap), new Vector2(0, 0))));
    session.updatePlayerState(new PlayerStateUpdate("player-red", "red", 0, -gap, 0, 5, 0, ENGINE_FULL, 0, 0, true,
        "submarine", -5.58, 0, null, null, null, null, "periscope"), navigation, session.worldMap());
    session.updatePlayerState(new PlayerStateUpdate("player-blue", "blue", 0, 0, Math.PI / 2, 0, 0, ENGINE_STOP, 0, 0, true,
        "submarine", -5.58, 0, null, null, null, null, "periscope"), navigation, session.worldMap());
    session.update(0, radar, navigation, session.worldMap());
    GameSnapshot snapshot = session.snapshot();
    assertEquals("sunk", find(snapshot, "red-1").state());
    assertEquals("sunk", find(snapshot, "blue-1").state());
  }

  @Test
  void aSinkingFreighterDragsDownASubmergedSubmarineUnderIt() {
    GameSession session = new GameSession(new GameSetup("freighter-wreck-crushes-submarine", new WorldMap(9107, List.of()),
        List.of(new FleetSetup("light", List.of(setup("light-S1", "light", 0, -40, "player-light", ENGINE_STOP, "torpedo-boat"))),
            new FleetSetup("dark", List.of(setup("dark-H1", "dark", 0, 0, "scenario", ENGINE_STOP, "freighter"),
                setup("dark-U1", "dark", 0, 0, "player-dark-sub", ENGINE_STOP, "submarine")))),
        List.of(new Vector2(0, -40), new Vector2(0, 0))));
    entity(session, "dark-U1").applyPlayerState(new PlayerStateUpdate("player-dark-sub", "dark", 0, 0, 0, 0, 0, ENGINE_STOP, 0, 0,
        false, "submarine", -19.26, 0, null, null, null, null, "submerged"), navigation, session.worldMap());
    session.fireTorpedo(new FireTorpedoRequest("player-light", "light"));
    GameSnapshot snapshot = tickUntil(session, "dark-H1", "sunk", 3);
    assertEquals("sunk", find(snapshot, "dark-H1").state());
    snapshot = tickUntil(session, "dark-U1", "sunk", 20);
    assertEquals("sunk", find(snapshot, "dark-U1").state());
  }

  private GameSession duel(String red, String blue, double distance, int seed) {
    return new GameSession(new GameSetup("ram-rank-" + seed, new WorldMap(seed, List.of()),
        List.of(new FleetSetup("red", List.of(setup("red-1", "red", 0, 0, Math.PI / 2, "scenario", ENGINE_FULL, red))),
            new FleetSetup("blue", List.of(setup("blue-1", "blue", distance, 0, 0, "scenario", ENGINE_STOP, blue)))),
        List.of(new Vector2(0, 0), new Vector2(distance, 0))));
  }

  private static VehicleSetup setup(String id, String team, double x, double z, String controller, int engine, String type) {
    return setup(id, team, x, z, 0, controller, engine, type);
  }

  private static VehicleSetup setup(String id, String team, double x, double z, double heading, String controller, int engine, String type) {
    return new VehicleSetup(id, team, new Vector2(x, z), MathSupport.normalizeAngle(heading), controller, engine, 0, 99, type, 0);
  }

  private GameSnapshot tickUntil(GameSession session, String id, String state, double seconds) {
    GameSnapshot snapshot = session.snapshot();
    for (double t = 0; t < seconds; t += .05) {
      session.update(.05, radar, navigation, session.worldMap());
      snapshot = session.snapshot();
      if (state.equals(find(snapshot, id).state())) return snapshot;
    }
    return snapshot;
  }

  private static VehicleSnapshot find(GameSnapshot snapshot, String id) {
    return snapshot.ships().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
  }

  private static Vehicle entity(GameSession session, String id) {
    return session.calculationShips().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
  }
}
