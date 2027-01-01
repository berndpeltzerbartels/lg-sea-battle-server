package de.kuestenkrieg.webapp.gameconfig;

import java.util.List;
import static de.kuestenkrieg.webapp.gameconfig.GameConfigParameterType.*;

/**
 * The bots of the destroyers: gunners' ranges, spread, salvo rhythm, traverse and periscope sighting,
 * the lookouts' torpedo sight range, reaction time and chance to evade, and the escort range.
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
        double periscopeSightFactor,
        double playerShipSpreadFactor,
        double torpedoSightRange,
        double torpedoReactionTime,
        double torpedoEvadeProbability,
        double escortRange) {
    public DestroyerBotConfig {
        if (traverseFactor <= 0 || traverseFactor > 1)
            throw new IllegalArgumentException("Bot-Geschütze drehen höchstens so schnell wie ein Mensch.");
        if (playerShipSpreadFactor < 0) throw new IllegalArgumentException("Der Streuungsfaktor darf nicht negativ sein.");
        if (torpedoSightRange < 0 || torpedoReactionTime < 0)
            throw new IllegalArgumentException("Sichtweite und Reaktionszeit für Torpedos dürfen nicht negativ sein.");
        if (torpedoEvadeProbability < 0 || torpedoEvadeProbability > 1)
            throw new IllegalArgumentException("Die Ausweichwahrscheinlichkeit liegt zwischen 0 und 1.");
        if (escortRange < 0) throw new IllegalArgumentException("Der Geleitabstand darf nicht negativ sein.");
    }

    public DestroyerBotConfig(double cannonRange, double flakRange, double cannonSpread, double flakSpread,
                              double salvoInterval, double salvoJitter, double traverseFactor, double periscopeSightFactor) {
        this(cannonRange, flakRange, cannonSpread, flakSpread, salvoInterval, salvoJitter, traverseFactor, periscopeSightFactor, 1.0,
                DEFAULT_TORPEDO_SIGHT_RANGE, DEFAULT_TORPEDO_REACTION_TIME, DEFAULT_TORPEDO_EVADE_PROBABILITY, DEFAULT_ESCORT_RANGE);
    }

    static final double DEFAULT_TORPEDO_SIGHT_RANGE = 320;
    static final double DEFAULT_TORPEDO_REACTION_TIME = 2.0;
    static final double DEFAULT_TORPEDO_EVADE_PROBABILITY = 0.75;
    static final double DEFAULT_ESCORT_RANGE = 700;

    public static DestroyerBotConfig defaults() {
        return new DestroyerBotConfig(700, 520, 0.006, 0.025, 4.0, 1.5, 1.0, 0.7, 1.0,
                DEFAULT_TORPEDO_SIGHT_RANGE, DEFAULT_TORPEDO_REACTION_TIME, DEFAULT_TORPEDO_EVADE_PROBABILITY, DEFAULT_ESCORT_RANGE);
    }

    /** The bot gunners aboard a player's destroyer: their spread scaled by {@link #playerShipSpreadFactor}. */
    public DestroyerBotConfig aboardPlayerShip() {
        if (playerShipSpreadFactor == 1.0) return this;
        return new DestroyerBotConfig(cannonRange, flakRange, cannonSpread * playerShipSpreadFactor, flakSpread * playerShipSpreadFactor,
                salvoInterval, salvoJitter, traverseFactor, periscopeSightFactor, 1.0,
                torpedoSightRange, torpedoReactionTime, torpedoEvadeProbability, escortRange);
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
                values.number("PERISCOPE_SIGHT_FACTOR", NUMBER),
                values.number("PLAYER_SHIP_SPREAD_FACTOR", NUMBER),
                values.number("TORPEDO_SIGHT_RANGE", DISTANCE),
                values.number("TORPEDO_REACTION_TIME", SECONDS),
                values.number("TORPEDO_EVADE_PROBABILITY", NUMBER),
                values.number("ESCORT_RANGE", DISTANCE));
    }
}
