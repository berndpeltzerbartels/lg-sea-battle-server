package dev.meak.seabattle.webapp.gameconfig;

/** Value semantics for configuration parameters and their form controls. */
public enum GameConfigParameterType {
    NUMBER,
    DISTANCE,
    /** Angle in radians. */
    ANGLE,
    STRING,
    SECONDS
}
