package de.kuestenkrieg.game;

import java.util.List;

/** Created only when the debug map requests it; ordinary game snapshots stay unchanged. */
public record BotNavigationDebug(String instanceId, double t, List<Plan> plans) {
    /** mode and escortFreighterId only for bot destroyers; detourWaypoint while a detour round land is kept. */
    public record Plan(String shipId, String kind, String targetId, Vector2 destination,
                       Vector2 largeWaypoint, Vector2 routeWaypoint, Vector2 detourWaypoint,
                       String mode, String escortFreighterId) {
        public Plan(String shipId, String kind, String targetId, Vector2 destination, Vector2 largeWaypoint, Vector2 routeWaypoint) {
            this(shipId, kind, targetId, destination, largeWaypoint, routeWaypoint, null, null, null);
        }
    }
}
