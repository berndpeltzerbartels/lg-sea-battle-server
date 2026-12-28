package de.kuestenkrieg.webapp.gameconfig;

import dev.meak.sql.CrudRepository;
import dev.meak.sql.Repository;

@Repository
interface GameConfigParameterRepository extends CrudRepository<GameConfigParameterEntity, String> {
}
