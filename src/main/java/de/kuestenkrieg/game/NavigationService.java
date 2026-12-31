package de.kuestenkrieg.game;

import dev.meak.context.Service;

@Service
final class NavigationService {

    /** Probe points (forward, side) in model units: bow tip with a margin, the beam, the centre. */
    private static final double[][] TORPEDO_BOAT_POINTS = {
            {4.9, 0}, {3.2, -0.62}, {3.2, 0.62}, {1.0, -0.74}, {1.0, 0.74}, {-1.0, -0.62}, {-1.0, 0.62}, {0, 0}};
    /** The destroyer is longer and broader (HullProfile.DESTROYER, -6.6..7.8): bow to quarterdeck. */
    private static final double[][] DESTROYER_POINTS = {
            {9.0, 0}, {6.0, -0.75}, {6.0, 0.75}, {3.0, -1.0}, {3.0, 1.0}, {0, -1.05}, {0, 1.05},
            {-3.5, -1.0}, {-3.5, 1.0}, {-6.2, -0.7}, {-6.2, 0.7}, {0, 0}};
    /** The freighter (HullProfile.FREIGHTER, -8.4..8.9, beam 2.85): bow to stern along both sides. */
    private static final double[][] FREIGHTER_POINTS = {
            {9.6, 0}, {7.0, -1.05}, {7.0, 1.05}, {4.0, -1.4}, {4.0, 1.4}, {0, -1.45}, {0, 1.45},
            {-4.0, -1.42}, {-4.0, 1.42}, {-7.6, -1.1}, {-7.6, 1.1}, {0, 0}};

    boolean isShipBlocked(Vector2 position, double heading, WorldMap worldMap) {
        return isShipBlocked(TORPEDO_BOAT_POINTS, position, heading, worldMap, ShipPointRange.ALL);
    }

    boolean isShipMovementBlocked(Vector2 position, double heading, double speed, WorldMap worldMap) {
        return isShipBlocked(TORPEDO_BOAT_POINTS, position, heading, worldMap, range(speed));
    }

    /** As above, with the outline of this ship's own hull. */
    boolean isShipBlocked(Vehicle ship, Vector2 position, double heading, WorldMap worldMap) {
        return isShipBlocked(points(ship), position, heading, worldMap, ShipPointRange.ALL);
    }

    boolean isShipMovementBlocked(Vehicle ship, Vector2 position, double heading, double speed, WorldMap worldMap) {
        return isShipBlocked(points(ship), position, heading, worldMap, range(speed));
    }

    private static double[][] points(Vehicle ship) {
        return ship instanceof Destroyer ? DESTROYER_POINTS : ship instanceof Freighter ? FREIGHTER_POINTS : TORPEDO_BOAT_POINTS;
    }

    private static ShipPointRange range(double speed) {
        return speed < 0 ? ShipPointRange.CENTER_AND_STERN : ShipPointRange.CENTER_AND_BOW;
    }

    boolean isTorpedoBlocked(Vector2 position, WorldMap worldMap) {
        return LandGeometry.isBlocked(position, worldMap);
    }

    private boolean isShipBlocked(double[][] points, Vector2 position, double heading, WorldMap worldMap, ShipPointRange pointRange) {
        for (double[] p : points) if (shipPoint(position, heading, p[0], p[1], worldMap, pointRange)) return true;
        return false;
    }

    private boolean shipPoint(Vector2 position, double heading, double forwardOffset, double sideOffset, WorldMap worldMap,
                              ShipPointRange pointRange) {
        if (!pointRange.includes(forwardOffset)) {
            return false;
        }
        // The probe offsets are model units; the hull is drawn at TORPEDO_BOAT_SCALE.
        double s = SeaBattleGameConfig.TORPEDO_BOAT_SCALE, sin = Math.sin(heading), cos = Math.cos(heading);
        double f = forwardOffset * s, r = sideOffset * s;
        return LandGeometry.isBlocked(new Vector2(position.x() + sin * f + cos * r, position.z() + cos * f - sin * r), worldMap);
    }

    private enum ShipPointRange {
        ALL {
            @Override
            boolean includes(double forwardOffset) {
                return true;
            }
        },
        CENTER_AND_BOW {
            @Override
            boolean includes(double forwardOffset) {
                return forwardOffset >= -0.05;
            }
        },
        CENTER_AND_STERN {
            @Override
            boolean includes(double forwardOffset) {
                return forwardOffset <= 0.05;
            }
        };

        abstract boolean includes(double forwardOffset);
    }

}
