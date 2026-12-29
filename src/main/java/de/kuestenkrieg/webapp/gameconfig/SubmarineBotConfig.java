package de.kuestenkrieg.webapp.gameconfig;

import java.util.List;
import java.util.Objects;
import static de.kuestenkrieg.webapp.gameconfig.GameConfigParameterType.*;

/** Independent submarine combat settings and depth/attack tactics. */
public record SubmarineBotConfig(BotCombatConfig combat,
        double diveRange,
        double deepRange,
        double safeRange,
        double shotAscentRange,
        double surfaceRange,
        double attackMinRange,
        double attackMaxRange,
        double aimTolerance,
        double aircraftMemorySeconds,
        double underwaterContactRange,
        double magneticPistolProbability) {
    public SubmarineBotConfig { Objects.requireNonNull(combat); }
    public static SubmarineBotConfig defaults() {
        return new SubmarineBotConfig(BotCombatConfig.defaults().withAimErrorAngle(0), 500, 130, 220, 180, 650, 250, 400, 0.002617993877991494, 10, 849.555, MAGNETIC_PISTOL_DEFAULT);
    }
    /** Chance that a flat torpedo passing over a submarine at periscope depth detonates; for every shooter. */
    static final double MAGNETIC_PISTOL_DEFAULT = 1.0;
    public SubmarineBotConfig withMagneticPistolProbability(double probability) {
        return new SubmarineBotConfig(combat, diveRange, deepRange, safeRange, shotAscentRange, surfaceRange,
                attackMinRange, attackMaxRange, aimTolerance, aircraftMemorySeconds, underwaterContactRange, probability);
    }
    static SubmarineBotConfig fromParameters(List<GameConfigParameter> parameters) {
        var values = new GameConfigValues(parameters, GameConfigParameterGroup.SUBMARINE_BOT);
        return new SubmarineBotConfig(BotCombatConfig.fromParameters(parameters, GameConfigParameterGroup.SUBMARINE_BOT),
                values.number("DIVE_RANGE", DISTANCE),
                values.number("DEEP_RANGE", DISTANCE),
                values.number("SAFE_RANGE", DISTANCE),
                values.number("SHOT_ASCENT_RANGE", DISTANCE),
                values.number("SURFACE_RANGE", DISTANCE),
                values.number("ATTACK_MIN_RANGE", DISTANCE),
                values.number("ATTACK_MAX_RANGE", DISTANCE),
                values.number("AIM_TOLERANCE", ANGLE),
                values.number("AIRCRAFT_MEMORY_SECONDS", SECONDS),
                values.number("UNDERWATER_CONTACT_RANGE", DISTANCE),
                values.number("MAGNETIC_PISTOL_PROBABILITY", NUMBER));
    }
}
