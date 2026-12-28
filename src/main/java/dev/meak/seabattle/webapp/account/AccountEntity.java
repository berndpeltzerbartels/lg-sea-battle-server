package dev.meak.seabattle.webapp.account;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import dev.meak.sql.Entity;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Entity("accounts")
class AccountEntity {
    String id;
    String nickname;
    String alias;
    String team;
    String email;
}
