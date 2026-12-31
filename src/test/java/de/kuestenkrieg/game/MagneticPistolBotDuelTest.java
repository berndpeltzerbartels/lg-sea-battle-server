package de.kuestenkrieg.game;

import de.kuestenkrieg.webapp.gameconfig.BotCombatConfig;
import de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig;
import de.kuestenkrieg.webapp.gameconfig.SubmarineBotConfig;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Bots know that a player's submarine at periscope depth can only be hit at its tower, and aim for it. */
class MagneticPistolBotDuelTest {
    private static final double SCALE = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    private static final double PERISCOPE = -1.86 * SCALE;
    private static final int TRIALS = 24;

    private record Result(int shots, int torpedoKills, int otherKills) {}

    private static Result duel(String hunterType, int trial, double probability) {
        var config = new GameRuntimeConfig(BotCombatConfig.defaults(),
                SubmarineBotConfig.defaults().withMagneticPistolProbability(probability), null);
        WorldMap map = new WorldMap(99021, List.of());
        NavigationService navigation = new NavigationService();
        RadarService radar = new RadarService();
        // The target crosses ahead at half speed; a moving periscope is what the bot can spot.
        double speed = 4.6, heading = (trial % 2 == 0 ? 1 : -1) * (Math.PI / 2 + (trial % 6 - 2.5) * .12);
        double x = -Math.sin(heading) * 60 + (trial / 6) * 10, z = 110 + (trial % 3) * 12;
        GameSession session = new GameSession(new GameSetup("magnetic-duel-" + trial, map, List.of(
                new FleetSetup("light", List.of(new VehicleSetup("hunter-" + trial, "light", new Vector2(0, 0),
                        0, "bot", 2, 0, 0, hunterType, 0))),
                new FleetSetup("dark", List.of(new VehicleSetup("target", "dark", new Vector2(x, z),
                        heading, "captain", 2, 0, 0, "submarine", PERISCOPE)))), List.of()), () -> config);
        session.updatePlayerState(new PlayerStateUpdate("captain", "dark", x, z, heading, 0, 0, 2, 0, 0,
                false, "submarine", PERISCOPE, 0, null, null, null, null, "periscope"), navigation, map);
        Set<String> shots = new HashSet<>();
        for (int tick = 0; tick < 900; tick++) {
            x += Math.sin(heading) * speed * .1;
            z += Math.cos(heading) * speed * .1;
            session.updatePlayerState(new PlayerStateUpdate("captain", "dark", x, z, heading, speed, 0, 3, 0, 0,
                    false, "submarine", PERISCOPE, 0, null, null, null, null, "periscope"), navigation, map);
            session.update(.1, radar, navigation, map);
            var state = session.snapshot();
            for (var torpedo : state.torpedoes()) if (torpedo.shipId().startsWith("hunter")) shots.add(torpedo.id());
            if (state.torpedoImpacts().stream().anyMatch(impact -> "ship-hit".equals(impact.reason())
                    && "target".equals(impact.targetShipId()))) return new Result(shots.size(), 1, 0);
            if (state.ships().stream().anyMatch(ship -> "target".equals(ship.id()) && !"active".equals(ship.state())))
                return new Result(shots.size(), 0, 1);
        }
        return new Result(shots.size(), 0, 0);
    }

    private static Result total(String hunterType, double probability) {
        int shots = 0, torpedoKills = 0, otherKills = 0;
        for (int trial = 0; trial < TRIALS; trial++) {
            Result result = duel(hunterType, trial, probability);
            shots += result.shots();
            torpedoKills += result.torpedoKills();
            otherKills += result.otherKills();
        }
        System.out.printf("Magnetic duel %s p=%.1f: shots=%d torpedo kills=%d ram/other kills=%d of %d%n",
                hunterType, probability, shots, torpedoKills, otherKills, TRIALS);
        return new Result(shots, torpedoKills, otherKills);
    }

    @Test
    void torpedoBoatBotsTorpedoAPeriscopeSubmarine() {
        Result result = total("torpedo-boat", 1);
        assertTrue(result.shots() > 0, "Torpedo boat bots must torpedo a boat at periscope depth");
        assertTrue(result.torpedoKills() > 0);
    }

    @Test
    void submarineBotsOnlyFireWhenTheTowerIsOnTheTrack() {
        // Circling at its attack range, a submarine bot seldom gets the tower on its track: it holds its fire
        // instead of sending torpedoes past bow or stern.
        Result result = total("submarine", 1);
        assertTrue(result.shots() <= result.torpedoKills() + 2, "shots " + result.shots() + ", kills " + result.torpedoKills());
    }

    @Test
    void withoutTheMagneticPistolBotsHoldTheirTorpedoes() {
        assertEquals(0, total("torpedo-boat", 0).shots());
    }
}
