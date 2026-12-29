package de.kuestenkrieg.game;

import de.kuestenkrieg.webapp.gameconfig.BotCombatConfig;
import de.kuestenkrieg.webapp.gameconfig.GameRuntimeConfig;
import de.kuestenkrieg.webapp.gameconfig.SubmarineBotConfig;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** A submarine bot attacks a player's submarine at periscope depth with deep-set torpedoes, not too well. */
class SubmarinePeriscopeDuelTest {
    private static final double SCALE = SeaBattleGameConfig.TORPEDO_BOAT_SCALE;
    private static final double PERISCOPE = -1.86 * SCALE;
    private static final int TRIALS = 24;

    private record Result(int shots, int hits) {}

    private static Result duel(int trial, double periscopeAimError) {
        var config = new GameRuntimeConfig(BotCombatConfig.defaults(),
                SubmarineBotConfig.defaults().withPeriscopeAimErrorAngle(periscopeAimError), null);
        WorldMap map = new WorldMap(99021, List.of());
        NavigationService navigation = new NavigationService();
        RadarService radar = new RadarService();
        // The target crosses ahead at half speed; a moving periscope is what the bot can spot.
        double speed = 4.6, heading = (trial % 2 == 0 ? 1 : -1) * (Math.PI / 2 + (trial % 6 - 2.5) * .12);
        double x = -Math.sin(heading) * 60 + (trial / 6) * 10, z = 110 + (trial % 3) * 12;
        GameSession session = new GameSession(new GameSetup("periscope-duel-" + trial, map, List.of(
                new FleetSetup("light", List.of(new VehicleSetup("hunter-" + trial, "light", new Vector2(0, 0),
                        0, "bot", 2, 0, 0, "submarine", 0))),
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
            for (var torpedo : state.torpedoes())
                if (torpedo.shipId().startsWith("hunter") && Math.abs(torpedo.y() - GameRules.TORPEDO_DEEP_RUN_Y) < .01)
                    shots.add(torpedo.id());
            if (state.torpedoImpacts().stream().anyMatch(impact -> "ship-hit".equals(impact.reason())
                    && "target".equals(impact.targetShipId()))) return new Result(shots.size(), 1);
        }
        return new Result(shots.size(), 0);
    }

    private static Result total(double periscopeAimError) {
        int shots = 0, hits = 0;
        for (int trial = 0; trial < TRIALS; trial++) {
            Result result = duel(trial, periscopeAimError);
            shots += result.shots();
            hits += result.hits();
        }
        return new Result(shots, hits);
    }

    @Test
    void submarineBotsTorpedoSubmarinesAtPeriscopeDepthButMissMoreOftenThanWhenAimingPrecisely() {
        Result precise = total(0);
        Result tuned = total(SubmarineBotConfig.defaults().periscopeAimErrorAngle());
        System.out.printf("Periscope duel precise: shots=%d hits=%d/%d; default error: shots=%d hits=%d/%d%n",
                precise.shots(), precise.hits(), TRIALS, tuned.shots(), tuned.hits(), TRIALS);
        assertTrue(precise.shots() > 0, "Submarine bots must now fire deep-set torpedoes");
        assertTrue(tuned.shots() > 0);
        double preciseRate = (double) precise.hits() / precise.shots();
        double tunedRate = (double) tuned.hits() / tuned.shots();
        assertTrue(tunedRate < preciseRate, "The periscope aim error must cost hits");
        assertTrue(tunedRate < .6, "Not too good: at most about every second deep-set shot hits");
    }
}
