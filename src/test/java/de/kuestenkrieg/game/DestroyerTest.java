package de.kuestenkrieg.game;

import static org.junit.jupiter.api.Assertions.*;

import de.kuestenkrieg.webapp.account.Account;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Test;

class DestroyerTest {
  private final GameStateService game = new GameStateService(new DefaultGameSetupFactory(new WorldMapService()),
      new RadarService(), new NavigationService(), TestGameConfigService.defaults());
  private final SeaBattlePlayerRegistry players = new SeaBattlePlayerRegistry();
  private final CrewService crew = new CrewService(game, players);

  private VehicleSnapshot own(String player) {
    return game.snapshot().ships().stream().filter(s -> player.equals(s.controlledBy())).findFirst().orElseThrow();
  }

  @Test
  void chosenDestroyerIsCrewedAndKeepsItsTypeWhenTheBridgeSteers() {
    String captain = crew.startOwnShip(new Account("cap", "Captain", "CAP", "light", null), "destroyer");
    var ship = own(captain);
    assertEquals("destroyer", ship.vehicleType());
    assertTrue(crew.managed(captain));
    assertEquals(0, ship.flakYaw(), 1e-9, "Forward flak rests facing forward, not at the bridge");
    var view = crew.view(captain);
    var motion = new PlayerStateUpdate(captain, "light", ship.x(), ship.z(), ship.heading(), 3,
        0, 4, 0, 1, false, "torpedo-boat", 0, 0, null, null, null, null);
    crew.motion(new CrewService.Command(captain, view.shipId(), view.revision(), "bridge", motion, null, null));
    assertEquals("destroyer", own(captain).vehicleType(), "The crew drives its own type, not the request's");
  }

  private CrewService.Command command(String player, String station, FlakFireRequest shot) {
    var v = crew.view(player);
    return new CrewService.Command(player, v.shipId(), v.revision(), station, null, shot, null);
  }

  private FlakFireRequest shot(String player, double yaw) {
    var ship = own(player);
    return new FlakFireRequest(player, "light", ship.id(), ship.x(), 3, ship.z(), 0, 0, 400, yaw, 0.1);
  }

  @Test
  void aloneTheCaptainCanTakeEveryDestroyerGunAndEachGunFiresOnItsOwn() {
    String captain = crew.startOwnShip(new Account("cap", "Captain", "CAP", "light", null), "destroyer");
    for (String station : List.of("flak", "cannon", "lookout", "cannon-aft", "flak-aft", "cannon-mid", "bridge"))
      assertEquals(station, crew.switchStation(command(captain, station, null)).station());
    var aims = own(captain).extraGunAims();
    assertEquals(List.of(3.142, 0.0, 3.142, 0.12, 1.571, 0.0), aims,
        "The aft guns rest astern, the aft flak raised clear of the deckhouse, the mid cannon abeam");

    crew.switchStation(command(captain, "cannon-aft", null));
    crew.fire(command(captain, "cannon-aft", shot(captain, 2.5)), "cannon");
    assertEquals(2.5, own(captain).extraGunAims().get(0), 1e-3, "The aft cannon fires and keeps its own aim");
    assertEquals(0, own(captain).cannonYaw(), 1e-9, "The forward cannon is not moved");
    crew.switchStation(command(captain, "cannon", null));
    crew.fire(command(captain, "cannon", shot(captain, 0.4)), "cannon");
    assertEquals(0.4, own(captain).cannonYaw(), 1e-3, "The forward cannon reloads separately from the aft cannon");

    crew.switchStation(command(captain, "cannon-mid", null));
    crew.fire(command(captain, "cannon-mid", shot(captain, -1.2)), "cannon");
    assertEquals(-1.2, own(captain).extraGunAims().get(4), 1e-3, "The mid cannon fires on its own, over either side");
    assertEquals(0.4, own(captain).cannonYaw(), 1e-3, "The forward cannon is not moved");
  }

  @Test
  void theCaptainsStationTellsTheBotGunnersWhichGunToLeave() throws Exception {
    String captain = crew.startOwnShip(new Account("cap", "Captain", "CAP", "light", null), "destroyer");
    String shipId = crew.view(captain).shipId();
    assertEquals(java.util.Set.of("bridge"), crewedGuns(shipId), "On the bridge: the bots man every gun");
    crew.switchStation(command(captain, "cannon-aft", null));
    assertEquals(java.util.Set.of("cannon-aft"), crewedGuns(shipId), "The captain takes the aft cannon from its bot");
    crew.join(captain, new Account("g1", "Gunner", "G1", "light", null));
    assertEquals(java.util.Set.of("cannon-aft", "bridge"), crewedGuns(shipId), "A joiner takes a post from a bot");
    var gunner = crew.members(captain).stream().filter(m -> !m.playerId().equals(captain)).findFirst().orElseThrow();
    crew.leave(gunner.playerId());
    assertEquals(java.util.Set.of("cannon-aft"), crewedGuns(shipId), "The bot takes the post back when the gunner leaves");
  }

