package dev.meak.seabattle.game;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SubmarineReverseSpeedTest {
    private final NavigationService navigation = new NavigationService();
    private final WorldMap world = new WorldMap(1, java.util.List.of());

    @Test
    void fullAsternNeverExceedsFourKnotsAtAnyDepthForBots() {
        for (String depth : java.util.List.of("surface", "periscope", "submerged")) {
            var sub = new Submarine("sub", "light", new Vector2(0, 0), 0, "bot");
            sub.botDepth(depth);
            sub.applyCommand(0, 0);
            for (int i = 0; i < 600; i++) {
                sub.update(.1, navigation, world);
                assertTrue(sub.speed() >= -4, depth);
            }
            assertEquals(-4, sub.speed(), 1e-8, depth);
        }
    }

    @Test
    void playerUpdatesAndTypeReplacementRespectTheSubmarineLimit() {
        var sub = new Submarine("sub", "light", new Vector2(0, 0), 0, "captain");
        sub.applyPlayerState(new PlayerStateUpdate("captain", "light", 0, 0, 0, -8, 0, 0, 0, 0, false, "submarine"), navigation, world);
        assertEquals(-4, sub.speed());
        var boat = new TorpedoBoat("boat", "light", new Vector2(0, 0), 0, "captain");
        boat.applyPlayerState(new PlayerStateUpdate("captain", "light", 0, 0, 0, -8, 0, 0, 0, 0, false, "torpedo-boat"), navigation, world);
        assertEquals(-8, boat.speed());
        var fleet = new Fleet("light", java.util.List.of(boat));
        assertEquals(-4, fleet.changeVehicleType(boat, "submarine").speed());
    }
}
