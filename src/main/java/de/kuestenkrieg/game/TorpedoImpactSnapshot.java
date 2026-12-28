package de.kuestenkrieg.game;

public record TorpedoImpactSnapshot(
        String id,
        String teamId,
        String shipId,
        String targetShipId,
        String reason,
        double x,
        double z,
        double heading,
        double t,
        double y
) {
}
