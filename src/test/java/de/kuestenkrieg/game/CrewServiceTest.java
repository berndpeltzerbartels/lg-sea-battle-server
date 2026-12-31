package de.kuestenkrieg.game;

import de.kuestenkrieg.webapp.account.Account;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CrewServiceTest {
    private final GameStateService game = new GameStateService(new DefaultGameSetupFactory(new WorldMapService()), new RadarService(), new NavigationService(), TestGameConfigService.defaults());
    private final SeaBattlePlayerRegistry players = new SeaBattlePlayerRegistry();
    private long aimClock = 1000;
    private final CrewService crew = new CrewService(game, players) {
        @Override long aimNowMillis() { return aimClock; }
    };
    private final String captain = "player-CAP-test";

    private CrewService.View start() {
        players.register(captain, "CAP", "Captain", "light", "captain");
        game.assignPlayerVehicle(captain, "light", "torpedo-boat");
        return crew.view(captain);
    }

    @Test void stationHandoverIncludesCurrentShipMotionInsteadOfClientCachedPosition() {
        var before = start();
        var current = ship(before.shipId());
        var update = new PlayerStateUpdate(captain, "light", current.x(), current.z(), current.heading(), -2,
                0, 0, 0, 1, false, "torpedo-boat");
        game.updatePlayerState(update);
        var flak = crew.switchStation(command(captain, "flak"));
        assertEquals(ship(before.shipId()), flak.ship());
        assertEquals(-2, flak.ship().speed());
        var bridge = crew.switchStation(command(captain, "bridge"));
        assertEquals(flak.ship(), bridge.ship());
    }
    private Account account(String alias) { return new Account(alias, alias, alias, "light", null); }
    private VehicleSnapshot ship(String id) {
        return game.snapshot().ships().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    @Test void onlyTheAdministratorsDebugTeleportReachesTheServer() {
        var v = start();
        var before = ship(v.shipId());
        var navigation = new NavigationService();
        Vector2 target = new Vector2(before.x() + 500, before.z());
        while (navigation.isShipBlocked(target, before.heading(), game.worldMap())) {
            target = target.add(new Vector2(100, 0));
        }
        // An ordinary large jump, a player's forged debug teleport, then the administrator's teleport.
        boolean[][] cases = {{false, false}, {true, false}, {true, true}};
        {
            for (boolean[] c : cases) {
                boolean teleport = c[0], admin = c[1];
                var motion = new PlayerStateUpdate(captain, "light", target.x(), target.z(), before.heading(), 0,
                        0, 2, 0, 1, teleport, "torpedo-boat", 0, 0, null, null, null, null);
                var result = crew.motion(new CrewService.Command(captain, v.shipId(), v.revision(), "bridge", motion, null, null), admin);
                var confirmed = result.ships().stream().filter(s -> s.id().equals(v.shipId())).findFirst().orElseThrow();
                assertEquals(teleport && admin ? target.x() : before.x(), confirmed.x(), 0.001,
                        "teleport=" + teleport + " admin=" + admin);
                assertEquals(confirmed.x(), ship(v.shipId()).x());
            }
        }
    }
    private CrewService.AlignCommand alignment(String player, String mode) {
        var v = crew.view(player);
        return new CrewService.AlignCommand(player, v.shipId(), v.revision(), mode);
    }

    @Test void flakStartsFacingAftForHumansAndBots() {
        var v = start();
        assertEquals(Math.PI, ship(v.shipId()).flakYaw(), 0.001);
        assertTrue(game.snapshot().ships().stream().anyMatch(s -> "bot".equals(s.controlledBy())));
        // The bot destroyer's forward flak faces ahead; its aft flak covers the stern.
        game.snapshot().ships().stream().filter(s -> "bot".equals(s.controlledBy()) && !"destroyer".equals(s.vehicleType()))
                .forEach(s -> assertEquals(Math.PI, s.flakYaw(), 0.001));
    }

    @Test void bridgeLookoutAndFlakCanDropAndShareOneQueuedSalvo() {
        start();
        crew.join(captain, account("GUN"));
        crew.switchStation(command(player("GUN"), "cannon"));
        assertThrows(IllegalArgumentException.class, () -> crew.dropDepthCharges(command(player("GUN"), "bridge")));
        crew.switchStation(command(player("GUN"), "lookout"));
        assertEquals(1, crew.dropDepthCharges(command(player("GUN"), "lookout")).depthCharges().size());
        var queued = crew.dropDepthCharges(command(captain, "bridge"));
        assertTrue(queued.depthChargeControls().get(crew.view(captain).shipId()).queued());
        assertThrows(IllegalArgumentException.class, () -> crew.dropDepthCharges(command(captain, "bridge")));
        assertThrows(IllegalArgumentException.class, () -> crew.dropDepthCharges(command(player("GUN"), "lookout")));
        crew.switchStation(command(player("GUN"), "flak"));
        assertThrows(IllegalArgumentException.class, () -> crew.dropDepthCharges(command(player("GUN"), "flak")));
    }

    @Test void flakCanReleaseDepthCharges() {
        start();
        crew.join(captain, account("GUN"));
        crew.switchStation(command(player("GUN"), "flak"));
        assertEquals(1, crew.dropDepthCharges(command(player("GUN"), "flak")).depthCharges().size());
    }

    @Test void bridgeAlignmentOnlyAffectsCurrentlyUnoccupiedWeapons() {
        var v = start();
        crew.alignUnoccupiedWeapons(alignment(captain, "air-defense"));
        assertEquals(Math.toRadians(18), ship(v.shipId()).flakPitch(), 0.001);
        assertEquals(Math.toRadians(20), ship(v.shipId()).cannonPitch(), 0.001);
        crew.join(captain, account("GUN"));
        var staleBridgeOrder = alignment(captain, "flat");
        crew.alignUnoccupiedWeapons(staleBridgeOrder);
        assertEquals(Math.toRadians(18), ship(v.shipId()).flakPitch(), 0.001);
        assertEquals(0, ship(v.shipId()).cannonPitch());
        assertThrows(IllegalArgumentException.class, () -> crew.alignUnoccupiedWeapons(alignment(player("GUN"), "flat")));
        crew.switchStation(command(player("GUN"), "cannon"));
        crew.alignUnoccupiedWeapons(alignment(captain, "air-defense"));
        assertEquals(0, ship(v.shipId()).cannonPitch());
        crew.alignUnoccupiedWeapons(staleBridgeOrder);
        assertEquals(0, ship(v.shipId()).flakPitch());
        crew.join(captain, account("TWO"));
        crew.alignUnoccupiedWeapons(alignment(captain, "air-defense"));
        assertEquals(0, ship(v.shipId()).flakPitch());
        assertEquals(0, ship(v.shipId()).cannonPitch());
    }
    private String player(String alias) { return players.activePlayerIdForAccountAlias(alias, alias); }
    @Test void idleAlignmentWaitsThirtySecondsAndNeverMovesOccupiedStations() {
        var v = start();
        game.aimCrewWeapon(captain, "light", "flak", 1, .4);
        game.aimCrewWeapon(captain, "light", "cannon", 1, .4);
        crew.join(captain, account("GUN"));
        crew.alignIdlePositions();
        long reset = crew.view(captain).lookoutReset();
        aimClock += 29_999;
        crew.alignIdlePositions();
        assertEquals(1, ship(v.shipId()).cannonYaw());
        aimClock++;
        crew.alignIdlePositions();
        assertEquals(0, ship(v.shipId()).cannonYaw());
        assertEquals(1, ship(v.shipId()).flakYaw());
        assertEquals(reset + 1, crew.view(captain).lookoutReset());
        crew.alignIdlePositions();
        assertEquals(reset + 1, crew.view(captain).lookoutReset());
        crew.switchStation(command(player("GUN"), "lookout"));
        crew.alignUnoccupiedWeapons(alignment(captain, "flat"));
        assertEquals(reset + 1, crew.view(captain).lookoutReset());
        aimClock += 31_000;
        crew.alignIdlePositions();
        assertEquals(reset + 1, crew.view(captain).lookoutReset());
    }
    private CrewService.Command command(String player, String station) {
        var v = crew.view(player);
        return new CrewService.Command(player, v.shipId(), v.revision(), station, null, null, null);
    }

    @Test void joinSharesShipAndStationsAreExclusive() {
        var first = start();
        int count = game.snapshot().ships().size();
        var second = crew.join(captain, account("GUN"));
        assertEquals(first.shipId(), second.shipId());
        assertEquals("flak", second.station());
        assertEquals(count, game.snapshot().ships().size());
        assertThrows(IllegalArgumentException.class, () -> crew.switchStation(command(captain, "flak")));
        assertEquals("bridge", crew.view(captain).station());
        var stale = command(player("GUN"), "flak");
        crew.switchStation(command(player("GUN"), "cannon"));
        assertThrows(IllegalArgumentException.class, () -> crew.switchStation(stale));
        assertEquals("flak", crew.switchStation(command(captain, "flak")).station());
    }

    @Test void gunnerCannotSteerOrLaunchTorpedoesAndBridgeCannotFireGuns() {
        start();
        crew.join(captain, account("GUN"));
        var gun = command(player("GUN"), "flak");
        assertThrows(IllegalArgumentException.class, () -> crew.motion(gun));
        assertThrows(IllegalArgumentException.class, () -> crew.fire(gun, "torpedo"));
        assertThrows(IllegalArgumentException.class, () -> crew.fire(command(captain, "bridge"), "cannon"));
        assertDoesNotThrow(() -> crew.fire(command(captain, "bridge"), "torpedo"));
    }

    @Test void captainDeparturePreservesCrewAndAllowsBridgeTakeover() {
        var first = start();
        crew.join(captain, account("GUN"));
        crew.leave(captain);
        players.unregisterPlayer(captain);
        game.releasePlayer(captain);
        var survivor = crew.view(player("GUN"));
        assertEquals(first.id(), survivor.id());
        assertEquals(first.shipId(), survivor.shipId());
        assertEquals("flak", survivor.station());
        assertEquals(player("GUN"), survivor.controller());
        assertEquals("bridge", crew.switchStation(command(player("GUN"), "bridge")).station());
        crew.leave(player("GUN"));
        assertFalse(crew.exists(first.id()));
    }

    @Test void fullAndEnemyCrewsAreRejected() {
        start();
        assertThrows(IllegalArgumentException.class, () -> crew.join(captain, new Account("E", "Enemy", "E", "dark", null)));
        crew.join(captain, account("ONE"));
        crew.join(captain, account("TWO"));
        assertEquals("lookout", crew.join(captain, account("THREE")).station());
        assertThrows(IllegalArgumentException.class, () -> crew.join(captain, account("FOUR")));
    }

    @Test void lookoutIsExclusiveAndCanOnlyDirectFreeWeapons() {
        var v = start();
        crew.join(captain, account("GUN"));
        crew.switchStation(command(captain, "lookout"));
        var lookout = command(captain, "lookout");
        assertThrows(IllegalArgumentException.class, () -> crew.switchStation(command(player("GUN"), "lookout")));
        assertThrows(IllegalArgumentException.class, () -> crew.motion(lookout));
        assertThrows(IllegalArgumentException.class, () -> crew.fire(lookout, "torpedo"));
        assertTrue(crew.aimFromLookout(
                new CrewService.LookoutAimCommand(captain, v.shipId(), lookout.revision(), "flak", 1, .2)).requested());
        crew.aimFromLookout(new CrewService.LookoutAimCommand(captain, v.shipId(), lookout.revision(), "cannon", 1, .2));
        assertEquals(1, ship(v.shipId()).cannonYaw(), .001);
        assertEquals(.2, ship(v.shipId()).cannonPitch(), .001);
        assertEquals(Math.PI, ship(v.shipId()).flakYaw(), .001);
        assertThrows(IllegalArgumentException.class, () -> crew.aimFromLookout(
                new CrewService.LookoutAimCommand(captain, v.shipId(), lookout.revision(), "cannon", Double.NaN, 0)));
        crew.switchStation(command(captain, "bridge"));
        assertThrows(IllegalArgumentException.class, () -> crew.aimFromLookout(
                new CrewService.LookoutAimCommand(captain, v.shipId(), lookout.revision(), "cannon", 0, 0)));
    }

    @Test void occupiedGunRequiresOneTimeConsentAndRequestsExpireAfterTenSeconds() {
        var v = start();
        crew.join(captain, account("GUN"));
        var lookout = crew.switchStation(command(captain, "lookout"));
        var aim = new CrewService.LookoutAimCommand(captain, v.shipId(), lookout.revision(), "flak", 1, .2);
        crew.aimFromLookout(aim);
        var gunner = crew.view(player("GUN"));
        var request = gunner.aimRequests().get(0);
        assertEquals(aimClock + 10_000, request.expiresAt());
        assertEquals(Math.PI, ship(v.shipId()).flakYaw(), .001);
        crew.aimFromLookout(new CrewService.LookoutAimCommand(captain, v.shipId(), lookout.revision(), "flak", 2, .3));
        assertEquals(request, crew.view(player("GUN")).aimRequests().get(0));
        assertThrows(IllegalArgumentException.class, () -> crew.decideLookoutAim(
                new CrewService.AimDecision(captain, v.shipId(), lookout.revision(), request.id(), true)));
        var decision = new CrewService.AimDecision(player("GUN"), v.shipId(), gunner.revision(), request.id(), true);
        crew.decideLookoutAim(decision);
        assertEquals(1, ship(v.shipId()).flakYaw(), .001);
        assertThrows(IllegalArgumentException.class, () -> crew.decideLookoutAim(decision));
        aimClock += 10_000;
        crew.aimFromLookout(aim);
        var second = crew.view(player("GUN")).aimRequests().get(0);
        assertNotEquals(request.id(), second.id());
        crew.decideLookoutAim(new CrewService.AimDecision(player("GUN"), v.shipId(), gunner.revision(), second.id(), false));
        assertEquals("declined", crew.view(captain).aimRequests().get(0).status());
        aimClock += 10_000;
        crew.aimFromLookout(aim);
        var expired = crew.view(player("GUN")).aimRequests().get(0);
        aimClock += 10_000;
        assertTrue(crew.view(player("GUN")).aimRequests().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> crew.decideLookoutAim(
                new CrewService.AimDecision(player("GUN"), v.shipId(), gunner.revision(), expired.id(), true)));
        crew.aimFromLookout(aim);
        crew.switchStation(command(player("GUN"), "cannon"));
        assertTrue(crew.view(captain).aimRequests().isEmpty());
    }

    @Test void gunfireIdentifiesActualGunnerNotBridgeController() {
        var v = start();
        crew.join(captain, account("GUN"));
        String gunner = player("GUN");
        var ship = game.snapshot().ships().stream().filter(s -> s.id().equals(v.shipId())).findFirst().orElseThrow();
        for (String station : java.util.List.of("flak", "cannon")) {
            crew.switchStation(command(gunner, station));
            var cmd = command(gunner, station);
            var shot = new FlakFireRequest(captain, "dark", "forged", ship.x(), 10, ship.z(), 0, 20, 100, 0, 0.2);
            var state = crew.fire(new CrewService.Command(gunner, cmd.shipId(), cmd.revision(), station, null, shot, null), station);
            var projectile = state.weaponShots().stream().filter(p -> p.id().startsWith(station + "-")).findFirst().orElseThrow();
            assertEquals(gunner, projectile.shooterPlayerId());
            assertEquals(v.shipId(), projectile.shipId());
        }
    }

    @Test void aimCannotChangeMotionAndBridgeCannotOverwriteOtherWeapons() {
        var v = start();
        crew.join(captain, account("GUN"));
        var before = game.snapshot().ships().stream().filter(s -> s.id().equals(v.shipId())).findFirst().orElseThrow();
        var gun = command(player("GUN"), "flak");
        var forged = new PlayerStateUpdate(player("GUN"), "dark", before.x() + 100, before.z(), 2, 20,
                1, 8, 35, 1, true, "scout-plane", 100, 50, 0.3, 0.4, 2.0, 1.0);
        crew.aim(new CrewService.Command(gun.playerId(), gun.shipId(), gun.revision(), "flak", forged, null, null));
        var aimed = game.snapshot().ships().stream().filter(s -> s.id().equals(v.shipId())).findFirst().orElseThrow();
        assertEquals(before.x(), aimed.x());
        assertEquals(before.engineOrder(), aimed.engineOrder());
        assertEquals(before.cannonYaw(), aimed.cannonYaw());
        assertEquals(0.3, aimed.flakYaw());
        assertEquals("torpedo-boat", aimed.vehicleType());
        var motion = new PlayerStateUpdate(captain, "light", before.x(), before.z(), before.heading(), 0,
                0, 5, 0, 1, false, "torpedo-boat", 0, 0, 1.0, 1.0, 1.0, 1.0);
        crew.motion(new CrewService.Command(captain, v.shipId(), v.revision(), "bridge", motion, null, null));
        var after = game.snapshot().ships().stream().filter(s -> s.id().equals(v.shipId())).findFirst().orElseThrow();
        assertEquals(0.3, after.flakYaw());
        assertEquals(5, after.engineOrder());
        crew.switchStation(command(captain, "cannon"));
        assertEquals(5, game.snapshot().ships().stream().filter(s -> s.id().equals(v.shipId())).findFirst().orElseThrow().engineOrder());
    }

    @Test void simultaneousClaimsHaveExactlyOneWinner() throws Exception {
        start();
        crew.join(captain, account("GUN"));
        var first = command(captain, "cannon");
        var second = command(player("GUN"), "cannon");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var tasks = java.util.List.<java.util.concurrent.Callable<Boolean>>of(
                    () -> claim(first), () -> claim(second));
            int won = 0;
            for (var result : pool.invokeAll(tasks)) if (result.get()) won++;
            assertEquals(1, won);
        } finally { pool.shutdownNow(); }
    }

    private boolean claim(CrewService.Command command) {
        try { crew.switchStation(command); return true; }
        catch (IllegalArgumentException rejected) { return false; }
    }

    @Test void activatingOpposingTeamPreservesMembershipAndCurrentCommands() {
        var before = start();
        crew.join(captain, account("GUN"));
        var stale = command(captain, "cannon");
        game.activateTeam("dark");
        var after = crew.view(player("GUN"));
        assertEquals(before.id(), after.id());
        assertEquals(2, after.members().size());
        assertEquals("flak", after.station());
        assertDoesNotThrow(() -> crew.switchStation(stale));
        assertEquals(1, game.snapshot().ships().stream().filter(s -> captain.equals(s.controlledBy())).count());
    }

    @Test void soloReentriesUseExistingRandomSubmarineSlotsInsteadOfRestoringTheRememberedPosition() {
        var account = new Account("captain", "Captain", "CAP", "light", null);
        String player = crew.startOwnShip(account, "submarine");
        game.restorePersonalScore(player, 7);
        int fleetSize = game.snapshot().ships().size();
        for (int entry = 0; entry < 8; entry++) {
            crew.departForSelection("captain");
            assertTrue(players.players().isEmpty());
            var candidates = game.snapshot().ships().stream()
                    .filter(s -> "light".equals(s.teamId()) && "bot".equals(s.controlledBy())
                            && "active".equals(s.state()) && "submarine".equals(s.vehicleType()))
                    .map(VehicleSnapshot::id).collect(java.util.stream.Collectors.toSet());
            assertTrue(candidates.size() > 1, "The real fleet offers multiple submarine start locations");
            player = crew.startOwnShip(account, "submarine");
            String currentPlayer = player;
            var own = game.snapshot().ships().stream().filter(s -> currentPlayer.equals(s.controlledBy())).findFirst().orElseThrow();
            assertTrue(candidates.contains(own.id()), "A fresh solo entry must use the fleet lottery instead of a fixed-position extra ship");
            assertEquals(fleetSize, game.snapshot().ships().size());
            assertEquals(7, game.snapshot().killsByPlayer().get(player), "Position variety does not discard retained personal points");
        }
    }

    @Test void changingVehicleWhileAlreadyPlayingAloneKeepsTheCurrentPosition() {
        var account = new Account("captain", "Captain", "CAP", "light", null);
        String player = crew.startOwnShip(account, "submarine");
        var origin = game.snapshot().ships().stream().filter(s -> player.equals(s.controlledBy())).findFirst().orElseThrow();
        String changed = crew.startOwnShip(account, "torpedo-boat");
        var own = game.snapshot().ships().stream().filter(s -> changed.equals(s.controlledBy())).findFirst().orElseThrow();
        assertEquals(origin.x(), own.x());
        assertEquals(origin.z(), own.z());
    }

    @Test void changingToAircraftAndBackDoesNotCreateMultipleFriendlySubmarines() {
        var account = new Account("captain", "Captain", "CAP", "light", null);
        game.activateTeam("light");
        long original = game.snapshot().ships().stream().filter(s -> "light".equals(s.teamId()))
                .filter(s -> "submarine".equals(s.vehicleType())).count();
        crew.startOwnShip(account, "submarine");
        crew.startOwnShip(account, "scout-plane");
        crew.startOwnShip(account, "submarine");
        long current = game.snapshot().ships().stream().filter(s -> "light".equals(s.teamId()))
                .filter(s -> "submarine".equals(s.vehicleType())).count();
        assertEquals(original, current, "One player changing vehicle must not multiply submarine fleet slots");
    }

    @Test void teamAndVehicleChangesPreservePersonalScoreAndPosition() {
        var first = start();
        crew.startOwnShip(account("OTHER"), "torpedo-boat"); // This round remains occupied while the captain is away.
        var origin = ship(first.shipId());
        game.restorePersonalScore(captain, 7);
        var teamScores = game.snapshot().destroyedShipsByTeam();
        String dark = crew.startOwnShip(new Account("captain", "Captain", "CAP", "dark", null), "submarine");
        var changed = game.snapshot().ships().stream().filter(s -> dark.equals(s.controlledBy())).findFirst().orElseThrow();
        assertEquals(origin.x(), changed.x());
        assertEquals(origin.z(), changed.z());
        assertEquals("dark", changed.teamId());
        assertEquals("submarine", changed.vehicleType());
        assertEquals(7, game.snapshot().killsByPlayer().get(dark));
        teamScores.forEach((team, score) -> assertEquals(score, game.snapshot().destroyedShipsByTeam().get(team)));
        assertFalse(players.isRegisteredPlayer(captain));
        crew.leave(dark);
        players.unregisterPlayer(dark);
        game.releasePlayer(dark);
        String light = crew.startOwnShip(new Account("captain", "Captain", "CAP", "light", null), "torpedo-boat");
        var returned = game.snapshot().ships().stream().filter(s -> light.equals(s.controlledBy())).findFirst().orElseThrow();
        assertEquals(origin.x(), returned.x());
        assertEquals(origin.z(), returned.z());
        assertEquals(7, game.snapshot().killsByPlayer().get(light));
    }

    @Test void personalScoreExpiresAfterFiveMinutesAwayButPositionAndTeamScoresRemain() {
        var first = start();
        crew.startOwnShip(account("OTHER"), "torpedo-boat"); // This round remains occupied while the captain is away.
        var origin = ship(first.shipId());
        game.restorePersonalScore(captain, 7);
        var teamScores = game.snapshot().destroyedShipsByTeam();
        crew.departForSelection("captain");
        aimClock += 299_999;
        String returned = crew.startOwnShip(new Account("captain", "Captain", "CAP", "light", null), "submarine");
        assertEquals(7, game.snapshot().killsByPlayer().get(returned));
        crew.departForSelection("captain");
        aimClock += 300_000;
        String expired = crew.startOwnShip(new Account("captain", "Captain", "CAP", "dark", null), "submarine");
        assertEquals(0, game.snapshot().killsByPlayer().get(expired));
        var restored = game.snapshot().ships().stream().filter(s -> expired.equals(s.controlledBy())).findFirst().orElseThrow();
        assertEquals(origin.x(), restored.x());
        assertEquals(origin.z(), restored.z());
        teamScores.forEach((team, score) -> assertEquals(score, game.snapshot().destroyedShipsByTeam().get(team)));
    }

    @Test void recruitmentAfterFiveMinutesAwayResetsOnlyApplicantsScore() {
        start();
        game.restorePersonalScore(captain, 9);
        String previous = crew.startOwnShip(account("GUN"), "submarine");
        game.restorePersonalScore(previous, 5);
        crew.departForSelection("GUN");
        aimClock += 300_000;
        crew.join(captain, account("GUN"));
        assertEquals(0, game.snapshot().killsByPlayer().get(player("GUN")));
        assertEquals(9, game.snapshot().killsByPlayer().get(captain));
    }

    @Test void changingOwnShipLeavesOtherCrewMembersOnTheirShip() {
        var first = start();
        crew.join(captain, account("GUN"));
        String gunner = player("GUN");
        game.restorePersonalScore(gunner, 3);
        crew.startOwnShip(new Account("captain", "Captain", "CAP", "dark", null), "submarine");
        assertEquals(first.shipId(), crew.view(gunner).shipId());
        assertEquals("light", ship(first.shipId()).teamId());
        assertEquals(3, game.snapshot().killsByPlayer().get(gunner));
    }

    @Test void recruitmentKeepsPersonalScoreButAdoptsDestinationPosition() {
        var destination = start();
        String previous = crew.startOwnShip(account("GUN"), "submarine");
        game.restorePersonalScore(previous, 5);
        crew.departForSelection("GUN");
        var joined = crew.join(captain, account("GUN"));
        assertEquals(destination.shipId(), joined.shipId());
        assertEquals(5, game.snapshot().killsByPlayer().get(player("GUN")));
        var target = ship(destination.shipId());
        String departed = crew.startOwnShip(account("GUN"), "submarine");
        var own = game.snapshot().ships().stream().filter(s -> departed.equals(s.controlledBy())).findFirst().orElseThrow();
        assertTrue(Math.hypot(target.x() - own.x(), target.z() - own.z()) <= 80.001);
        assertTrue(Math.hypot(target.x() - own.x(), target.z() - own.z()) >= 35);
        assertEquals(5, game.snapshot().killsByPlayer().get(departed));
    }
}
