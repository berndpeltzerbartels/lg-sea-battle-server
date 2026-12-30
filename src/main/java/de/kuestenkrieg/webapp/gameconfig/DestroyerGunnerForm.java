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
        Double playerShipSpreadFactor) {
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
                GameConfigForm.number(values.get("PLAYER_SHIP_SPREAD_FACTOR")));
    }

    List<GameConfigParameter> applyTo(List<GameConfigParameter> parameters) {
        Map<String, String> values = Map.of(
                "CANNON_RANGE", Double.toString(cannonRange / GameConfigForm.METERS_PER_WORLD_UNIT),
                "FLAK_RANGE", Double.toString(flakRange / GameConfigForm.METERS_PER_WORLD_UNIT),
                "CANNON_SPREAD", Double.toString(Math.toRadians(cannonSpread)),
                "FLAK_SPREAD", Double.toString(Math.toRadians(flakSpread)),
                "SALVO_INTERVAL", salvoInterval.toString(),
                "SALVO_JITTER", salvoJitter.toString(),
                "TRAVERSE_FACTOR", traverseFactor.toString(),
                "PERISCOPE_SIGHT_FACTOR", periscopeSightFactor.toString(),
                "PLAYER_SHIP_SPREAD_FACTOR", playerShipSpreadFactor.toString());
        return parameters.stream().map(p -> p.group() == GameConfigParameterGroup.DESTROYER_BOT && values.containsKey(p.name())
                ? new GameConfigParameter(p.id(), p.group(), p.type(), p.name(), p.title(), p.description(), values.get(p.name())) : p).toList();
    }
}
