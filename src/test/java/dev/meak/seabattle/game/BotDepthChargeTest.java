package dev.meak.seabattle.game;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BotDepthChargeTest {
    private final RadarService radar = new RadarService();
    private final NavigationService navigation = new NavigationService();

    private GameSession session(String controller, String boatType, String targetTeam, String depth, double distance) {
        var boat = new VehicleSetup("boat", "light", new Vector2(0, 0), 0, controller, 2, 0, 999, boatType, 0);
        var target = new VehicleSetup("sub", targetTeam, new Vector2(distance, 0), 0, "player-DIV-test", 2, 0, 999, "submarine", 0);
        var fleets = targetTeam.equals("light") ? List.of(new FleetSetup("light", List.of(boat, target)))
                : List.of(new FleetSetup("light", List.of(boat)), new FleetSetup(targetTeam, List.of(target)));
        var session = new GameSession(new GameSetup("bot-charges", new WorldMap(42, List.of()), fleets,
                List.of(new Vector2(1000, 1000))));
        position(session, targetTeam, depth, distance);
        return session;
    }

    private void position(GameSession s, String team, String depth, double distance) {
        double y = depth.equals("surface") ? 0 : depth.equals("periscope") ? -5.58 : SeaBattleGameConfig.SUBMARINE_DEEP_Y;
        s.updatePlayerState(new PlayerStateUpdate("player-DIV-test", team, distance, 0, 0, 0, 0, 2, 0, 0,
                false, "submarine", y, 0, null, null, null, null, depth), navigation, s.worldMap());
    }

    private void tick(GameSession s, double dt) { s.update(dt, radar, navigation, s.worldMap()); }

    @Test void dropsNormalSalvoOnNearbyEnemyAtEitherSubmergedDepth() {
        for (String depth : List.of("periscope", "submerged")) {
            var s = session("bot", "torpedo-boat", "dark", depth, 8);
            tick(s, 0);
            assertTrue(s.snapshot().depthCharges().isEmpty(), "Wait while first acquiring the echo");
            position(s, "dark", depth, 12);
            s.updateIdle(.5, radar, navigation, s.worldMap());
            tick(s, 0);
            assertEquals(1, s.snapshot().depthCharges().size());
            assertEquals("boat", s.snapshot().depthCharges().get(0).shipId());
            assertEquals(24, s.snapshot().depthCharges().get(0).radius());
            s.updateIdle(2.5, radar, navigation, s.worldMap());
            assertEquals(List.of("sub"), s.snapshot().depthCharges().get(0).targetShipIds());
            s.updateIdle(.5, radar, navigation, s.worldMap());
            assertEquals(3, s.snapshot().depthCharges().size());
        }
    }

    @Test void ignoresFriendlySurfacedAndDistantSubmarinesAndNonBotLaunchers() {
        for (var s : List.of(
                session("bot", "torpedo-boat", "light", "submerged", 8),
                session("bot", "torpedo-boat", "dark", "surface", 8),
                session("bot", "torpedo-boat", "dark", "submerged", 200),
                session("captain", "torpedo-boat", "dark", "submerged", 8),
                session("bot", "submarine", "dark", "submerged", 8),
                session("bot", "scout-plane", "dark", "submerged", 8))) {
            tick(s, 0);
            var target = s.snapshot().ships().stream().filter(ship -> ship.id().equals("sub")).findFirst().orElseThrow();
            position(s, target.teamId(), target.depthState(), target.x() + 4);
            s.updateIdle(.5, radar, navigation, s.worldMap());
            tick(s, 0);
            assertTrue(s.snapshot().depthCharges().isEmpty());
        }
    }

    @Test void checksTwicePerSecondAndDoesNotQueueRepeatedSalvos() {
        var s = session("bot", "torpedo-boat", "dark", "submerged", 50);
        tick(s, 0);
        position(s, "dark", "submerged", 8);
        tick(s, .1);
        assertTrue(s.snapshot().depthCharges().isEmpty());
        tick(s, .4);
        assertTrue(s.snapshot().depthCharges().isEmpty(), "Echo is still rising");
        position(s, "dark", "submerged", 12);
        tick(s, .5);
        assertEquals(1, s.snapshot().depthCharges().size());
        for (int i = 0; i < 10; i++) tick(s, .1);
        assertEquals(1, s.snapshot().depthCharges().size());
        assertFalse(s.snapshot().depthChargeControls().get("boat").queued());
    }

    @Test void exportVictimNotificationBrowserFixture() throws Exception {
        var s = session("bot", "torpedo-boat", "dark", "submerged", 8);
        var before = s.snapshot();
        tick(s, 0);
        position(s, "dark", "submerged", 12);
        s.updateIdle(.5, radar, navigation, s.worldMap());
        tick(s, 0);
        s.updateIdle(2.5, radar, navigation, s.worldMap());
        var after = s.snapshot();
        assertEquals(List.of("sub"), after.depthCharges().get(0).targetShipIds());
        var output = java.nio.file.Path.of("build/test-fixtures/depth-charge-victim.json");
        java.nio.file.Files.createDirectories(output.getParent());
        java.nio.file.Files.writeString(output, new com.google.gson.Gson().toJson(
                java.util.Map.of("before", before, "after", after)));
    }
}
