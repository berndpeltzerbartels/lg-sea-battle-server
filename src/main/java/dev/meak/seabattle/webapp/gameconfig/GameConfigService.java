package dev.meak.seabattle.webapp.gameconfig;

import java.util.List;
import java.util.Optional;

public interface GameConfigService {
    /** Memory-only access. Hold this immutable object for the whole calculation round. */
    GameRuntimeConfig current();

    /** Explicit round starts read saved values once, independent of the live refresh interval. */
    default GameRuntimeConfig forNewRound() { return current(); }

    List<GameConfigParameter> findAll();

    Optional<GameConfigParameter> findById(String id);

    GameConfigParameter save(GameConfigParameter parameter);

    /** All form values become visible to the scheduler together, after commit. */
    @dev.meak.sql.Transactional
    default void saveAll(List<GameConfigParameter> parameters) {
        parameters.forEach(this::save);
    }

    @dev.meak.sql.Transactional
    default void applyProfile(GameConfigProfile profile) {
        if (profile.values().isEmpty()) return;
        findAll().stream().filter(parameter -> profile.values().containsKey(parameter.id()))
                .map(parameter -> new GameConfigParameter(parameter.id(), parameter.group(), parameter.type(),
                        parameter.name(), parameter.title(), parameter.description(), profile.values().get(parameter.id())))
                .forEach(this::save);
    }

    default void refresh() { }

    boolean deleteById(String id);
}
