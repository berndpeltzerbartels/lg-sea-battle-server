package dev.meak.seabattle.webapp.gameconfig;

import dev.meak.sql.CrudRepository;
import dev.meak.sql.Repository;

@Repository
interface GameConfigProfileRepository extends CrudRepository<GameConfigProfileEntity, String> { }
