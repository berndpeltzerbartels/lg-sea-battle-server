package de.kuestenkrieg.game;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameStateServiceTest {

    @Test
    void fireTorpedoReturnsFreshSnapshot() {
        GameStateService service = new GameStateService(
                new DefaultGameSetupFactory(new WorldMapService()),
                new RadarService(),
                new NavigationService(),
                TestGameConfigService.defaults()
        );
        GameSnapshot before = service.snapshot();

        GameSnapshot after = service.fireTorpedo(new FireTorpedoRequest(
                "player-BP-test", "light", "torpedo-boat", 0, 0, 0, 0, 0, 2, 0, -1, 1
        ));

        assertEquals(before.torpedoes().size() + 1, after.torpedoes().size());
        assertEquals(after.torpedoes().size(), service.snapshot().torpedoes().size());
    }

    @Test
    void freshServiceStartPublishesScoutPlanes() {
        GameStateService service = new GameStateService(
                new DefaultGameSetupFactory(new WorldMapService()),
                new RadarService(),
                new NavigationService(),
                TestGameConfigService.defaults()
        );

        long planes = service.snapshot().ships().stream()
                .filter(ship -> "scout-plane".equals(ship.vehicleType()))
                .count();

        assertEquals(2, planes);
    }

    @Test
    void canResetToInlineScenarioForBrowserTests() {
        GameStateService service = new GameStateService(
                new DefaultGameSetupFactory(new WorldMapService()),
                new RadarService(),
                new NavigationService(),
                TestGameConfigService.defaults()
        );

        GameSnapshot snapshot = service.resetToScenario(new ScenarioGameRequest("bernd", """
                scenario: inline-browser-test
                map:
                .1.2.
                objects:
                1: ship light human [orientation: 90°]
                2: plane dark bot [orientation: 270°, height: 110m]
                """));

        assertEquals(2, snapshot.ships().size());
        assertEquals("light-S1", snapshot.ships().get(0).id());
        assertEquals("dark-F2", snapshot.ships().get(1).id());
        assertEquals(110, snapshot.ships().get(1).y(), 0.001);
    }

    @Test
    void fireTorpedoUsesNavigationStateFromFireRequest() {
        GameStateService service = new GameStateService(
                new DefaultGameSetupFactory(new WorldMapService()),
                new RadarService(),
                new NavigationService(),
                TestGameConfigService.defaults()
        );
        service.resetToSetup("ram-side");
        String playerId = "player-red-test";
        String teamId = "red";
        double x = 2;
        double z = 0;
        service.updatePlayerState(new PlayerStateUpdate(
                playerId, teamId, x, z, 0, 0, 0, 2, 0, 1, false, "torpedo-boat"
        ));

        double heading = Math.PI / 2;
        GameSnapshot after = service.fireTorpedo(new FireTorpedoRequest(
                playerId, teamId, "torpedo-boat", x, z, heading, 5, 0.1, 7, 12, 1, 2
        ));

        TorpedoSnapshot torpedo = after.torpedoes().get(after.torpedoes().size() - 1);
        assertEquals(x + 15, torpedo.x(), 1.0);
        assertEquals(z - 1.68, torpedo.z(), 0.2);
        assertEquals(heading, torpedo.heading(), 0.001);
    }

    @Test
    void playerStateUpdateIsPublishedImmediatelyForReload() {
        GameStateService service = new GameStateService(
                new DefaultGameSetupFactory(new WorldMapService()),
                new RadarService(),
                new NavigationService(),
                TestGameConfigService.defaults()
        );
        GameSnapshot setup = service.resetToScenario(new ScenarioGameRequest("bernd", """
                scenario: reload-submarine-sync-test
                map:
                .....
                ..1..
                .....
                objects:
                1: submarine light human [orientation: 90°, speed: 0knt]
                """));
        String playerId = setup.ships().get(0).controlledBy();

        GameSnapshot afterUpdate = service.updatePlayerState(new PlayerStateUpdate(
                playerId, "light", 48, 12, Math.PI / 2, 6, 0.08, 7, 4, 1, false,
                "submarine", -0.6, 0, null, null, null, null, "periscope"
        ));
        GameSnapshot afterImmediateReloadRead = service.snapshot();

        VehicleSnapshot returnedSubmarine = afterUpdate.ships().stream()
                .filter(ship -> playerId.equals(ship.controlledBy()))
                .findFirst()
                .orElseThrow();
        VehicleSnapshot reloadedSubmarine = afterImmediateReloadRead.ships().stream()
                .filter(ship -> playerId.equals(ship.controlledBy()))
                .findFirst()
                .orElseThrow();
        assertEquals(48, returnedSubmarine.x(), 0.001);
        assertEquals(12, returnedSubmarine.z(), 0.001);
        assertEquals(6, returnedSubmarine.speed(), 0.001);
        assertEquals(7, returnedSubmarine.engineOrder());
        assertEquals(4, returnedSubmarine.rudderDegrees());
        assertEquals("submarine", returnedSubmarine.vehicleType());
        assertEquals("periscope", returnedSubmarine.depthState());
        assertEquals(returnedSubmarine.x(), reloadedSubmarine.x(), 0.001);
        assertEquals(returnedSubmarine.z(), reloadedSubmarine.z(), 0.001);
        assertEquals(returnedSubmarine.speed(), reloadedSubmarine.speed(), 0.001);
        assertEquals(returnedSubmarine.engineOrder(), reloadedSubmarine.engineOrder());
        assertEquals(returnedSubmarine.depthState(), reloadedSubmarine.depthState());
    }

    @Test
    void fireTorpedoPublishesAcceptedTubeSide() {
        GameStateService service = new GameStateService(
                new DefaultGameSetupFactory(new WorldMapService()),
                new RadarService(),
                new NavigationService(),
                TestGameConfigService.defaults()
        );

        GameSnapshot after = service.fireTorpedo(new FireTorpedoRequest(
                "player-BP-test", "light", "torpedo-boat", 0, 0, 0, 0, 0, 2, 0, -1, 1
        ));

        TorpedoSnapshot torpedo = after.torpedoes().get(after.torpedoes().size() - 1);
        assertEquals(-1, torpedo.tubeSide());
    }

    @Test
    void submarineDepthStateIsPublishedInSnapshot() {
        NavigationService navigationService = new NavigationService();
        GameSession session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).defaultSetup());
        session.assignPlayerVehicle("player-BP-test", "light", "submarine");
        // At its spawn: an arbitrary map point may lie too close to land for the full hull.
        VehicleSnapshot start = session.snapshot().ships().stream()
                .filter(ship -> "player-BP-test".equals(ship.controlledBy())).findFirst().orElseThrow();

        GameSnapshot snapshot = session.updatePlayerState(new PlayerStateUpdate(
                "player-BP-test", "light", start.x(), start.z(), start.heading(), 0, 0, 2, 0, 1, true,
                "submarine", -0.72, 0, null, null, null, null, "periscope"
        ), navigationService, session.worldMap());

        VehicleSnapshot submarine = snapshot.ships().stream()
                .filter(ship -> "player-BP-test".equals(ship.controlledBy()))
                .findFirst()
                .orElseThrow();
        assertEquals("submarine", submarine.vehicleType());
        assertEquals("periscope", submarine.depthState());
        assertEquals(-0.72, submarine.y(), 0.001);
    }

    @Test
    void fullySubmergedSubmarineFiresTorpedoAtItsDepth() {
        NavigationService navigationService = new NavigationService();
        GameSession session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).defaultSetup());
        session.assignPlayerVehicle("player-BP-test", "light", "submarine");
        // At its spawn: an arbitrary map point may lie too close to land for the full hull.
        VehicleSnapshot start = session.snapshot().ships().stream()
                .filter(ship -> "player-BP-test".equals(ship.controlledBy())).findFirst().orElseThrow();
        session.updatePlayerState(new PlayerStateUpdate(
                "player-BP-test", "light", start.x(), start.z(), start.heading(), 0, 0, 2, 0, 1, true,
                "submarine", SeaBattleGameConfig.SUBMARINE_DEEP_Y, 0, null, null, null, null, "submerged"
        ), navigationService, session.worldMap());

        GameSnapshot after = session.fireTorpedo(new FireTorpedoRequest(
                "player-BP-test", "light", "submarine", start.x(), start.z(), start.heading(), 0, 0, 2, 0,
                SeaBattleGameConfig.SUBMARINE_DEEP_Y, 0, -1, 2, "submerged"
        ));

        assertEquals(1, after.torpedoes().size());
        assertEquals(SeaBattleGameConfig.SUBMARINE_DEEP_Y + .2 * SeaBattleGameConfig.TORPEDO_BOAT_SCALE,
                after.torpedoes().get(0).y(), .001);
    }

    @Test
    void submarineAcceptsWiderRudderAngleThanTorpedoBoat() {
        NavigationService navigationService = new NavigationService();
        WorldMap worldMap = new WorldMap(9021, List.of());
        Vehicle submarine = new Submarine("blue-sub", "blue", new Vector2(0, 0), 0, "player-blue");
        submarine.applyPlayerState(new PlayerStateUpdate(
                "player-blue", "blue", 0, 0, 0, 0, 0, 2, 45, 0, true,
                "submarine", 0, 0, null, null, null, null, "surface"
        ), navigationService, worldMap);

        Vehicle torpedoBoat = new TorpedoBoat("red-boat", "red", new Vector2(0, 0), 0, "player-red");
        torpedoBoat.applyPlayerState(new PlayerStateUpdate(
                "player-red", "red", 0, 0, 0, 0, 0, 2, 45, 0, true,
                "torpedo-boat"
        ), navigationService, worldMap);

        assertEquals(45, submarine.snapshot().rudderDegrees());
        assertEquals(35, torpedoBoat.snapshot().rudderDegrees());
    }

    @Test
    void submarineDepthControlsRadarVisibility() {
        RadarService radarService = new RadarService();
        NavigationService navigationService = new NavigationService();
        WorldMap worldMap = new WorldMap(9020, List.of());
        Vehicle surfaceShip = new TorpedoBoat("red-1", "red", new Vector2(0, 0), 0, "scenario");
        Vehicle scoutPlane = new TorpedoBoat("red-plane", "red", new Vector2(0, 0), 0, "scenario");
        scoutPlane = scoutPlane.convertedTo("scout-plane");
        Vehicle submarine = new Submarine("blue-1", "blue", new Vector2(80, 0), 0, "player-blue");

        submarine.applyPlayerState(new PlayerStateUpdate(
                "player-blue", "blue", 80, 0, 0, 0, 0, 2, 0, 0, true,
                "submarine", 0, 0, null, null, null, null, "periscope"
        ), navigationService, worldMap);

        assertFalse(radarService.isVisible(surfaceShip, submarine, worldMap));
        assertFalse(radarService.isVisible(scoutPlane, submarine, worldMap));

        submarine.applyPlayerState(new PlayerStateUpdate(
                "player-blue", "blue", 80, 0, 0, 0, 0, 2, 0, 0, true,
                "submarine", 0, 0, null, null, null, null, "submerged"
        ), navigationService, worldMap);

        assertFalse(radarService.isVisible(surfaceShip, submarine, worldMap));
        assertFalse(radarService.isVisible(scoutPlane, submarine, worldMap));
    }

    @Test
    void tickPausesWithoutConnectedPlayersWithoutMovingShips() {
        GameStateService service = new GameStateService(
                new DefaultGameSetupFactory(new WorldMapService()),
                new RadarService(),
                new NavigationService(),
                TestGameConfigService.defaults()
        );

        GameSnapshot before = service.snapshot();
        VehicleSnapshot beforeShip = before.ships().get(0);
        GameSnapshot after = service.tick(1);
        VehicleSnapshot afterShip = after.ships().stream()
                .filter(ship -> ship.id().equals(beforeShip.id()))
                .findFirst()
                .orElseThrow();

        assertEquals(before.t(), after.t());
        assertEquals(beforeShip.x(), afterShip.x());
        assertEquals(beforeShip.z(), afterShip.z());
    }

    @Test
    void tickAdvancesIdleTimeForConnectedPlayerWithoutMovingShips() {
        GameStateService service = new GameStateService(
                new DefaultGameSetupFactory(new WorldMapService()),
                new RadarService(),
                new NavigationService(),
                TestGameConfigService.defaults()
        );
        service.connectPlayer("player-BP-test");

        GameSnapshot before = service.snapshot();
        VehicleSnapshot beforeShip = before.ships().get(0);
        GameSnapshot after = service.tick(1);
        VehicleSnapshot afterShip = after.ships().stream()
                .filter(ship -> ship.id().equals(beforeShip.id()))
                .findFirst()
                .orElseThrow();

        assertTrue(after.t() > before.t());
        assertEquals(beforeShip.x(), afterShip.x());
        assertEquals(beforeShip.z(), afterShip.z());
    }

    @Test
    void tickContinuesHumanShipFromLastCommand() {
        GameStateService service = new GameStateService(
                new DefaultGameSetupFactory(new WorldMapService()),
                new RadarService(),
                new NavigationService(),
                TestGameConfigService.defaults()
        );
        String playerId = "player-BP-test";
        service.connectPlayer(playerId);
        service.assignPlayerVehicle(playerId, "light", "submarine");
        service.updatePlayerState(new PlayerStateUpdate(
                playerId, "light", 0, 0, 0, 6, 0, 7, 0, 1, true,
                "submarine", -0.6, 0, null, null, null, null, "periscope"
        ));

        GameSnapshot after = service.tick(1);
        VehicleSnapshot afterShip = after.ships().stream()
                .filter(ship -> playerId.equals(ship.controlledBy()))
                .findFirst()
                .orElseThrow();

        assertTrue(afterShip.z() > 0);
        assertEquals("periscope", afterShip.depthState());
        assertEquals(-0.6, afterShip.y(), 0.001);
    }
}
