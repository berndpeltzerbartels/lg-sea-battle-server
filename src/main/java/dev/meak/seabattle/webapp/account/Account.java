package dev.meak.seabattle.webapp.account;

import dev.meak.validation.LabelKey;
import dev.meak.validation.Mandatory;
import dev.meak.validation.RegExpr;

public record Account(
        String id,

        @Mandatory
        @RegExpr("[\\p{L}0-9 .'-]{2,40}")
        @LabelKey("seaBattle.nickname")
        String nickname,

        @Mandatory
        @RegExpr("[A-Za-z0-9]{1,5}")
        @LabelKey("seaBattle.alias")
        String alias,

        @RegExpr("light|dark")
        @LabelKey("seaBattle.team")
        String team,

        @LabelKey("seaBattle.email")
        String email
) {
}
