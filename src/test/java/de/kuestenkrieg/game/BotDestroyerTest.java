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
  void theBotDestroyerClosesInAndThenHoldsItsCourse() {
    var navigation = new WaterBotNavigation();
    var destroyer = new Destroyer("d", "light", new Vector2(0, 0), 0.6, "bot");
    assertEquals(0.6, navigation.gunneryHeading(destroyer, new Vector2(400, 0)), 1e-9,
        "Within gun range it holds its course: no turning for a broadside");
    assertEquals(Math.PI / 2, navigation.gunneryHeading(destroyer, new Vector2(900, 0)), 1e-9,
        "Far away it closes straight in");
    var steady = new Destroyer("s", "light", new Vector2(0, 0), Math.PI / 2 - 0.05, "bot");
    assertEquals(Math.PI / 2 - 0.05, navigation.gunneryHeading(steady, new Vector2(900, 0)), 1e-9, "A small error keeps the straight line");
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
    assertTrue(periscopeSighted(0, 110), "The lookouts see a calm periscope ahead at about 125");
    assertFalse(periscopeSighted(0, 140), "Beyond that a careful submarine stays unseen");
    assertTrue(periscopeSighted(Math.PI / 2, 95), "Abeam a little less");
    assertTrue(periscopeSighted(Math.PI, 70), "Astern too, unlike a torpedo boat");
    assertFalse(periscopeSighted(Math.PI, 90), "But shorter");
    assertTrue(periscopeSighted(Math.PI, 130, true), "A sonar echo shows the lookouts where to look");
    assertFalse(periscopeSighted(Math.PI, 160, true), "Only within the sonar's reach");
  }

  @Test
  void aSightedPeriscopeIsInDangerButNotDoomed() {
    // A submarine creeping at periscope depth near a bot destroyer lying still: cannon and flak take their chances.
    double[] distances = {60, 100, 150};
    int[] quick = new int[3], slow = new int[3];
    int trials = 0;
    for (double bearing = 0; bearing < 2 * Math.PI - 1e-9; bearing += Math.PI / 4) {
      trials++;
      for (int i = 0; i < distances.length; i++) {
        double sunkAt = periscopeSunkAt(bearing, distances[i], 30);
        if (sunkAt <= 10) quick[i]++;
        if (sunkAt <= 30) slow[i]++;
      }
    }
    System.out.printf(java.util.Locale.ROOT, "Periscope sunk within 10 s / 30 s: 60 m %d/%d, 100 m %d/%d, 150 m %d/%d of %d%n",
        quick[0], slow[0], quick[1], slow[1], quick[2], slow[2], trials);
    assertTrue(slow[0] >= trials / 2, "Staying close at periscope depth is a real risk: " + slow[0]);
    assertTrue(quick[0] <= trials / 2, "Yet no instant death: time to go deep: " + quick[0]);
    assertTrue(slow[1] < slow[0], "Further off, less danger");
    assertEquals(0, slow[2], "Out of sight nothing happens");
  }

  @Test
  void peopleAtTheGunsOfABotDestroyerHearThePeriscopeReport() {
    for (boolean crewed : new boolean[] {false, true}) {
      double periscopeY = (-.26 - 1.6) * SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
      var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "bot", 0, 0, 1e6, "destroyer", 0));
      var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(0, 40), 0, "bot", 0, 0, 1e6, "submarine", periscopeY));
      var session = new GameSession(new GameSetup("crew-warning", new WorldMap(9801, List.of()),
          List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0))));
      var sub = (Submarine) session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
      sub.botDepth("periscope");
      for (int i = 0; i < 300 && Math.abs(sub.y() - periscopeY) > .05; i++) sub.updateDepth(.1);
      if (crewed) session.crewedBotGuns("light-1", java.util.Map.of("gunner-1", "cannon"));
      Object warning = null;
      for (int tick = 0; tick < 20 && warning == null; tick++) {
        sub.updateDepth(.1);
        session.update(.1, new RadarService(), new NavigationService(), session.worldMap());
        warning = session.snapshot().periscopeWarnings().get("light-1");
      }
      if (crewed) assertNotNull(warning, "A gunner aboard the bot destroyer gets the periscope report");
      else assertNull(warning, "Nobody aboard, nobody to tell");
    }
  }

  /** Seconds until the periscope submarine is sunk, or infinity. */
  private static double periscopeSunkAt(double bearing, double distance, double seconds) {
    double periscopeY = (-.26 - 1.6) * SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    var at = new Vector2(Math.sin(bearing) * distance, Math.cos(bearing) * distance);
    var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "bot", 0, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", at, bearing + Math.PI / 2, "bot", 3, 0, 1e6, "submarine", periscopeY));
    var session = new GameSession(new GameSetup("periscope", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0))));
    var destroyer = (Destroyer) session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
    var sub = (Submarine) session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
    sub.botDepth("periscope");
    for (int i = 0; i < 300 && Math.abs(sub.y() - periscopeY) > .05; i++) sub.updateDepth(.1);
    assertEquals(periscopeY, sub.y(), .05, "At periscope depth before the destroyer looks");
    for (int tick = 1; tick <= (int) (seconds * 10); tick++) {
      session.updateIdle(.1, new RadarService(), new NavigationService(), session.worldMap());
      sub.updateDepth(.1);
      BotDestroyerGunnery.fire(session, destroyer, null, Set.of(), List.of(destroyer, sub));
      if (!"active".equals(sub.state())) return tick / 10.0;
    }
    return Double.POSITIVE_INFINITY;
  }

  private static boolean periscopeSighted(double destroyerHeading, double distanceNorth) {
    return periscopeSighted(destroyerHeading, distanceNorth, false);
  }

  private static boolean periscopeSighted(double destroyerHeading, double distanceNorth, boolean echo) {
    double periscopeY = (-.26 - 1.6) * SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), destroyerHeading, "bot", 0, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(0, distanceNorth), Math.PI, "bot", 0, 0, 1e6, "submarine", periscopeY));
    var session = new GameSession(new GameSetup("periscope", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0))));
    var destroyer = session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
    var sub = session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
    sub.botDepth("periscope");
    assertFalse(sub.isOnSurface());
    if (echo) destroyer.surface().botNavigation.previousSubmarineEcho = .1;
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

  /**
   * Torpedoes fired at the destroyer from abeam and from the bow quarter with a correct lead.
   * Without lookouts nearly all hit; with them the destroyer combs most long shots,
   * while a shot from inside the sight range minus the reaction distance still hits.
   */
  @Test
  void theDestroyerCombsTorpedoesItSeesInTimeButNotCloseShots() {
    double evadeLong = hitShare(1.0, 340), blindLong = hitShare(0.0, 340), evadeClose = hitShare(1.0, 110);
    System.out.printf(java.util.Locale.ROOT, "Torpedo hits on the bot destroyer: blind 340 m %.0f%%, lookouts 340 m %.0f%%, lookouts 110 m %.0f%%%n",
        100 * blindLong, 100 * evadeLong, 100 * evadeClose);
    assertTrue(blindLong >= .8, "Aimed torpedoes hit a destroyer that does not look: " + blindLong);
    assertTrue(evadeLong <= .4, "Seen in time, most torpedoes are combed: " + evadeLong);
    assertTrue(evadeClose >= .6, "Fired from close, a torpedo still hits: " + evadeClose);
  }

  private static double hitShare(double evadeProbability, double distance) {
    var d = de.kuestenkrieg.webapp.gameconfig.DestroyerBotConfig.defaults();
    var lookout = new de.kuestenkrieg.webapp.gameconfig.DestroyerBotConfig(d.cannonRange(), d.flakRange(), d.cannonSpread(),
        d.flakSpread(), d.salvoInterval(), d.salvoJitter(), d.traverseFactor(), d.periscopeSightFactor(), d.playerShipSpreadFactor(),
        d.torpedoSightRange(), d.torpedoReactionTime(), evadeProbability, d.escortRange());
    var base = de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig.defaults();
    int hits = 0, shots = 0;
    double torpedoSpeed = GameRules.SHIP_TORPEDO_BASE_SPEED;
    int runTicks = (int) Math.round(distance / torpedoSpeed / .1);
    for (double bearing : new double[] {Math.PI / 2, -Math.PI / 2, Math.PI / 4, -Math.PI / 4, Math.PI * .6, -Math.PI * .6}) {
      // The session is deterministic: a dry run shows where the destroyer will be when the torpedo arrives.
      var dry = combSession(lookout, base);
      var dryShip = dry.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
      for (int tick = 0; tick < 200 + runTicks; tick++) dry.update(.1, new RadarService(), new NavigationService(), dry.worldMap());
      Vector2 meet = dryShip.position();
      double fromMeet = dryShip.heading() + bearing;
      Vector2 start = meet.add(Vector2.fromHeading(fromMeet).scale(distance));

      var session = combSession(lookout, base);
      for (int tick = 0; tick < 200; tick++) session.update(.1, new RadarService(), new NavigationService(), session.worldMap());
      var torpedo = new Torpedo("torpedo-comb", "dark", "dark-1", start, MathSupport.normalizeAngle(fromMeet + Math.PI),
          torpedoSpeed, session.nowSeconds, RadarService.TORPEDO_RANGE);
      session.torpedoes.add(torpedo);
      shots++;
      for (int tick = 0; tick < 250 && "running".equals(torpedo.state()); tick++)
        session.update(.1, new RadarService(), new NavigationService(), session.worldMap());
      if ("hit".equals(torpedo.state())) hits++;
    }
    return (double) hits / shots;
  }

  @Test
  void theAdminSetsTheDestroyersAndFreightersOfEachColour() {
    var base = GameSession.DEFAULT_RUNTIME_CONFIG;
    var fleet = new de.kuestenkrieg.webapp.gameconfig.FleetSizeConfig(14, 14, 3, 3, 3, 3, 2, 3, 4, 1);
    var config = new de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig(base.torpedoBoatBot(), base.submarineBot(), fleet, base.destroyerBot());
    var session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).defaultSetup(), () -> config);
    session.configureRound(GameMode.ENDLESS, Map::of);
    var ships = session.calculationShips();
    assertEquals(2, ships.stream().filter(v -> v instanceof Destroyer && v.teamId().equals("light")).count(), "Two bot destroyers for light");
    assertEquals(3, ships.stream().filter(v -> v instanceof Destroyer && v.teamId().equals("dark")).count(), "Three for dark");
    assertTrue(ships.stream().filter(v -> v instanceof TorpedoBoat && v.teamId().equals("light")).count() <= 14,
        "Destroyers are taken from the boats (the rest arrive as reinforcements)");
    assertEquals(4, session.activeFreighters("light").size(), "Four light freighters");
    assertEquals(1, session.activeFreighters("dark").size(), "One dark freighter");

    // Several destroyers of a colour spread over its freighters.
    var radar = new RadarService();
    var navigation = new NavigationService();
    for (int tick = 0; tick < 50; tick++) session.update(.1, radar, navigation, session.worldMap());
    var escorted = session.calculationShips().stream().filter(v -> v instanceof Destroyer d && v.teamId().equals("light")
        && "active".equals(v.state())).map(v -> ((Destroyer) v).escortFreighterId).filter(java.util.Objects::nonNull).toList();
    assertEquals(escorted.size(), new java.util.HashSet<>(escorted).size(), "Each escorts its own freighter: " + escorted);
  }

  @Test
  void theBotDestroyerScreensItsFreighterOnLongStraightLegs() {
    var radar = new RadarService();
    var navigation = new NavigationService();
    int samples = 0, near = 0, amidships = 0, slight = 0, gentle = 0;
    // Fleets start shuffled at random; up to four rounds of ten minutes even out rounds in which the destroyers
    // keep sinking or keep fighting. Only time on the screen counts: a fight has its own course.
    for (int round = 0; round < 4 && samples < 2000; round++) {
    var session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).defaultSetup());
    java.util.Map<String, String> joined = new java.util.HashMap<>();
    for (int tick = 0; tick < 6000; tick++) {
      session.update(.1, radar, navigation, session.worldMap());
      for (Vehicle v : session.calculationShips()) {
        if (!(v instanceof Destroyer d) || !d.isBotControlled() || !"active".equals(d.state()) || d.escortFreighterId == null) continue;
        var freighter = session.activeFreighters(d.teamId()).stream().filter(f -> f.id().equals(d.escortFreighterId)).findFirst();
        if (freighter.isEmpty()) continue;
        boolean close = d.position().distanceTo(freighter.get().position()) <= DestroyerEscort.SCREEN_AHEAD + 400;
        // Counted from the moment it first joins this freighter; the run there is not the escort.
        // Counted per life: a sunk destroyer comes back far away and must first rejoin.
        String escort = d.lifeId() + ":" + d.escortFreighterId;
        if (close) joined.put(d.id(), escort);
        if (!escort.equals(joined.get(d.id())) || d.escortWaypoint == null) continue;
        samples++;
        if (close) near++;
        if (d.rudderDegrees() == 0) amidships++;
        if (Math.abs(d.rudderDegrees()) <= 5) slight++;
        if (Math.abs(d.rudderDegrees()) <= 15) gentle++;
      }
    }
    }
    System.out.printf(java.util.Locale.ROOT, "Escort: %d samples after joining, near its freighter %.0f%%, rudder amidships %.0f%%, at most 5 degrees %.0f%%, at most 15 degrees %.0f%%%n",
        samples, 100.0 * near / samples, 100.0 * amidships / samples, 100.0 * slight / samples, 100.0 * gentle / samples);
    assertTrue(samples > 500, "The bot destroyers join their freighters: " + samples);
    assertTrue(near >= samples * .5, "Mostly close to its freighter: " + near + " of " + samples);
    assertTrue(gentle >= samples * .8, "Gentle lines: the wheel rarely beyond 15 degrees while screening: " + gentle + " of " + samples);
  }

  @Test
  void aBotDestroyerScrapingAlongAReefBacksOffAndSailsOn() {
    // Seen in a game: along the reef at the Eastern Delta Coast, the reef's curve between two of the hull's
    // probe points. Every step ahead was blocked, while the bot saw the way ahead clear and held full ahead.
    var session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).setup("dense-land", List.of()));
    var radar = new RadarService();
    var navigation = new NavigationService();
    session.update(.1, radar, navigation, session.worldMap());
    var destroyer = (Destroyer) session.calculationShips().stream().filter(v -> v.id().equals("dark-S1")).findFirst().orElseThrow();
    var start = new Vector2(1128.39, 258.05);
    destroyer.respawn(start, 2.506, session.calculationTime());
    assertTrue(navigation.isShipBlocked(destroyer, start.add(Vector2.fromHeading(2.506).scale(1)), 2.506, session.worldMap()),
        "The situation: the next metre ahead is blocked");
    double farthest = 0;
    for (int tick = 0; tick < 600; tick++) {
      session.update(.1, radar, navigation, session.worldMap());
      farthest = Math.max(farthest, destroyer.position().distanceTo(start));
      if (tick == 199) System.out.printf(java.util.Locale.ROOT, "Off the reef: %.0f m after 20 s%n", farthest);
    }
    System.out.printf(java.util.Locale.ROOT, "Off the reef: %.0f m after 60 s%n", farthest);
    assertTrue(farthest > 100, "Off the reef within a minute and on its way: " + farthest);
  }

  @Test
  void theGunsStayOnATargetWhileTheDestroyerTurns() {
    for (int rudder : new int[] {0, 10, 20, 35}) {
      var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "scenario", 7, rudder, 1e6, "destroyer", 0));
      var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(0, 450), Math.PI, "player-TB-x", 2, 0, 1e6, "torpedo-boat", 0));
      var session = new GameSession(new GameSetup("turn", new WorldMap(9801, List.of()),
          List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0))));
      var destroyer = (Destroyer) session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
      var boat = session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
      double sunkAt = Double.POSITIVE_INFINITY;
      for (int tick = 1; tick <= 150 && sunkAt == Double.POSITIVE_INFINITY; tick++) {
        session.updateIdle(.1, new RadarService(), new NavigationService(), session.worldMap());
        destroyer.update(.1, new NavigationService(), session.worldMap());
        BotDestroyerGunnery.fire(session, destroyer, boat, Set.of(), List.of(destroyer, boat));
        if (!"active".equals(boat.state())) sunkAt = tick / 10.0;
      }
      System.out.printf(java.util.Locale.ROOT, "Turning with rudder %d: torpedo boat sunk after %.1f s%n", rudder, sunkAt);
      // The gunner follows the swing of the own ship instead of dropping to the fine speed beside the target.
      assertTrue(sunkAt <= 15, "Rudder " + rudder + ": a torpedo boat lying ahead is sunk although the destroyer turns: " + sunkAt);
    }
  }

  @Test
  void aTorpedoBoatRunningInComesFirstAndDrawsSingleShots() {
    // The bot's chosen enemy a freighter far off abeam; a torpedo boat lies 300 m dead ahead.
    var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "bot", 2, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(0, 300), Math.PI, "player-TB-x", 2, 0, 1e6, "torpedo-boat", 0),
        new VehicleSetup("dark-2", "dark", new Vector2(600, 0), 0, "bot", 2, 0, 1e6, "freighter", 0));
    var session = new GameSession(new GameSetup("threat", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0))));
    var destroyer = (Destroyer) session.calculationShips().stream().filter(v -> v.id().equals("light-1")).findFirst().orElseThrow();
    var boat = session.calculationShips().stream().filter(v -> v.id().equals("dark-1")).findFirst().orElseThrow();
    var freighter = session.calculationShips().stream().filter(v -> v.id().equals("dark-2")).findFirst().orElseThrow();
    BotDestroyerGunnery.fire(session, destroyer, freighter, Set.of(), List.of(destroyer, boat, freighter));
    assertSame(boat, session.botGunnery.get("light-1").surface, "The torpedo boat, not the freighter the bot steers for");
    double sunkAt = Double.POSITIVE_INFINITY;
    for (int tick = 1; tick <= 150 && sunkAt == Double.POSITIVE_INFINITY; tick++) {
      session.updateIdle(.1, new RadarService(), new NavigationService(), session.worldMap());
      BotDestroyerGunnery.fire(session, destroyer, freighter, Set.of(), List.of(destroyer, boat, freighter));
      if (!"active".equals(boat.state())) sunkAt = tick / 10.0;
    }
    assertTrue(sunkAt <= 10, "Dead ahead only the forward cannon bears, and it is enough: " + sunkAt);
  }

  private static GameSession combSession(de.kuestenkrieg.webapp.gameconfig.DestroyerBotConfig lookout,
                                         de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig base) {
    var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "bot", 5, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(3000, 3000), 0, "scenario", 2, 0, 1e6, "torpedo-boat", 0));
    return new GameSession(new GameSetup("comb", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0))),
        () -> new de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig(base.torpedoBoatBot(), base.submarineBot(), base.fleetSize(), lookout));
  }

  private static GameSetup duel() {
    // Enemy 400 ahead-right, crossing at speed: abeam to starboard of the destroyer heading north.
    var light = List.of(new VehicleSetup("light-1", "light", new Vector2(0, 0), 0, "bot", 0, 0, 1e6, "destroyer", 0));
    var dark = List.of(new VehicleSetup("dark-1", "dark", new Vector2(400, 30), Math.PI, "bot", 6, 0, 1e6, "torpedo-boat", 0));
    return new GameSetup("bot-destroyer-duel", new WorldMap(9801, List.of()),
        List.of(new FleetSetup("light", light), new FleetSetup("dark", dark)), List.of(new Vector2(0, 0)));
  }
}
