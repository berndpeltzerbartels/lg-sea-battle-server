package de.kuestenkrieg.game;

public record BombImpactSnapshot(
        String id,
        String teamId,
        String shipId,
        String targetShipId,
        String reason,
        double x,
        double z,
        double t
) {
}
