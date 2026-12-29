package de.kuestenkrieg.game;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** A periscope-depth torpedo fired from a deep boat climbs; too close, it runs under its target. */
class PeriscopeTorpedoClimbTest {
    private static final double SCALE = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    private static final double PERISCOPE = -1.86 * SCALE;
    private static final double DEEP = -6.42 * SCALE;

    private record Shot(String reason, double launchY, double verticalSpeed) {}

    private static Shot fire(double distance) {
        WorldMap map = new WorldMap(99031, List.of());
        NavigationService navigation = new NavigationService();
        GameSession session = new GameSession(new GameSetup("climb", map, List.of(
                new FleetSetup("light", List.of(new VehicleSetup("shooter", "light", new Vector2(0, 0),
                        0, "gunner", 2, 0, 0, "submarine", DEEP))),
                new FleetSetup("dark", List.of(new VehicleSetup("target", "dark", new Vector2(2, distance),
                        Math.PI / 2, "target-player", 2, 0, 0, "submarine", PERISCOPE)))), List.of()));
        session.updatePlayerState(new PlayerStateUpdate("gunner", "light", 0, 0, 0, 0, 0, 2, 0, 0,
                false, "submarine", DEEP, 0, null, null, null, null, "submerged"), navigation, map);
        session.updatePlayerState(new PlayerStateUpdate("target-player", "dark", 2, distance, Math.PI / 2, 0, 0, 2, 0, 0,
                false, "submarine", PERISCOPE, 0, null, null, null, null, "periscope"), navigation, map);
        session.fireTorpedo(new FireTorpedoRequest("gunner", "light", "submarine", 0, 0, 0, 0, 0, 2, 0, 0, 0,
                null, DEEP, "submerged", "deep"));
        var launched = session.snapshot().torpedoes().get(0);
        for (int tick = 0; tick < 150; tick++) {
            session.update(.1, new RadarService(), navigation, map);
            var impact = session.snapshot().torpedoImpacts().stream()
                    .filter(candidate -> "target".equals(candidate.targetShipId())).findFirst();
            if (impact.isPresent()) return new Shot(impact.get().reason(), launched.y(), launched.verticalSpeed());
        }
        return new Shot("none", launched.y(), launched.verticalSpeed());
    }

    @Test
    void climbsFromTheBoatsDepthAndHitsATargetAtDistance() {
        Shot shot = fire(160);
        assertTrue(shot.launchY() < GameRules.TORPEDO_DEEP_RUN_Y - 5, "leaves the tube at the boat's depth");
        assertTrue(shot.verticalSpeed() > 0, "the browser receives the climb rate");
        assertEquals("ship-hit", shot.reason());
    }

    @Test
    void runsUnderATargetThatIsTooClose() {
        assertEquals("passed-under", fire(35).reason());
    }
}
