package dev.meak.seabattle.webapp.gameconfig;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import dev.meak.sql.Column;
import dev.meak.sql.Entity;

@Data @NoArgsConstructor @AllArgsConstructor
@Entity("game_config_default_profile")
class GameConfigDefaultProfileEntity {
    String id;
    @Column("profile_id") String profileId;
}
