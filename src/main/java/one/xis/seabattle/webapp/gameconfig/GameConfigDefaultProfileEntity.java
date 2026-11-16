package one.xis.seabattle.webapp.gameconfig;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import one.xis.sql.Column;
import one.xis.sql.Entity;

@Data @NoArgsConstructor @AllArgsConstructor
@Entity("game_config_default_profile")
class GameConfigDefaultProfileEntity {
    String id;
    @Column("profile_id") String profileId;
}
