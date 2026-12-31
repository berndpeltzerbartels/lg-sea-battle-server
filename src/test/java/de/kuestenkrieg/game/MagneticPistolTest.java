package de.kuestenkrieg.game;

import de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig;
import de.kuestenkrieg.webapp.gameconfig.SubmarineBotConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** A submarine at periscope depth can only be hit at its tower: a flat torpedo over bow or stern runs on. */
class MagneticPistolTest {
    private static final double SCALE = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    private static final double PERISCOPE = -1.86 * SCALE;
    private static final double DEEP = -6.42 * SCALE;

    /** Fires straight ahead across the target's tower. */
    private static String fire(double targetY, String depthState, double probability) {
        // Half a model unit toward the bow: on the tower, clear of the periscope masts.
        return fire(targetY, depthState, probability, .5 * SCALE);
    }

    /**
     * Fires straight ahead (north) across the target, which lies east-west with its tower on the torpedo track
     * shifted by alongTrack world units toward the target's bow.
     */
    private static String fire(double targetY, String depthState, double probability, double alongTrack) {
        WorldMap map = new WorldMap(99031, List.of());
        NavigationService navigation = new NavigationService();
        var config = new GameRuntimeConfig(GameRuntimeConfig.defaults().torpedoBoatBot(),
                SubmarineBotConfig.defaults().withMagneticPistolProbability(probability), null);
        double trackX = muzzleX(map, config);
        double targetX = trackX - alongTrack;
        GameSession session = new GameSession(new GameSetup("magnetic", map, List.of(
                new FleetSetup("light", List.of(new VehicleSetup("shooter", "light", new Vector2(0, 0),
                        0, "gunner", 2, 0, 0, "torpedo-boat", 0))),
                new FleetSetup("dark", List.of(new VehicleSetup("target", "dark", new Vector2(targetX, 150),
                        Math.PI / 2, "target-player", 2, 0, 0, "submarine", targetY)))), List.of()), () -> config);
        session.updatePlayerState(new PlayerStateUpdate("target-player", "dark", targetX, 150, Math.PI / 2, 0, 0, 2, 0, 0,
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

    /** Where the shooter's torpedo runs: fired once alone, its x after launch. */
    private static double muzzleX(WorldMap map, GameRuntimeConfig config) {
        GameSession session = new GameSession(new GameSetup("muzzle", map, List.of(
                new FleetSetup("light", List.of(new VehicleSetup("shooter", "light", new Vector2(0, 0),
                        0, "gunner", 2, 0, 0, "torpedo-boat", 0)))), List.of()), () -> config);
        session.fireTorpedo(new FireTorpedoRequest("gunner", "light"));
        session.update(.1, new RadarService(), new NavigationService(), map);
        return session.snapshot().torpedoes().get(0).x();
    }

    @Test
    void passesOverTheBowOrSternOfASubmarineAtPeriscopeDepth() {
        assertEquals("none", fire(PERISCOPE, "periscope", 1, 8), "over the bow");
        assertEquals("none", fire(PERISCOPE, "periscope", 1, -8), "over the stern");
    }

    @Test
    void detonatesOverTheTowerOfASubmarineAtPeriscopeDepth() {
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
