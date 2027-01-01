package de.kuestenkrieg.webapp.gameconfig;

import java.util.List;

/**
 * Independent vehicle counts per colour, including vehicles controlled by humans. The bot destroyers are
 * taken from the torpedo boats; the freighters sail in addition, on the map's lanes.
 */
public record FleetSizeConfig(int lightTorpedoBoats, int darkTorpedoBoats, int lightSubmarines, int darkSubmarines,
                              int lightPlanes, int darkPlanes, int lightDestroyers, int darkDestroyers,
                              int lightFreighters, int darkFreighters) {
    public static final int DEFAULT_DESTROYERS = 1, DEFAULT_FREIGHTERS = 3;

    public FleetSizeConfig(int lightTorpedoBoats, int darkTorpedoBoats, int lightSubmarines, int darkSubmarines,
                           int lightPlanes, int darkPlanes) {
        this(lightTorpedoBoats, darkTorpedoBoats, lightSubmarines, darkSubmarines, lightPlanes, darkPlanes,
                DEFAULT_DESTROYERS, DEFAULT_DESTROYERS, DEFAULT_FREIGHTERS, DEFAULT_FREIGHTERS);
    }

    public int light() { return lightTorpedoBoats + lightSubmarines + lightPlanes; }
    public int dark() { return darkTorpedoBoats + darkSubmarines + darkPlanes; }
    public int total(String team) { return "light".equals(team) ? light() : dark(); }

    public int count(String team, String type) {
        boolean bright = "light".equals(team);
        return switch (type) {
            case "submarine" -> bright ? lightSubmarines : darkSubmarines;
            case "scout-plane" -> bright ? lightPlanes : darkPlanes;
            case "torpedo-boat" -> bright ? lightTorpedoBoats : darkTorpedoBoats;
            case "destroyer" -> bright ? lightDestroyers : darkDestroyers;
            case "freighter" -> bright ? lightFreighters : darkFreighters;
            default -> 0;
        };
    }

    static FleetSizeConfig fromParameters(List<GameConfigParameter> parameters) {
        var values = new GameConfigValues(parameters, GameConfigParameterGroup.FLEET);
        return new FleetSizeConfig(values.integer("LIGHT_TORPEDO_BOATS"), values.integer("DARK_TORPEDO_BOATS"),
                values.integer("LIGHT_SUBMARINES"), values.integer("DARK_SUBMARINES"),
                values.integer("LIGHT_PLANES"), values.integer("DARK_PLANES"),
                values.integer("LIGHT_DESTROYERS"), values.integer("DARK_DESTROYERS"),
                values.integer("LIGHT_FREIGHTERS"), values.integer("DARK_FREIGHTERS"));
    }
}
