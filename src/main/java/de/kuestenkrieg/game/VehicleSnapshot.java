package de.kuestenkrieg.game;

/** Flat, immutable wire format shared with the browser; mutable subtype state lives in Vehicle. */
public record VehicleSnapshot(
        String id,
        String teamId,
        double x,
        double z,
        double heading,
        double speed,
        double turnVelocity,
        int rudderDegrees,
        int engineOrder,
        String state,
        String controlledBy,
        int torpedoesRemaining,
        String vehicleType,
        double y,
        double flakYaw,
        double flakPitch,
        double cannonYaw,
        double cannonPitch,
        String depthState,
        long lifeId,
        /** Destroyer only: yaw and pitch of each of Destroyer.EXTRA_GUNS; null for other ships. */
        java.util.List<Double> extraGunAims,
        /** Freighter only: list to starboard and trim by the bow, degrees; null for other ships. */
        java.util.List<Double> hullTilt,
        /** The ship's fixed name, such as "Z 91". */
        String designation
) {
    public VehicleSnapshot(String id, String teamId, double x, double z, double heading, double speed,
                           double turnVelocity, int rudderDegrees, int engineOrder, String state,
                           String controlledBy, int torpedoesRemaining, String vehicleType, double y,
                           double flakYaw, double flakPitch, double cannonYaw, double cannonPitch,
                           String depthState, long lifeId) {
        this(id, teamId, x, z, heading, speed, turnVelocity, rudderDegrees, engineOrder, state, controlledBy,
                torpedoesRemaining, vehicleType, y, flakYaw, flakPitch, cannonYaw, cannonPitch, depthState, lifeId, null, null, null);
    }
}
