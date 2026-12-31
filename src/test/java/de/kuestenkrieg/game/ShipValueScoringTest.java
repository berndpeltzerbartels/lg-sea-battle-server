package de.kuestenkrieg.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Points by ship value, only for the one who fired, and shared blame for a lost destroyer. */
class ShipValueScoringTest {

  @Test
  void shipsAreWorthByType() {
    assertEquals(1, GameSession.shipValue(new TorpedoBoat("t", "light", new Vector2(0, 0), 0, "bot")));
    assertEquals(2, GameSession.shipValue(new Freighter("f", "light", new Vector2(0, 0), 0, "scenario")));
    assertEquals(3, GameSession.shipValue(Vehicle.create("destroyer", "d", "light", new Vector2(0, 0), 0, "bot")));
    assertEquals(3, GameSession.shipValue(Vehicle.create("submarine", "s", "light", new Vector2(0, 0), 0, "bot")));
  }

  @Test
  void onlyTheGunnerWhoFiredEarnsTheHitNotTheCaptain() throws Exception {
    var session = new GameSession(setup("destroyer", "submarine"));
    session.crewedBotGuns("light-1", Map.of("player-cap", "bridge", "player-gun", "cannon"));
    assertEquals("player-gun", credit().invoke(session, "light-1", "player-gun"));
    assertEquals("player-cap", credit().invoke(session, "light-1", "player-cap"));
    assertEquals("bot", credit().invoke(session, "light-1", "bot"));

    sink().invoke(session, ship(session, "dark-1"), "player-gun");
    var snapshot = session.snapshot();
    assertEquals(3, snapshot.killsByPlayer().get("player-gun"), "an enemy submarine is worth 3");
    assertNull(snapshot.killsByPlayer().get("player-cap"), "steering alone earns nothing");
    assertEquals(3, snapshot.lossPointsByTeam().get("dark"));
    assertEquals(1, snapshot.destroyedShipsByTeam().get("dark"), "the fleet bar still counts ships");
  }

  @Test
  void aGunnerSinkingHisOwnColourLosesTwiceTheShipValue() throws Exception {
    var session = new GameSession(setup("destroyer", "submarine"));
    session.crewedBotGuns("light-1", Map.of("player-cap", "bridge", "player-gun", "cannon"));
    sink().invoke(session, ship(session, "light-2"), "player-gun");
    assertEquals(-2 * 3, session.snapshot().killsByPlayer().get("player-gun"), "own destroyer: -2 x 3");
  }

  @Test
  void aLostDestroyerCostsTheCaptainThreeAndEveryoneElseAboardOne() throws Exception {
    var session = new GameSession(setup("destroyer", "torpedo-boat"));
    session.crewedBotGuns("light-1", Map.of("player-cap", "bridge", "player-gun", "cannon", "player-look", "lookout"));
    sink().invoke(session, ship(session, "light-1"), null);
    var kills = session.snapshot().killsByPlayer();
    assertEquals(-3, kills.get("player-cap"));
    assertEquals(-1, kills.get("player-gun"));
    assertEquals(-1, kills.get("player-look"));
    assertEquals(3, session.snapshot().lossPointsByTeam().get("light"));
  }

  private static GameSetup setup(String ownType, String enemyType) {
    var light = List.of(
        new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "player-cap", 0, 0, 1e6, ownType, 0),
        new VehicleSetup("light-2", "light", new Vector2(0, 200), 0, "bot", 0, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(400, 30), Math.PI, "bot", 0, 0, 1e6, enemyType, 0));
    return new GameSetup("scoring", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0)));
  }

  private static Vehicle ship(GameSession session, String id) {
    return session.calculationShips().stream().filter(v -> v.id().equals(id)).findFirst().orElseThrow();
  }

  private static Method credit() throws Exception {
    Method m = GameSession.class.getDeclaredMethod("creditFor", String.class, String.class);
    m.setAccessible(true);
    return m;
  }

  private static Method sink() throws Exception {
    Method m = GameSession.class.getDeclaredMethod("sinkShip", Vehicle.class, String.class);
    m.setAccessible(true);
    return m;
  }
}
