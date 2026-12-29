package de.kuestenkrieg.game;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TorpedoRunDepthTest {
    private static final double SCALE = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    private static final double PERISCOPE = -1.86 * SCALE;

    private record Outcome(String reason, double torpedoY) {}

    // A torpedo boat fires straight at a target 100 m ahead lying across its course.
    private static Outcome fire(String shooterType, String targetType, double targetY, String depthState, String runDepth) {
        WorldMap map = new WorldMap(99011, List.of());
        NavigationService navigation = new NavigationService();
        GameSession session = new GameSession(new GameSetup("run-depth", map, List.of(
                new FleetSetup("light", List.of(new VehicleSetup("shooter", "light", new Vector2(0, 0),
                        0, "gunner", 2, 0, 0, shooterType, 0))),
                new FleetSetup("dark", List.of(new VehicleSetup("target", "dark", new Vector2(2, 100),
                        Math.PI / 2, "target-player", 2, 0, 0, targetType, targetY)))), List.of()));
        session.updatePlayerState(new PlayerStateUpdate("gunner", "light", 0, 0, 0, 0, 0, 2, 0, 0,
                false, shooterType, 0, 0, null, null, null, null, "surface"), navigation, map);
        session.updatePlayerState(new PlayerStateUpdate("target-player", "dark", 2, 100, Math.PI / 2, 0, 0, 2, 0, 0,
                false, targetType, targetY, 0, null, null, null, null, depthState), navigation, map);
        session.fireTorpedo(new FireTorpedoRequest("gunner", "light", shooterType, 0, 0, 0, 0, 0, 2, 0, 0, 0,
                null, 0, "surface", runDepth));
        double y = session.snapshot().torpedoes().get(0).y();
        for (int tick = 0; tick < 150; tick++) {
            session.update(.1, new RadarService(), navigation, map);
            var impact = session.snapshot().torpedoImpacts().stream()
                    .filter(candidate -> "target".equals(candidate.targetShipId())).findFirst();
            if (impact.isPresent()) return new Outcome(impact.get().reason(), y);
        }
        return new Outcome("none", y);
    }

    @Test
    void flatTorpedoKeepsHittingSurfaceShips() {
        for (String target : List.of("torpedo-boat", "destroyer")) {
            Outcome outcome = fire("torpedo-boat", target, 0, "surface", "flat");
            assertEquals("ship-hit", outcome.reason(), target);
            assertEquals(.05, outcome.torpedoY(), .001);
        }
    }

    @Test
    void deepTorpedoRunsUnderEverySurfaceHullAndReportsIt() {
        for (String target : List.of("torpedo-boat", "destroyer")) {
            Outcome outcome = fire("submarine", target, 0, "surface", "deep");
            assertEquals("passed-under", outcome.reason(), target);
            assertEquals(GameRules.TORPEDO_DEEP_RUN_Y, outcome.torpedoY(), .001);
        }
    }

    @Test
    void onlyASubmarineCanSetItsTorpedoDeep() {
        assertEquals("ship-hit", fire("submarine", "submarine", PERISCOPE, "periscope", "deep").reason());
        for (String shooter : List.of("torpedo-boat", "destroyer")) {
            Outcome outcome = fire(shooter, "submarine", PERISCOPE, "periscope", "deep");
            assertEquals("passed-over", outcome.reason(), shooter);
            assertEquals(.05, outcome.torpedoY(), .001, shooter);
        }
    }

    @Test
    void flatTorpedoRunsOverSubmarineAtPeriscopeDepthAndReportsIt() {
        assertEquals("passed-over", fire("torpedo-boat", "submarine", PERISCOPE, "periscope", "flat").reason());
    }

    @Test
    void missingRunDepthMeansFlat() {
        assertEquals("ship-hit", fire("torpedo-boat", "torpedo-boat", 0, "surface", null).reason());
        assertEquals(TorpedoRunDepth.FLAT, TorpedoRunDepth.from("unknown"));
    }
}
