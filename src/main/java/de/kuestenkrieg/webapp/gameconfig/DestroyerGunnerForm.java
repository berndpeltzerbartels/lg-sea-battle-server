package de.kuestenkrieg.webapp.gameconfig;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Conversion only (meters, degrees); field ranges live in GameSettingsForm. */
record DestroyerGunnerForm(
        Double cannonRange,
        Double flakRange,
        Double cannonSpread,
        Double flakSpread,
        Double salvoInterval,
        Double salvoJitter,
        Double traverseFactor,
        Double periscopeSightFactor,
        Double playerShipSpreadFactor,
        Double torpedoSightRange,
        Double torpedoReactionTime,
        Double torpedoEvadePercent,
        Double escortRange) {
    static DestroyerGunnerForm fromParameters(List<GameConfigParameter> parameters) {
        var values = parameters.stream().filter(p -> p.group() == GameConfigParameterGroup.DESTROYER_BOT)
                .collect(Collectors.toMap(GameConfigParameter::name, GameConfigParameter::value));
        return new DestroyerGunnerForm(
                GameConfigForm.meters(GameConfigForm.number(values.get("CANNON_RANGE"))),
                GameConfigForm.meters(GameConfigForm.number(values.get("FLAK_RANGE"))),
                GameConfigForm.degrees(GameConfigForm.number(values.get("CANNON_SPREAD"))),
                GameConfigForm.degrees(GameConfigForm.number(values.get("FLAK_SPREAD"))),
                GameConfigForm.number(values.get("SALVO_INTERVAL")),
                GameConfigForm.number(values.get("SALVO_JITTER")),
                GameConfigForm.number(values.get("TRAVERSE_FACTOR")),
                GameConfigForm.number(values.get("PERISCOPE_SIGHT_FACTOR")),
                GameConfigForm.number(values.get("PLAYER_SHIP_SPREAD_FACTOR")),
                GameConfigForm.meters(GameConfigForm.number(values.get("TORPEDO_SIGHT_RANGE"))),
                GameConfigForm.number(values.get("TORPEDO_REACTION_TIME")),
                percent(GameConfigForm.number(values.get("TORPEDO_EVADE_PROBABILITY"))),
                GameConfigForm.meters(GameConfigForm.number(values.get("ESCORT_RANGE"))));
    }

    List<GameConfigParameter> applyTo(List<GameConfigParameter> parameters) {
        Map<String, String> values = Map.ofEntries(
                Map.entry("CANNON_RANGE", Double.toString(cannonRange / GameConfigForm.METERS_PER_WORLD_UNIT)),
                Map.entry("FLAK_RANGE", Double.toString(flakRange / GameConfigForm.METERS_PER_WORLD_UNIT)),
                Map.entry("CANNON_SPREAD", Double.toString(Math.toRadians(cannonSpread))),
                Map.entry("FLAK_SPREAD", Double.toString(Math.toRadians(flakSpread))),
                Map.entry("SALVO_INTERVAL", salvoInterval.toString()),
                Map.entry("SALVO_JITTER", salvoJitter.toString()),
                Map.entry("TRAVERSE_FACTOR", traverseFactor.toString()),
                Map.entry("PERISCOPE_SIGHT_FACTOR", periscopeSightFactor.toString()),
                Map.entry("PLAYER_SHIP_SPREAD_FACTOR", playerShipSpreadFactor.toString()),
                Map.entry("TORPEDO_SIGHT_RANGE", Double.toString(torpedoSightRange / GameConfigForm.METERS_PER_WORLD_UNIT)),
                Map.entry("TORPEDO_REACTION_TIME", torpedoReactionTime.toString()),
                Map.entry("TORPEDO_EVADE_PROBABILITY", Double.toString(torpedoEvadePercent / 100)),
                Map.entry("ESCORT_RANGE", Double.toString(escortRange / GameConfigForm.METERS_PER_WORLD_UNIT)));
        return parameters.stream().map(p -> p.group() == GameConfigParameterGroup.DESTROYER_BOT && values.containsKey(p.name())
                ? new GameConfigParameter(p.id(), p.group(), p.type(), p.name(), p.title(), p.description(), values.get(p.name())) : p).toList();
    }

    private static Double percent(Double probability) {
        return probability == null ? null : probability * 100;
    }
}
