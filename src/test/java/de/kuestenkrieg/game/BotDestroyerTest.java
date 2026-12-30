package de.kuestenkrieg.game;

import static org.junit.jupiter.api.Assertions.*;

import de.kuestenkrieg.webapp.account.Account;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BotDestroyerTest {
  private final GameStateService game = new GameStateService(new DefaultGameSetupFactory(new WorldMapService()),
      new RadarService(), new NavigationService(), TestGameConfigService.defaults());
  private final SeaBattlePlayerRegistry players = new SeaBattlePlayerRegistry();
  private final CrewService crew = new CrewService(game, players);

  private List<VehicleSnapshot> botDestroyers(String team) {
    return game.crewableBotShips().stream().filter(s -> s.teamId().equals(team)).toList();
  }

  private VehicleSnapshot ship(String id) {
    return game.snapshot().ships().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
  }

  private CrewService.Command command(String player, String station, FlakFireRequest shot) {
    var v = crew.view(player);
    return new CrewService.Command(player, v.shipId(), v.revision(), station, null, shot, null);
  }

  @Test
  void eachColourHasOneBotDestroyerThatNobodyTakesOver() {
    game.activateTeam("light");
    game.activateTeam("dark");
    assertEquals(1, botDestroyers("light").size());
    assertEquals(1, botDestroyers("dark").size());
    String destroyer = botDestroyers("light").get(0).id();
    for (int i = 0; i < 6; i++) {
      String player = crew.startOwnShip(new Account("acc" + i, "P" + i, "P" + i, "light", null), "destroyer");
      var own = game.snapshot().ships().stream().filter(s -> player.equals(s.controlledBy())).findFirst().orElseThrow();
      assertNotEquals(destroyer, own.id(), "A player's own destroyer is another hull");
    }
    assertEquals("bot", ship(destroyer).controlledBy());
    assertEquals(1, botDestroyers("light").size(), "Players' own destroyers do not count as the bot destroyer");
  }

  @Test
  void aGunnerJoiningAfterEverybodyLeftStartsANewRound() {
    game.activateTeam("light");
    String shipId = botDestroyers("light").get(0).id();
    game.finishIfNoPlayers();
    assertEquals("finished", game.snapshot().state());
    var view = crew.joinBotShip(shipId, new Account("g1", "Gunner", "GUN", "light", null));
    assertEquals("running", game.snapshot().state(), "Coming aboard starts the round again, as with an own ship");
    String gunner = view.members().get(0).playerId();
    var s = ship(view.shipId());
    assertEquals("active", s.state());
    assertEquals("cannon", crew.switchStation(command(gunner, "cannon", null)).station());
    double yaw = s.heading() + 0.5;
    crew.fire(command(gunner, "cannon", new FlakFireRequest(gunner, "light", s.id(), s.x(), 3, s.z(),
        Math.sin(yaw) * 400, 0, Math.cos(yaw) * 400, 0.5, 0)), "cannon");
    assertEquals(1, game.snapshot().weaponShots().size(), "The gunner's commands are accepted again");
  }

  @Test
  void gunnersJoinWithoutConsentTakeAFreeGunButNeverTheBridge() {
    game.activateTeam("light");
    String shipId = botDestroyers("light").get(0).id();
    var first = crew.joinBotShip(shipId, new Account("g1", "Gunner", "GUN", "light", null));
    String gunner = first.members().get(0).playerId();
    assertEquals(shipId, first.shipId());
    assertEquals("flak", first.station(), "The first free post; the bridge stays with the bot");
    assertEquals("bot", ship(shipId).controlledBy(), "The bot keeps steering");
    assertThrows(IllegalArgumentException.class, () -> crew.switchStation(command(gunner, "bridge", null)));

    assertEquals("cannon", crew.switchStation(command(gunner, "cannon", null)).station());
    var s = ship(shipId);
    double yaw = s.heading() + 0.5;
    crew.fire(command(gunner, "cannon", new FlakFireRequest(gunner, "light", shipId, s.x(), 3, s.z(),
        Math.sin(yaw) * 400, 0, Math.cos(yaw) * 400, 0.5, 0)), "cannon");
    var fired = game.snapshot().weaponShots().stream().filter(p -> shipId.equals(p.shipId())).toList();
    assertEquals(1, fired.size(), "The gunner fires the bot destroyer's cannon");
    assertEquals(gunner, fired.get(0).shooterPlayerId());

    for (int i = 2; i <= 6; i++) crew.joinBotShip(shipId, new Account("g" + i, "G" + i, "G" + i, "light", null));
    assertTrue(crew.botShipFull(shipId), "Six places beside the bot's bridge");
    assertThrows(IllegalArgumentException.class,
        () -> crew.joinBotShip(shipId, new Account("g7", "G7", "G7", "light", null)));
    assertEquals(6, crew.botShipMembers(shipId).size());
    crew.leave(gunner);
    assertFalse(crew.botShipFull(shipId), "A place is free again when a gunner leaves");
  }

  @Test
  void aGunnerAloneKeepsTheWorldRunning() {
    game.activateTeam("light");
    String shipId = botDestroyers("light").get(0).id();
    var view = crew.joinBotShip(shipId, new Account("g1", "Gunner", "GUN", "light", null));
    game.connectPlayer(view.members().get(0).playerId());
    double before = game.snapshot().t();
    for (int i = 0; i < 30; i++) game.tick(0.1);
    long moving = game.snapshot().ships().stream().filter(s -> Math.abs(s.speed()) > 0.1).count();
    assertTrue(moving > 10, "Bots move although the only person steers nothing: " + moving);
    assertTrue(game.snapshot().t() > before + 2.5);
  }

  @Test
  void freeGunsFireAtAnEnemyInRangeAndLeaveCrewedGunsToTheirGunner() {
    var session = new GameSession(duel());
    var destroyer = (Destroyer) session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
    var enemy = session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
    var order = BotDestroyerGunnery.salvoOrder(session, destroyer, enemy, Set.of(), 0);
    // Enemy abeam to starboard: the forward, aft and mid cannons all bear.
    assertEquals(Set.of("cannon", "cannon-aft", "cannon-mid"), order.keySet(), "No shot through the own superstructure, flak kept for aircraft");
    var times = order.values().stream().mapToDouble(Double::doubleValue).sorted().toArray();
    assertEquals(0, times[0], 1e-9, "The first gun fires at once");
    for (int i = 1; i < times.length; i++) {
      double gap = times[i] - times[i - 1];
      assertTrue(gap >= BotDestroyerGunnery.SALVO_STAGGER_MIN && gap <= BotDestroyerGunnery.SALVO_STAGGER_MAX,
          "The others follow one after another: " + java.util.Arrays.toString(times));
    }
    assertFalse(BotDestroyerGunnery.salvoOrder(session, destroyer, enemy, Set.of("cannon"), 0).containsKey("cannon"),
        "A crewed gun is left to its gunner");

    BotDestroyerGunnery.fire(session, destroyer, enemy, Set.of(), List.of(destroyer, enemy));
    assertTrue(session.snapshot().weaponShots().isEmpty(), "From rest the guns must come round before they fire");
    var shots = new java.util.LinkedHashMap<String, FlakProjectileSnapshot>();
    double[] previous = destroyer.gunAim("cannon");
    for (int tick = 1; tick <= 60; tick++) {
      session.updateIdle(.1, new RadarService(), new NavigationService(), session.worldMap());
      BotDestroyerGunnery.fire(session, destroyer, enemy, Set.of(), List.of(destroyer, enemy));
      double[] aim = destroyer.gunAim("cannon");
      double turned = Math.abs(MathSupport.normalizeAngle(aim[0] - previous[0]));
      assertTrue(turned <= BotDestroyerGunnery.CANNON_YAW.top() * .1 + 1e-9, "A cannon turns no faster than a gunner can turn it");
      if (tick == 1) assertTrue(turned <= BotDestroyerGunnery.CANNON_YAW.speed(.1) * .1 + 1e-9, "It starts slowly, as a held key does");
      previous = aim;
      session.snapshot().weaponShots().forEach(shot -> shots.putIfAbsent(shot.id(), shot));
    }
    var fired = shots.values().stream().map(FlakProjectileSnapshot::mount).toList();
    // The mid cannon rests abeam, nearest the bearing: it comes round first (and its shell sinks the target here).
    assertEquals("cannon-mid", fired.get(0), fired.toString());
    double firstShot = shots.values().stream().mapToDouble(FlakProjectileSnapshot::firedAt).min().orElseThrow();
    assertTrue(firstShot >= 1.0, "Coming round from rest takes time: " + firstShot);
  }

  @Test
  void theAdminValuesSetTheGunnersRangeAndTraverse() {
    var base = de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig.defaults();
    var slow = new de.kuestenkrieg.webapp.gameconfig.DestroyerBotConfig(700, 520, .008, .025, 4, 1.5, .5, .7);
    var halfSpeed = new GameSession(duel(), () -> new de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig(
        base.torpedoBoatBot(), base.submarineBot(), base.fleetSize(), slow));
    var full = new GameSession(duel());
    double[] turned = new double[2];
    int i = 0;
    for (var session : List.of(full, halfSpeed)) {
      var destroyer = (Destroyer) session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
      var enemy = session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
      double start = destroyer.gunAim("cannon")[0];
      for (int tick = 0; tick < 10; tick++) {
        session.updateIdle(.1, new RadarService(), new NavigationService(), session.worldMap());
        BotDestroyerGunnery.fire(session, destroyer, enemy, Set.of(), List.of(destroyer, enemy));
      }
      turned[i++] = Math.abs(MathSupport.normalizeAngle(destroyer.gunAim("cannon")[0] - start));
    }
    assertTrue(turned[0] > 0, "The bow cannon comes round");
    assertEquals(turned[0] / 2, turned[1], turned[0] * .05, "Factor 0.5 turns the guns at half the human speed");

    var shortRange = new de.kuestenkrieg.webapp.gameconfig.DestroyerBotConfig(300, 520, .008, .025, 4, 1.5, 1, .7);
    var blind = new GameSession(duel(), () -> new de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig(
        base.torpedoBoatBot(), base.submarineBot(), base.fleetSize(), shortRange));
    var destroyer = (Destroyer) blind.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
    var enemy = blind.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
    for (int tick = 0; tick < 60; tick++) {
      blind.updateIdle(.1, new RadarService(), new NavigationService(), blind.worldMap());
      BotDestroyerGunnery.fire(blind, destroyer, enemy, Set.of(), List.of(destroyer, enemy));
    }
    assertTrue(blind.snapshot().weaponShots().isEmpty(), "An enemy 400 away is out of a 300 cannon range");
    assertThrows(IllegalArgumentException.class,
        () -> new de.kuestenkrieg.webapp.gameconfig.DestroyerBotConfig(700, 520, .008, .025, 4, 1.5, 1.2, .7),
        "Bot guns never turn faster than a human");
  }

  @Test
  void botsManTheFreeGunsOfAPlayersDestroyerAndYieldTheGunThePlayerTakes() throws Exception {
    var free = firedMounts(Map.of("player-cap", "bridge"));
    assertTrue(free.contains("cannon-mid"), "With the captain on the bridge a bot fires the mid cannon: " + free);
    var taken = firedMounts(Map.of("player-cap", "cannon-mid"));
    assertFalse(taken.contains("cannon-mid"), "The gun the captain stands at is the captain's: " + taken);
    assertFalse(taken.isEmpty(), "The other guns keep firing: " + taken);

    var session = new GameSession(playerDuel());
    var credit = GameSession.class.getDeclaredMethod("creditFor", String.class, String.class);
    credit.setAccessible(true);
    assertEquals("bot", credit.invoke(session, "light-1", "bot"), "A bot gunner's hit is not the captain's own");
    assertEquals("player-cap", credit.invoke(session, "light-1", "player-cap"), "The captain's own hit stays the captain's");
  }

  /** Mounts the bots fire from the player's destroyer within eight seconds, with these people at their stations. */
  private static Set<String> firedMounts(Map<String, String> stations) {
    var session = new GameSession(playerDuel());
    session.crewedBotGuns("light-1", stations);
    var fired = new java.util.TreeSet<String>();
    for (int tick = 0; tick < 80; tick++) {
      session.update(.1, new RadarService(), new NavigationService(), session.worldMap());
      session.snapshot().weaponShots().stream().filter(shot -> "light-1".equals(shot.shipId()))
          .forEach(shot -> { assertEquals("bot", shot.shooterPlayerId()); fired.add(shot.mount()); });
    }
    return fired;
  }

  private static GameSetup playerDuel() {
    var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "player-cap", 0, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(400, 30), Math.PI, "bot", 6, 0, 1e6, "torpedo-boat", 0));
    return new GameSetup("player-destroyer-duel", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0)));
  }

  @Test
  void theCannonLeadsAMovingTargetSoTheShellMeetsIt() {
    var session = new GameSession(duel());
    var destroyer = session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
    var enemy = session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
    int hits = 0;
    for (int i = 0; i < 40; i++) {
      var shot = BotDestroyerGunnery.shot(destroyer, "cannon-mid", enemy, false, i).orElseThrow();
      double speed = Math.hypot(shot.vx(), shot.vz());
      double t = Math.hypot(enemy.position().x() - shot.x(), enemy.position().z() - shot.z()) / speed;
      double ex = enemy.position().x() + Math.sin(enemy.heading()) * enemy.speed() * t;
      double ez = enemy.position().z() + Math.cos(enemy.heading()) * enemy.speed() * t;
      double miss = Math.hypot(shot.x() + shot.vx() * t - ex, shot.z() + shot.vz() * t - ez);
      if (miss < 7.2 * GameRules.TORPEDO_BOAT_MODEL_SCALE) hits++;
    }
    assertTrue(hits >= 25, "Most shells land on the hull, not all: " + hits);
  }

  @Test
  void theBotDestroyerRunsAcrossTheBearingAtGunRange() {
    var navigation = new WaterBotNavigation();
    var destroyer = new Destroyer("d", "light", new Vector2(0, 0), 0.6, "bot");
    assertEquals(0, navigation.gunneryHeading(destroyer, new Vector2(400, 0)), 1e-9,
        "Broadside on at 400: across the bearing, on the side nearer the current course");
    assertEquals(Math.PI / 2 - Math.toRadians(25), navigation.gunneryHeading(destroyer, new Vector2(900, 0)), 1e-9,
        "Far away it closes in at an angle");
    var steady = new Destroyer("s", "light", new Vector2(0, 0), 0.1, "bot");
    assertEquals(0.1, navigation.gunneryHeading(steady, new Vector2(400, 0)), 1e-9, "A small error keeps the straight line");
  }

  @Test
  void noSalvoIntoAHill() {
    var hill = new Landmass("island", "hill", 200, 15, 40, 40, 40, 40, 48, 48, null, 3, null, null, null, List.of(), List.of(), List.of());
    var setup = duel();
    var session = new GameSession(new GameSetup(setup.id(), new WorldMap(9801, List.of(hill)), setup.fleets(), setup.respawnCandidates()));
    var destroyer = (Destroyer) session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
    var enemy = session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
    double top = LandGeometry.terrainHeightAt(new Vector2(200, 15), session.worldMap());
    assertTrue(top > 4, "The hill stands in the line of fire: " + top);
    assertFalse(BotDestroyerGunnery.clearSight(destroyer, enemy, session.worldMap()));
    BotDestroyerGunnery.fire(session, destroyer, enemy, Set.of(), List.of(destroyer, enemy));
    assertTrue(session.snapshot().weaponShots().isEmpty(), "Behind the hill: hold fire");
  }

  @Test
  void aPeriscopeDrawsFireOnlyWhereTheGunnersCanReallySeeIt() {
    assertTrue(periscopeSighted(0, 25), "A slow periscope close ahead is seen");
    assertFalse(periscopeSighted(0, 60), "Creeping at 60 it stays unseen: a chance to attack");
    assertFalse(periscopeSighted(Math.PI, 25), "Nothing astern");
  }

  private static boolean periscopeSighted(double destroyerHeading, double distanceNorth) {
    double periscopeY = (-.26 - 1.6) * SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), destroyerHeading, "bot", 0, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(0, distanceNorth), Math.PI, "bot", 0, 0, 1e6, "submarine", periscopeY));
    var session = new GameSession(new GameSetup("periscope", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0))));
    var destroyer = session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
    var sub = session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
    sub.botDepth("periscope");
    assertFalse(sub.isOnSurface());
    return BotDestroyerGunnery.periscopeSighted(destroyer, sub);
  }

  @Test
  void theDestroyerSecondThrowersWidenThePattern() {
    var session = new GameSession(duel());
    session.dropDepthCharges("bot", "bot", "light-1");
    var seen = new java.util.HashMap<String, DepthChargeSnapshot>();
    for (int i = 0; i < 120; i++) {
      session.update(.1, new RadarService(), new NavigationService(), session.worldMap());
      session.snapshot().depthCharges().stream().filter(c -> c.shipId().equals("light-1")).forEach(c -> seen.putIfAbsent(c.id(), c));
    }
    var charges = List.copyOf(seen.values());
    assertEquals(Set.of(0, 1, 2, 3, 4, 5), Set.copyOf(charges.stream().map(DepthChargeSnapshot::lane).toList()));
    double widest = charges.stream().mapToDouble(c -> Math.abs(c.x())).max().orElseThrow();
    assertEquals(GameSession.DESTROYER_OUTER_THROW, widest, 1);
  }

  @Test
  void theHelmsmanHoldsTheRudderInsteadOfCorrectingEveryTick() {
    var helmsman = new BotHelm.Helmsman();
    assertEquals(30, helmsman.hold(29, 0), "Whole 5 degree steps");
    assertEquals(30, helmsman.hold(26, .1), "Small corrections wait");
    assertEquals(30, helmsman.hold(23, 1.4));
    assertEquals(25, helmsman.hold(23, 1.5), "After the hold time the next step");
    assertEquals(10, helmsman.hold(11, 1.6), "Fifteen degrees or more at once");
    assertEquals(-15, helmsman.hold(-14, 1.7), "A turn the other way at once");
    int changes = 0, previous = helmsman.hold(-15, 2);
    for (int tick = 0; tick < 100; tick++) {
      int rudder = helmsman.hold((int) Math.round(-15 + 4 * Math.sin(tick * .7)), 2 + tick * .1);
      if (rudder != previous) changes++;
      previous = rudder;
    }
    assertTrue(changes <= 7, "Jitter of a few degrees moves the wheel at most every 1.5 s: " + changes);
  }

  @Test
  void theBotDestroyerSteersStraightLinesAgainstACrossingEnemy() {
    var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "bot", 7, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(300, 900), Math.PI / 2, "scenario", 6, 0, 1e6, "torpedo-boat", 0));
    var session = new GameSession(new GameSetup("straight-lines", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0))));
    var destroyer = session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
    int changes = 0, previous = destroyer.rudderDegrees(), ticksAtZero = 0;
    for (int tick = 0; tick < 600; tick++) {
      session.update(.1, new RadarService(), new NavigationService(), session.worldMap());
      if (destroyer.rudderDegrees() != previous) changes++;
      if (destroyer.rudderDegrees() == 0) ticksAtZero++;
      previous = destroyer.rudderDegrees();
    }
    System.out.println("Straight lines: rudder changes per minute " + changes + ", rudder amidships " + ticksAtZero / 6 + "%");
    assertTrue(changes <= 40, "The wheel moves now and then, not every tick: " + changes);
    assertTrue(ticksAtZero >= 300, "Mostly straight ahead: " + ticksAtZero);
  }

  private static GameSetup duel() {
    // Enemy 400 ahead-right, crossing at speed: abeam to starboard of the destroyer heading north.
    var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "bot", 0, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(400, 30), Math.PI, "bot", 6, 0, 1e6, "torpedo-boat", 0));
    return new GameSetup("bot-destroyer-duel", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0)));
  }
}
