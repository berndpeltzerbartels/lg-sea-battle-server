package one.xis.seabattle.webapp.gameconfig;

import one.xis.sql.CrudRepository;
import one.xis.sql.Repository;

@Repository
interface GameConfigDefaultProfileRepository extends CrudRepository<GameConfigDefaultProfileEntity, String> { }