  @SuppressWarnings("unchecked")
  private java.util.Set<String> crewedGuns(String shipId) throws Exception {
    var field = GameStateService.class.getDeclaredField("session");
    field.setAccessible(true);
    var crewed = GameSession.class.getDeclaredField("crewedBotGunsByShipId");
    crewed.setAccessible(true);
    var map = (java.util.Map<String, java.util.Set<String>>) crewed.get(field.get(game));
    return map.getOrDefault(shipId, java.util.Set.of());
  }

  @Test
  void eachShotNamesTheDestroyerGunThatFiredIt() {
    String captain = crew.startOwnShip(new Account("cap", "Captain", "CAP", "light", null), "destroyer");
    for (String station : List.of("cannon-aft", "cannon", "cannon-mid", "flak-aft", "flak")) {
      crew.switchStation(command(captain, station, null));
      crew.fire(command(captain, station, shot(captain, 1.6)), station.startsWith("cannon") ? "cannon" : "flak");
    }
    assertEquals(List.of("cannon-aft", "cannon", "cannon-mid", "flak-aft", "flak"),
        game.snapshot().weaponShots().stream().map(FlakProjectileSnapshot::mount).toList(),
        "Browsers put flash, smoke and recoil at the gun the server names, not at a guessed one");
  }

  @Test
  void aDestroyerTakesSevenAndATorpedoBoatFour() {
    String captain = crew.startOwnShip(new Account("cap", "Captain", "CAP", "light", null), "destroyer");
    for (int i = 1; i < 7; i++) crew.join(captain, new Account("g" + i, "Gunner" + i, "G" + i, "light", null));
    assertEquals(7, crew.members(captain).stream().map(CrewService.Member::station).distinct().count());
    assertThrows(IllegalArgumentException.class, () -> crew.join(captain, new Account("g7", "Gunner7", "G7", "light", null)));

    String skipper = crew.startOwnShip(new Account("tb", "Skipper", "TB", "light", null), "torpedo-boat");
    assertThrows(IllegalArgumentException.class, () -> crew.switchStation(command(skipper, "cannon-aft", null)));
  }

  @Test
  void destroyerRunsAtTheSurfacedSubmarinesSpeed() {
    var destroyer = new Destroyer("dd", "light", new Vector2(0, 0), 0, "bot");
    var submarine = new Submarine("u", "light", new Vector2(0, 0), 0, "bot");
    assertEquals(13.5, destroyer.maxSpeed(), 1e-9);
    assertEquals(submarine.maxReverseSpeed(), destroyer.maxReverseSpeed(), 1e-9);
  }

  @Test
  void destroyerHullIsLongerThanATorpedoBoatHull() throws Exception {
    var setup = new GameSetup("destroyer-hull", new WorldMap(1, List.of()), List.of(new FleetSetup("light", List.of(
        new VehicleSetup("dd", "light", new Vector2(0, 0), 0, "bot", 2, 0, 9999, "destroyer", 0),
        new VehicleSetup("tb", "light", new Vector2(500, 0), 0, "bot", 2, 0, 9999, "torpedo-boat", 0)))), List.of());
    var session = new GameSession(setup, 1, false, (situation, tick, goals) -> {}, BotTargetSelection.standard());
    Vehicle destroyer = session.calculationShips().get(0), boat = session.calculationShips().get(1);
    assertInstanceOf(Destroyer.class, destroyer);
    Method hits = GameSession.class.getDeclaredMethod("pointHitsShipHull", Vector2.class, Vehicle.class, double.class);
    hits.setAccessible(true);
    double scale = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    // 6.5 model units ahead: still the destroyer's forecastle, already beyond a torpedo boat's bow.
    assertTrue((boolean) hits.invoke(session, new Vector2(0, 6.5 * scale), destroyer, 0.0));
    assertFalse((boolean) hits.invoke(session, new Vector2(500, 6.5 * scale), boat, 0.0));
    assertTrue((boolean) hits.invoke(session, new Vector2(0, -6.3 * scale), destroyer, 0.0));
    assertTrue((boolean) hits.invoke(session, new Vector2(0.95 * scale, 0), destroyer, 0.0));
    assertFalse((boolean) hits.invoke(session, new Vector2(500 + 0.95 * scale, 0), boat, 0.0));
  }
}
