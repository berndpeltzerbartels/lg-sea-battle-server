package dev.meak.seabattle.webapp.game;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import dev.meak.sql.Entity;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Entity("games")
class GameEntity {
    String id;
    String status;
    LocalDateTime beginTime;
    LocalDateTime endTime;
}
