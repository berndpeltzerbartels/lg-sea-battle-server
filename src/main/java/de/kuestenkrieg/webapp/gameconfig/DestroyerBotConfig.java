package de.kuestenkrieg.webapp.gameconfig;

import java.util.List;
import static de.kuestenkrieg.webapp.gameconfig.GameConfigParameterType.*;

/**
 * The bot gunners of the destroyers: ranges, spread, salvo rhythm, traverse and periscope sighting.
 * Distances in world units, angles in radians, times in seconds.
 */
public record DestroyerBotConfig(
        double cannonRange,
        double flakRange,
        double cannonSpread,
        double flakSpread,
        double salvoInterval,
        double salvoJitter,
        double traverseFactor,
        double periscopeSightFactor) {
    public DestroyerBotConfig {
        if (traverseFactor <= 0 || traverseFactor > 1)
            throw new IllegalArgumentException("Bot-Geschütze drehen höchstens so schnell wie ein Mensch.");
    }

    public static DestroyerBotConfig defaults() {
        return new DestroyerBotConfig(700, 520, 0.008, 0.025, 4.0, 1.5, 1.0, 0.7);
    }

    static DestroyerBotConfig fromParameters(List<GameConfigParameter> parameters) {
        var values = new GameConfigValues(parameters, GameConfigParameterGroup.DESTROYER_BOT);
        return new DestroyerBotConfig(
                values.number("CANNON_RANGE", DISTANCE),
                values.number("FLAK_RANGE", DISTANCE),
                values.number("CANNON_SPREAD", ANGLE),
                values.number("FLAK_SPREAD", ANGLE),
                values.number("SALVO_INTERVAL", SECONDS),
                values.number("SALVO_JITTER", SECONDS),
                values.number("TRAVERSE_FACTOR", NUMBER),
                values.number("PERISCOPE_SIGHT_FACTOR", NUMBER));
    }
}
