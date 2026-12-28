package dev.meak.seabattle.webapp.gameconfig;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import dev.meak.sql.Column;
import dev.meak.sql.Entity;

@Data @NoArgsConstructor @AllArgsConstructor
@Entity("game_config_profiles")
class GameConfigProfileEntity {
    String id;
    String name;
    @Column("name_key") String nameKey;
    @Column("parameter_values") String parameterValues;
    @Column("setup_id") String setupId;
    @Column("game_mode") String mode;
}
