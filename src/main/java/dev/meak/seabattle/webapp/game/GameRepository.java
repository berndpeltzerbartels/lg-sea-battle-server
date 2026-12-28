package dev.meak.seabattle.webapp.game;

import dev.meak.sql.CrudRepository;
import dev.meak.sql.Param;
import dev.meak.sql.Repository;
import dev.meak.sql.Select;

import java.util.List;

@Repository
interface GameRepository extends CrudRepository<GameEntity, String> {

    @Select("select * from games where status = {status}")
    List<GameEntity> findByStatus(@Param("status") String status);
}
