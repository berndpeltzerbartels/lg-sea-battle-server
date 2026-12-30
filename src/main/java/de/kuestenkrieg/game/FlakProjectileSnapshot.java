package de.kuestenkrieg.game;

public record FlakProjectileSnapshot(
        String id,
        String teamId,
        String shipId,
        double x,
        double y,
        double z,
        double vx,
        double vy,
        double vz,
        double firedAt,
        String shooterPlayerId,
        /** Crew station of the gun that fired ("cannon", "cannon-aft", "cannon-mid-port" ...); null for shells without a mount. */
        String mount
) {
}
