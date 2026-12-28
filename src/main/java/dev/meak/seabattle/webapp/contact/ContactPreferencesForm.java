package dev.meak.seabattle.webapp.contact;

import dev.meak.validation.LabelKey;
import dev.meak.validation.Mandatory;

import java.util.List;

record ContactPreferencesForm(

        @Mandatory
        @LabelKey("seaBattle.email")
        String email,
        Boolean weeklyUpdates,
        Boolean inviteToPlay,
        List<String> inviteWeekdays
) {
}
