package de.kuestenkrieg.game;

import de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig;
import de.kuestenkrieg.webapp.gameconfig.SubmarineBotConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** A flat torpedo running over a submarine at periscope depth sets off its magnetic pistol. */
class MagneticPistolTest {
    private static final double SCALE = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    private static final double PERISCOPE = -1.86 * SCALE;
    private static final double DEEP = -6.42 * SCALE;

    /** Fires straight ahead across the target's hull, away from its periscope mast. */
    private static String fire(double targetY, String depthState, double probability) {
        WorldMap map = new WorldMap(99031, List.of());
        NavigationService navigation = new NavigationService();
        var config = new GameRuntimeConfig(GameRuntimeConfig.defaults().torpedoBoatBot(),
                SubmarineBotConfig.defaults().withMagneticPistolProbability(probability), null);
        GameSession session = new GameSession(new GameSetup("magnetic", map, List.of(
                new FleetSetup("light", List.of(new VehicleSetup("shooter", "light", new Vector2(0, 0),
                        0, "gunner", 2, 0, 0, "torpedo-boat", 0))),
                new FleetSetup("dark", List.of(new VehicleSetup("target", "dark", new Vector2(8, 150),
                        Math.PI / 2, "target-player", 2, 0, 0, "submarine", targetY)))), List.of()), () -> config);
        session.updatePlayerState(new PlayerStateUpdate("target-player", "dark", 8, 150, Math.PI / 2, 0, 0, 2, 0, 0,
                false, "submarine", targetY, 0, null, null, null, null, depthState), navigation, map);
        session.fireTorpedo(new FireTorpedoRequest("gunner", "light"));
        for (int tick = 0; tick < 150; tick++) {
            session.update(.1, new RadarService(), navigation, map);
            var impact = session.snapshot().torpedoImpacts().stream()
                    .filter(candidate -> "target".equals(candidate.targetShipId())).findFirst();
            if (impact.isPresent()) return impact.get().reason();
        }
        return "none";
    }

    @Test
    void detonatesOverASubmarineAtPeriscopeDepth() {
        assertEquals("ship-hit", fire(PERISCOPE, "periscope", 1));
    }

    @Test
    void aDudRunsOn() {
        assertEquals("none", fire(PERISCOPE, "periscope", 0));
    }

    @Test
    void cannotReachADeepSubmarine() {
        assertEquals("none", fire(DEEP, "submerged", 1));
    }
}
